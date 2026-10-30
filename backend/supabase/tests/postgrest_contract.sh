#!/usr/bin/env bash
set -euo pipefail

# Real-API contract smoke test. It never uses a service-role key and creates only one
# synthetic notebook inside the caller's test account, deleting it before exit.
# Required environment: INKLOOM_SUPABASE_URL, INKLOOM_ANON_KEY,
# INKLOOM_ACCESS_TOKEN, INKLOOM_TEST_USER_ID.
: "${INKLOOM_SUPABASE_URL:?set INKLOOM_SUPABASE_URL to the isolated project URL}"
: "${INKLOOM_ANON_KEY:?set INKLOOM_ANON_KEY to the public anon/publishable key}"
: "${INKLOOM_ACCESS_TOKEN:?set INKLOOM_ACCESS_TOKEN to the least-privileged test user's access token}"
: "${INKLOOM_TEST_USER_ID:?set INKLOOM_TEST_USER_ID to that test user's UUID}"

base="${INKLOOM_SUPABASE_URL%/}"
tmp="$(mktemp -d)"
chmod 700 "$tmp"
trap 'rm -rf "$tmp"' EXIT

request() {
  local method="$1" path="$2" body="${3-}" out="$tmp/response.json"
  local -a args=(--silent --show-error --output "$out" --write-out '%{http_code}'
    -X "$method" "$base$path"
    -H "apikey: $INKLOOM_ANON_KEY"
    -H "Authorization: Bearer $INKLOOM_ACCESS_TOKEN"
    -H 'Accept: application/json')
  if [[ -n "$body" ]]; then
    args+=(-H 'Content-Type: application/json' --data "$body")
  fi
  status="$(curl "${args[@]}")"
  response="$(cat "$out")"
}

assert_status() {
  local expected="$1"
  [[ "$status" == "$expected" ]] || { printf 'unexpected HTTP status %s (wanted %s)\n' "$status" "$expected" >&2; exit 1; }
}

assert_json() {
  local expression="$1"
  RESPONSE_JSON="$response" EXPECTED_USER="$INKLOOM_TEST_USER_ID" python3 - "$expression" <<'PY'
import json, os, sys
expr = sys.argv[1]
value = json.loads(os.environ["RESPONSE_JSON"])
if expr == "capability":
    ok = isinstance(value, list) and len(value) == 1 and value[0].get("schema_version") == "sync_convergence.v1"
elif expr == "insert":
    ok = isinstance(value, list) and len(value) == 1 and value[0].get("applied") is True and value[0].get("inserted") is True and value[0].get("conflict") is False and int(value[0]["current_row"]["sync_version"]) > 0
elif expr == "update":
    ok = isinstance(value, list) and len(value) == 1 and value[0].get("applied") is True and value[0].get("inserted") is False and value[0].get("conflict") is False
elif expr == "conflict":
    ok = isinstance(value, list) and len(value) == 1 and value[0].get("applied") is False and value[0].get("inserted") is False and value[0].get("conflict") is True and value[0].get("current_row", {}).get("title_enc") == "\\x01"
elif expr == "row":
    ok = isinstance(value, list) and len(value) == 1 and value[0].get("user_id") == os.environ["EXPECTED_USER"] and value[0].get("title_enc") == "\\x01"
else:
    raise SystemExit(f"unknown assertion {expr}")
if not ok:
    raise SystemExit(f"contract assertion {expr} failed: {json.dumps(value, sort_keys=True)}")
PY
}

request POST /rest/v1/rpc/sync_capabilities '{}'
assert_status 200
assert_json capability

row_id="$(python3 - <<'PY'
import uuid
print(uuid.uuid4())
PY
)"
insert_body="$(ROW_ID="$row_id" python3 - <<'PY'
import json, os
print(json.dumps({"p_table":"notebooks","p_payload":{
    "id": os.environ["ROW_ID"], "user_id":"00000000-0000-0000-0000-000000000000",
    "title_enc":"\\x0011", "cover_color":None, "folder_id":None,
    "document_kind":"notes", "last_page_index":0, "last_opened_at":None,
    "file_asset_id":None, "file_mime_type":None, "original_filename":None,
    "language":"ar", "sort_order":0, "deleted_at":None
}, "p_expected_version":None}))
PY
)"
request POST /rest/v1/rpc/sync_apply_row "$insert_body"
assert_status 200
assert_json insert
insert_version="$(RESPONSE_JSON="$response" python3 - <<'PY'
import json, os
print(json.loads(os.environ["RESPONSE_JSON"])[0]["current_row"]["sync_version"])
PY
)"

update_body="$(ROW_ID="$row_id" VERSION="$insert_version" python3 - <<'PY'
import json, os
print(json.dumps({"p_table":"notebooks","p_payload":{"id":os.environ["ROW_ID"],"title_enc":"\\x01"},"p_expected_version":int(os.environ["VERSION"])}))
PY
)"
request POST /rest/v1/rpc/sync_apply_row "$update_body"
assert_status 200
assert_json update

request POST /rest/v1/rpc/sync_apply_row "$update_body"
assert_status 200
assert_json conflict

request GET "/rest/v1/notebooks?id=eq.${row_id}&select=id,user_id,title_enc,sync_version&limit=1"
assert_status 200
assert_json row

# Cleanup is scoped to this synthetic ID. A failed run may leave one harmless test row;
# rerun the same DELETE manually only in the isolated test account after reviewing the ID.
request DELETE "/rest/v1/notebooks?id=eq.${row_id}"
assert_status 204
printf 'PASS: sync_capabilities, authenticated CAS insert/update/conflict, RLS row read, cleanup\n'
