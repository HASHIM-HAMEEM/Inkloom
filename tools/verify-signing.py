#!/usr/bin/env python3
"""Verify owner signing identity without generating keys or printing credentials."""
from pathlib import Path
import argparse
import hashlib
import os
import re
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parent.parent
LEGACY_PUBLIC_CERT = ROOT / "docs" / "signing" / "upload-certificate.pem"
STANDALONE_V1_PUBLIC_CERT = Path(
    os.environ.get("INKLOOM_STANDALONE_V1_PUBLIC_CERT", ROOT / "docs" / "signing" / "standalone-v1-certificate.pem")
)
EXPECTED_STANDALONE_V1_DIGEST = "f6d57cfde0e1722a0495dc8744bbead56b725db535748e357b51a6c1999274eb"

def run(args, **kwargs):
    return subprocess.check_output(args, **kwargs)

def public_digest(pem):
    der = run(["openssl", "x509", "-in", str(pem), "-outform", "DER"])
    return hashlib.sha256(der).hexdigest()

def read_properties(path):
    values = {}
    for line in path.read_text().splitlines():
        line = line.strip()
        if line and not line.startswith(("#", "!")) and "=" in line:
            key, value = line.split("=", 1)
            values[key.strip()] = value.strip()
    return values

def tool(name):
    direct = shutil.which(name)
    if direct:
        return direct
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if sdk:
        candidates = sorted((Path(sdk) / "build-tools").glob("*/" + name), reverse=True)
        if candidates:
            return str(candidates[0])
    raise SystemExit(f"Missing {name}. Put Android build-tools on PATH or set ANDROID_HOME.")

def apk_digest(apk):
    text = run([tool("apksigner"), "verify", "--print-certs", str(apk)], text=True)
    text = re.sub(r"\x1b\[[0-9;]*m", "", text)
    digests = re.findall(
        r"(?:Signer #\d+|V\d(?:\.\d+)? Signer):? certificate SHA-256 digest: ([0-9a-fA-F]{64})",
        text,
    )
    identities = {digest.lower() for digest in digests}
    if len(identities) != 1:
        raise SystemExit("APK signer is missing or ambiguous.")
    return identities.pop()

def certificate_digest(path):
    if not path.is_file():
        raise SystemExit(f"Missing public certificate input: {path}")
    return public_digest(path)

def validate_private_key_entry(key_path, alias, store_password, key_password, label):
    """Validate both passwords and the private-key entry without modifying the source keystore."""
    with tempfile.TemporaryDirectory(prefix="inkloom-signing-check-") as temporary:
        destination = Path(temporary) / "private-key-validation.p12"
        env = os.environ.copy()
        env.update({
            "INKLOOM_VERIFY_SOURCE_STORE_PASSWORD": store_password,
            "INKLOOM_VERIFY_SOURCE_KEY_PASSWORD": key_password,
            "INKLOOM_VERIFY_DEST_PASSWORD": "temporary-validation-password",
        })
        try:
            listing = subprocess.run([
                "keytool", "-list", "-v", "-keystore", str(key_path), "-alias", alias,
                "-storepass:env", "INKLOOM_VERIFY_SOURCE_STORE_PASSWORD",
            ], env=env, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, check=True).stdout
        except (subprocess.CalledProcessError, OSError):
            raise SystemExit(f"{label} keystore cannot be opened with the configured store password.") from None
        if "Entry type: PrivateKeyEntry" not in listing:
            raise SystemExit(f"{label} configured alias is not a private-key entry.")
        try:
            subprocess.run([
                "keytool", "-importkeystore", "-noprompt",
                "-srckeystore", str(key_path), "-srcalias", alias,
                "-srcstorepass:env", "INKLOOM_VERIFY_SOURCE_STORE_PASSWORD",
                "-srckeypass:env", "INKLOOM_VERIFY_SOURCE_KEY_PASSWORD",
                "-destkeystore", str(destination), "-deststoretype", "PKCS12",
                "-deststorepass:env", "INKLOOM_VERIFY_DEST_PASSWORD",
                "-destkeypass:env", "INKLOOM_VERIFY_DEST_PASSWORD",
            ], env=env, stdout=subprocess.PIPE, stderr=subprocess.PIPE, check=True)
        except (subprocess.CalledProcessError, OSError):
            raise SystemExit(f"{label} configured key password is invalid or the private key is unreadable.") from None

