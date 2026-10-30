import hashlib
import importlib.util
import os
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch


SPEC = importlib.util.spec_from_file_location("verify_signing", Path(__file__).with_name("verify-signing.py"))
assert SPEC and SPEC.loader
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)


class SyntheticKeystoreTest(unittest.TestCase):
    STORE_PASSWORD = "synthetic-store-password"
    KEY_PASSWORD = "synthetic-key-password"
    ALIAS = "synthetic-release"

    def _generate_keystore(self, path: Path, store_type: str, store_password: str, key_password: str) -> None:
        subprocess.run(
            [
                "keytool", "-genkeypair", "-noprompt", "-alias", self.ALIAS,
                "-keyalg", "RSA", "-keysize", "2048", "-validity", "2",
                "-dname", "CN=synthetic-release-fixture", "-keystore", str(path),
                "-storetype", store_type, "-storepass", store_password, "-keypass", key_password,
            ],
            check=True,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )

    def _certificate_digest(self, path: Path, store_password: str) -> str:
        der = subprocess.check_output(
            [
                "keytool", "-exportcert", "-keystore", str(path), "-alias", self.ALIAS,
                "-storepass", store_password,
            ],
            stderr=subprocess.DEVNULL,
        )
        return hashlib.sha256(der).hexdigest()

    def _write_properties(self, directory: Path, keystore: Path, store_password: str, key_password: str | None) -> Path:
        properties = directory / "synthetic-signing.properties"
        lines = [
            f"storeFile={keystore}\n",
            f"storePassword={store_password}\n",
            f"keyAlias={self.ALIAS}\n",
        ]
        if key_password is not None:
            lines.append(f"keyPassword={key_password}\n")
        properties.write_text("".join(lines), encoding="utf-8")
        return properties

    def _verify(self, properties: Path, expected: str) -> None:
        with patch.dict(os.environ, {"SYNTHETIC_SIGNING_PROPERTIES": str(properties)}, clear=False):
            MODULE.verify_keystore(
                "SYNTHETIC_SIGNING_PROPERTIES",
                "SYNTHETIC_",
                expected,
                "synthetic",
                properties,
            )

    def test_jks_correct_key_password_and_certificate_digest(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            keystore = directory / "synthetic.jks"
            self._generate_keystore(keystore, "JKS", self.STORE_PASSWORD, self.KEY_PASSWORD)
            expected = self._certificate_digest(keystore, self.STORE_PASSWORD)
            properties = self._write_properties(directory, keystore, self.STORE_PASSWORD, self.KEY_PASSWORD)
            self._verify(properties, expected)

    def test_wrong_key_password_fails_closed(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            keystore = directory / "synthetic.jks"
            self._generate_keystore(keystore, "JKS", self.STORE_PASSWORD, self.KEY_PASSWORD)
            expected = self._certificate_digest(keystore, self.STORE_PASSWORD)
            properties = self._write_properties(directory, keystore, self.STORE_PASSWORD, "wrong-synthetic-key-password")
            with self.assertRaisesRegex(SystemExit, "key password"):
                self._verify(properties, expected)

    def test_missing_key_password_fails_closed(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            keystore = directory / "synthetic.jks"
            self._generate_keystore(keystore, "JKS", self.STORE_PASSWORD, self.KEY_PASSWORD)
            expected = self._certificate_digest(keystore, self.STORE_PASSWORD)
            properties = self._write_properties(directory, keystore, self.STORE_PASSWORD, None)
            with self.assertRaisesRegex(SystemExit, "incomplete"):
                self._verify(properties, expected)

    def test_pkcs12_same_store_and_key_password_is_supported(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            keystore = directory / "synthetic.p12"
            self._generate_keystore(keystore, "PKCS12", self.STORE_PASSWORD, self.STORE_PASSWORD)
            expected = self._certificate_digest(keystore, self.STORE_PASSWORD)
            properties = self._write_properties(directory, keystore, self.STORE_PASSWORD, self.STORE_PASSWORD)
            self._verify(properties, expected)


class ApkOutputFormatTest(unittest.TestCase):
    def test_legacy_and_scheme_specific_output(self):
        digest = "a" * 64
        for label in ("Signer #1", "V2 Signer:", "V3.1 Signer:"):
            with self.subTest(label=label), patch.object(MODULE, "tool", return_value="apksigner"), patch.object(
                MODULE, "run", return_value=f"{label} certificate SHA-256 digest: {digest}\n"
            ):
                self.assertEqual(digest, MODULE.apk_digest(Path("synthetic.apk")))

    def test_ambiguous_or_missing_signer_is_rejected(self):
        for text in ("Verifies\n", "Signer #1 certificate SHA-256 digest: " + "a" * 64 +
                     "\nSigner #2 certificate SHA-256 digest: " + "b" * 64):
            with patch.object(MODULE, "tool", return_value="apksigner"), patch.object(MODULE, "run", return_value=text):
                with self.assertRaises(SystemExit):
                    MODULE.apk_digest(Path("synthetic.apk"))


if __name__ == "__main__":
    unittest.main()
