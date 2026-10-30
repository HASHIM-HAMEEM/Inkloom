#!/usr/bin/env python3
"""Resolve and validate the public Supabase client configuration for cloudRelease.

Environment values intentionally take precedence over local.properties. This module never
prints a URL path or key value; the public host and key kind are the only output fields.
"""
from __future__ import annotations

import argparse
import base64
import binascii
import json
import math
import os
import re
import time
from pathlib import Path
from typing import Any, Mapping
from urllib.parse import urlsplit


class ConfigError(ValueError):
    """Raised when a cloud release configuration is absent or unsafe."""


def read_properties(path: Path) -> dict[str, str]:
    values: dict[str, str] = {}
    if not path.is_file():
        return values
    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith(("#", "!")) or "=" not in line:
            continue
        name, value = line.split("=", 1)
        values[name.strip()] = value.strip().strip('"')
    return values


def resolve_public_config(
    root: Path,
    environ: Mapping[str, str] | None = None,
    properties_path: Path | None = None,
) -> tuple[str | None, str | None]:
    env = os.environ if environ is None else environ
    properties = read_properties(properties_path or root / "local.properties")

    # CI/secure build environment wins over a developer-local file on purpose.
    url = (env.get("SUPABASE_URL") or properties.get("supabase.url") or "").strip() or None
    key = (env.get("SUPABASE_ANON_KEY") or properties.get("supabase.anonKey") or "").strip() or None
    return url, key


def _project_ref(hostname: str | None) -> str | None:
    if not hostname:
        return None
    host = hostname.lower()
    suffix = ".supabase.co"
    if not host.endswith(suffix):
        return None
    ref = host[: -len(suffix)]
    return ref if ref and "." not in ref else None


def _decode_jwt_payload(key: str) -> dict[str, Any]:
    parts = key.split(".")
    if len(parts) != 3 or any(not part for part in parts):
        raise ConfigError("legacy public key must be a three-part JWT")
    payload_segment = parts[1]
    if not re.fullmatch(r"[A-Za-z0-9_-]+", payload_segment) or len(payload_segment) % 4 == 1:
        raise ConfigError("legacy public key has an invalid JWT payload")
    try:
        padded = payload_segment + "=" * ((4 - len(payload_segment) % 4) % 4)
        decoded = base64.urlsafe_b64decode(padded.encode("ascii"))
        payload = json.loads(decoded.decode("utf-8"))
    except (ValueError, UnicodeDecodeError, UnicodeEncodeError, binascii.Error, json.JSONDecodeError) as exc:
        raise ConfigError("legacy public key has an invalid JWT payload") from exc
    if not isinstance(payload, dict):
        raise ConfigError("legacy public key JWT payload must be a JSON object")
    return payload


def _validate_anon_claims(payload: Mapping[str, Any], url: str, hostname: str | None) -> None:
    # The client may embed only the public anon JWT. Every other role, including an
    # encoded service/admin/unknown role, fails closed rather than relying on text search.
    if payload.get("role") != "anon":
        raise ConfigError("legacy public JWT role must be exactly anon")

    project_ref = _project_ref(hostname)
    ref = payload.get("ref")
    if ref is not None and (not isinstance(ref, str) or not project_ref or ref != project_ref):
        raise ConfigError("legacy public JWT ref does not match the Supabase project URL")

    issuer = payload.get("iss")
    accepted_issuers = {"supabase", f"{url.rstrip('/')}/auth/v1"}
    if issuer is not None and (not isinstance(issuer, str) or issuer not in accepted_issuers):
        raise ConfigError("legacy public JWT issuer is not an accepted Supabase issuer")

    expiry = payload.get("exp")
    if expiry is not None:
        if isinstance(expiry, bool) or not isinstance(expiry, (int, float)):
            raise ConfigError("legacy public JWT expiry is malformed")
        if not math.isfinite(float(expiry)) or float(expiry) <= time.time():
            raise ConfigError("legacy public JWT is expired")


def validate_public_config(url: str | None, key: str | None) -> tuple[str, str]:
    if not url:
        raise ConfigError("SUPABASE_URL is missing")
    try:
        parsed = urlsplit(url)
        hostname = parsed.hostname
    except ValueError as exc:
        raise ConfigError("SUPABASE_URL must be an HTTPS URL with a host") from exc
    if parsed.scheme.lower() != "https" or not hostname:
        raise ConfigError("SUPABASE_URL must be an HTTPS URL with a host")
    if parsed.username or parsed.password or parsed.query or parsed.fragment:
        raise ConfigError("SUPABASE_URL must not contain credentials, query parameters, or fragments")
    if hostname.lower() in {"localhost", "127.0.0.1", "::1"}:
        raise ConfigError("SUPABASE_URL must not target a local host")

    if not key:
        raise ConfigError("SUPABASE_ANON_KEY is missing")
    if key == "anonPublic":
        raise ConfigError("placeholder anonPublic is not a public client key")
    lower_key = key.lower()
    if "service_role" in lower_key or lower_key.startswith("sb_secret_"):
        raise ConfigError("admin or secret Supabase credentials are forbidden in the Android client")

    if key.startswith("sb_publishable_"):
        if not re.fullmatch(r"sb_publishable_[A-Za-z0-9_-]+", key):
            raise ConfigError("SUPABASE_ANON_KEY has an invalid sb_publishable_ format")
        return url, "publishable"

    if not key.startswith("eyJ"):
        raise ConfigError("SUPABASE_ANON_KEY must be a legacy anon JWT or sb_publishable_ key")
    payload = _decode_jwt_payload(key)
    _validate_anon_claims(payload, url, hostname)
    return url, "legacy-anon"


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parent.parent)
    parser.add_argument("--require", action="store_true", help="fail when cloud config is absent or invalid")
    args = parser.parse_args()

    url, key = resolve_public_config(args.root)
    try:
        checked_url, key_kind = validate_public_config(url, key)
    except ConfigError:
        if args.require:
            raise
        print("public cloud configuration is not present; cloudRelease remains blocked")
        return 0

    print(f"public cloud configuration validated for host {urlsplit(checked_url).hostname} ({key_kind} key)")
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except ConfigError as exc:
        raise SystemExit(f"release-config: {exc}")
