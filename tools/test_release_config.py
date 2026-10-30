import base64
import importlib.util
import json
import tempfile
import unittest
from pathlib import Path


SPEC = importlib.util.spec_from_file_location("release_config", Path(__file__).with_name("release_config.py"))
assert SPEC and SPEC.loader
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)
BUILD_FILE = Path(__file__).parents[1] / "app" / "build.gradle.kts"


def synthetic_jwt(payload: dict) -> str:
    """Build a non-secret fixture in the test; never use or print a real token."""
    def segment(value: object) -> str:
        return base64.urlsafe_b64encode(json.dumps(value, separators=(",", ":")).encode()).decode().rstrip("=")

    return ".".join((segment({"alg": "HS256", "typ": "JWT"}), segment(payload), segment("synthetic-signature")))


class ReleaseConfigTest(unittest.TestCase):
    def test_environment_values_override_local_properties(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            properties = root / "local.properties"
            properties.write_text(
                "supabase.url=https://local.example.supabase.co\n"
                f"supabase.anonKey={synthetic_jwt({'role': 'anon'})}\n",
                encoding="utf-8",
            )
            url, key = MODULE.resolve_public_config(
                root,
                {"SUPABASE_URL": "https://ci.example.supabase.co", "SUPABASE_ANON_KEY": "sb_publishable_ci"},
            )
            self.assertEqual("https://ci.example.supabase.co", url)
            self.assertEqual("sb_publishable_ci", key)

    def test_encoded_service_role_is_rejected_and_encoded_anon_is_accepted(self):
        service_role = synthetic_jwt({"role": "service_role", "aud": "authenticated"})
        anon = synthetic_jwt({"role": "anon", "aud": "anon"})
        with self.assertRaises(MODULE.ConfigError):
            MODULE.validate_public_config("https://project.supabase.co", service_role)
        self.assertEqual(
            ("https://project.supabase.co", "legacy-anon"),
            MODULE.validate_public_config("https://project.supabase.co", anon),
        )

    def test_anon_claims_must_match_project_and_expiry(self):
        valid = synthetic_jwt(
            {"role": "anon", "ref": "project", "iss": "supabase", "exp": 4102444800}
        )
        self.assertEqual(
            ("https://project.supabase.co", "legacy-anon"),
            MODULE.validate_public_config("https://project.supabase.co", valid),
        )
        rejected = [
            synthetic_jwt({"role": "anon", "ref": "other-project"}),
            synthetic_jwt({"role": "anon", "iss": "https://other.supabase.co/auth/v1"}),
            synthetic_jwt({"role": "anon", "exp": 1}),
            synthetic_jwt({"role": "unknown"}),
            synthetic_jwt({"role": "admin"}),
            synthetic_jwt({"role": "anon", "exp": "not-a-number"}),
        ]
        for key in rejected:
            with self.subTest():
                with self.assertRaises(MODULE.ConfigError):
                    MODULE.validate_public_config("https://project.supabase.co", key)

    def test_legacy_and_publishable_public_keys_are_accepted(self):
        self.assertEqual(
            ("https://project.supabase.co", "legacy-anon"),
            MODULE.validate_public_config(
                "https://project.supabase.co", synthetic_jwt({"role": "anon"})
            ),
        )
        self.assertEqual(
            ("https://project.supabase.co", "publishable"),
            MODULE.validate_public_config("https://project.supabase.co", "sb_publishable_public"),
        )
        with self.assertRaises(MODULE.ConfigError):
            MODULE.validate_public_config("https://project.supabase.co", "sb_publishable_")
        with self.assertRaises(MODULE.ConfigError):
            MODULE.validate_public_config("https://project.supabase.co", "sb_publishable_bad.value")

    def test_missing_placeholder_admin_and_local_urls_fail_closed(self):
        anon = synthetic_jwt({"role": "anon"})
        rejected = [
            (None, anon),
            ("https://project.supabase.co", None),
            ("https://project.supabase.co", "anonPublic"),
            ("https://project.supabase.co", "service_role_secret"),
            ("https://project.supabase.co", "sb_secret_private"),
            ("http://project.supabase.co", anon),
            ("https://localhost", anon),
            ("https://project.supabase.co?key=leak", anon),
        ]
        for url, key in rejected:
            with self.subTest(url=url):
                with self.assertRaises(MODULE.ConfigError):
                    MODULE.validate_public_config(url, key)

    def test_gradle_gate_contains_equivalent_jwt_rules(self):
        text = BUILD_FILE.read_text(encoding="utf-8")
        for required in (
            "import java.util.Base64",
            "import groovy.json.JsonSlurper",
            "fun decodeJwtPayload",
            'payload["role"] == "anon"',
            'payload["ref"]',
            'payload["iss"]',
            'payload["exp"]',
            'create(\"cloudRelease\")',
            "check(cloudConfig.isSuccess)",
        ):
            with self.subTest(required=required):
                self.assertIn(required, text)


if __name__ == "__main__":
    unittest.main()