def verify_keystore(properties_env, env_prefix, expected, label, default_properties):
    properties_path = Path(os.environ.get(properties_env, default_properties))
    values = read_properties(properties_path) if properties_path.is_file() else {}
    def value(key, env_name):
        return os.environ.get(env_name) or values.get(key)
    store_file = value("storeFile", f"{env_prefix}STORE_FILE")
    password = value("storePassword", f"{env_prefix}STORE_PASSWORD")
    alias = value("keyAlias", f"{env_prefix}KEY_ALIAS")
    key_password = value("keyPassword", f"{env_prefix}KEY_PASSWORD")
    if not all((store_file, password, alias, key_password)):
        raise SystemExit(f"{label} signing configuration is incomplete; no key was created.")
    key_path = Path(store_file)
    if not key_path.is_absolute():
        key_path = ROOT / key_path
    if not key_path.is_file():
        raise SystemExit(f"Configured {label} keystore does not exist; no key was created.")
    validate_private_key_entry(key_path, alias, password, key_password, label)
    env = os.environ.copy()
    env["NOTEPAD_VERIFY_STORE_PASSWORD"] = password
    der = run(["keytool", "-exportcert", "-keystore", str(key_path), "-alias", alias,
               "-storepass:env", "NOTEPAD_VERIFY_STORE_PASSWORD"], env=env, stderr=subprocess.PIPE)
    if hashlib.sha256(der).hexdigest() != expected:
        raise SystemExit(f"{label} keystore identity differs from the supplied public certificate. Stop; do not replace keys.")
    print(f"Configured {label} key matches the supplied public certificate.")

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--keystore-check", action="store_true", help="Verify configured private-key alias against the public certificate; does not generate a key.")
    parser.add_argument("--standalone-v1-keystore-check", action="store_true", help="Verify the dedicated standalone-v1 key against its separate public certificate.")
    parser.add_argument("--release-apk", type=Path, help="Verify APK is signed with the owner certificate, not the preview certificate.")
    parser.add_argument("--cloud-apk", type=Path, help="Verify cloudRelease APK is signed with standalone-v1.")
    parser.add_argument("--preview-apk", type=Path)
    parser.add_argument("--previous-preview", type=Path)
    args = parser.parse_args()
    if not any((args.keystore_check, args.standalone_v1_keystore_check, args.release_apk, args.cloud_apk, args.preview_apk)):
        parser.error("Choose a signer check mode.")
    legacy_expected = certificate_digest(LEGACY_PUBLIC_CERT)
    standalone_expected = certificate_digest(STANDALONE_V1_PUBLIC_CERT) if (args.standalone_v1_keystore_check or args.cloud_apk) else None
    if standalone_expected and standalone_expected != EXPECTED_STANDALONE_V1_DIGEST:
        raise SystemExit("standalone-v1 public certificate fingerprint is not the authorized f6d57c...9274eb value.")
    if args.keystore_check:
        verify_keystore("NOTEPAD_RELEASE_SIGNING_PROPERTIES", "NOTEPAD_RELEASE_", legacy_expected, "legacy owner", ROOT / "keystore.properties")
    if args.standalone_v1_keystore_check:
        verify_keystore("INKLOOM_STANDALONE_V1_SIGNING_PROPERTIES", "INKLOOM_STANDALONE_V1_", standalone_expected, "standalone-v1", ROOT / "standalone-v1-keystore.properties")
    if args.release_apk:
        if apk_digest(args.release_apk) != legacy_expected:
            raise SystemExit("Release APK is not signed with the expected owner key.")
        print("Release APK signer verified.")
    if args.cloud_apk:
        if apk_digest(args.cloud_apk) != standalone_expected:
            raise SystemExit("cloudRelease APK is not signed with the authorized standalone-v1 key.")
        print("cloudRelease APK signer verified.")
    if args.preview_apk:
        if not args.previous_preview:
            parser.error("--preview-apk requires --previous-preview.")
        previous = apk_digest(args.previous_preview)
        current = apk_digest(args.preview_apk)
        if current != previous or current == legacy_expected or current == standalone_expected:
            raise SystemExit("Preview update signing identity is incorrect.")
        print("Preview signer matches the previous preview and remains separate from owner release signing.")
    print("Historical owner certificate SHA-256:", legacy_expected)
    if standalone_expected:
        print("Standalone-v1 certificate SHA-256:", standalone_expected)
    print("No keys created, no uploads performed.")

if __name__ == "__main__":
    main()
