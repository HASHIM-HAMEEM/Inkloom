#!/usr/bin/env python3
"""Verify owner signing identity without generating keys or printing credentials."""
from pathlib import Path
import argparse
import hashlib
import os
import re
import shutil
import subprocess

ROOT = Path(__file__).resolve().parent.parent
PUBLIC_CERT = ROOT / "docs" / "signing" / "upload-certificate.pem"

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
    match = re.search(r"Signer #1 certificate SHA-256 digest: ([0-9a-fA-F]+)", text)
    if not match:
        raise SystemExit("APK signer could not be determined.")
    return match.group(1).lower()

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--keystore-check", action="store_true", help="Verify configured private-key alias against the public certificate; does not generate a key.")
    parser.add_argument("--release-apk", type=Path, help="Verify APK is signed with the owner certificate, not the preview certificate.")
    parser.add_argument("--preview-apk", type=Path)
    parser.add_argument("--previous-preview", type=Path)
    args = parser.parse_args()
    if not any((args.keystore_check, args.release_apk, args.preview_apk)):
        parser.error("Choose --keystore-check, --release-apk or --preview-apk.")
    expected = public_digest(PUBLIC_CERT)
    if args.keystore_check:
        properties_path = Path(os.environ.get("NOTEPAD_RELEASE_SIGNING_PROPERTIES", ROOT / "keystore.properties"))
        values = read_properties(properties_path) if properties_path.is_file() else {}
        def value(key, env_name):
            return os.environ.get(env_name) or values.get(key)
        store_file = value("storeFile", "NOTEPAD_RELEASE_STORE_FILE")
        password = value("storePassword", "NOTEPAD_RELEASE_STORE_PASSWORD")
        alias = value("keyAlias", "NOTEPAD_RELEASE_KEY_ALIAS")
        if not all((store_file, password, alias)):
            raise SystemExit("Owner signing configuration is incomplete; no key was created.")
        key_path = Path(store_file)
        if not key_path.is_absolute():
            key_path = ROOT / key_path
        if not key_path.is_file():
            raise SystemExit("Configured keystore does not exist; no key was created.")
        env = os.environ.copy()
        env["NOTEPAD_VERIFY_STORE_PASSWORD"] = password
        der = run(["keytool", "-exportcert", "-keystore", str(key_path), "-alias", alias,
                   "-storepass:env", "NOTEPAD_VERIFY_STORE_PASSWORD"], env=env, stderr=subprocess.PIPE)
        if hashlib.sha256(der).hexdigest() != expected:
            raise SystemExit("Owner keystore identity differs from the public certificate. Stop; do not replace keys.")
        print("Configured owner key matches the backed-up public certificate.")
    if args.release_apk:
        if apk_digest(args.release_apk) != expected:
            raise SystemExit("Release APK is not signed with the expected owner key.")
        print("Release APK signer verified.")
    if args.preview_apk:
        if not args.previous_preview:
            parser.error("--preview-apk requires --previous-preview.")
        previous = apk_digest(args.previous_preview)
        current = apk_digest(args.preview_apk)
        if current != previous or current == expected:
            raise SystemExit("Preview update signing identity is incorrect.")
        print("Preview signer matches the previous preview and remains separate from owner release signing.")
    print("Public owner certificate SHA-256:", expected)
    print("No keys created, no uploads performed.")

if __name__ == "__main__":
    main()
