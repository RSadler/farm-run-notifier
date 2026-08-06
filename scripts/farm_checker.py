"""
farm_checker.py

Centralized farm run checker for the Farm Run Notifier RuneLite plugin.

Reads ALL user documents from Firebase Firestore, checks each user's individual
patch timers, and sends Discord notifications when patches are ready or are about
to be ready (warn-before feature). Supports per-patch health tracking.

Per-patch fields in each user document:
  p_{patch_key}_ready   - integerValue: epoch ms when patch is ready (null = no timer)
  p_{patch_key}_health  - stringValue:  HEALTHY / DISEASED / DEAD
  p_{patch_key}_warned  - booleanValue: true if warning notification already sent

User-level fields:
  discord_webhook_url    - stringValue
  discord_user_id        - stringValue (optional, for @mention)
  notify_minutes_before  - integerValue (0 = disabled)

Required GitHub Actions secrets:
  FIREBASE_PROJECT_ID       - Your Firebase project ID
  FIREBASE_SERVICE_ACCOUNT  - Full JSON content of your Firebase service account key
"""

import os
import sys
import json
import time
import urllib.request
import urllib.error

# ---------------------------------------------------------------------------
# Config
# ---------------------------------------------------------------------------

PROJECT_ID      = os.environ.get("FIREBASE_PROJECT_ID", "").strip()
SERVICE_ACCOUNT = os.environ.get("FIREBASE_SERVICE_ACCOUNT", "").strip()

FIRESTORE_BASE = (
    f"https://firestore.googleapis.com/v1/projects/{PROJECT_ID}"
    f"/databases/(default)/documents"
)

# ---------------------------------------------------------------------------
# Google OAuth2 — get a Bearer token from the service account JSON
# ---------------------------------------------------------------------------

def get_access_token(service_account_json: str) -> str:
    import base64
    import time as _time
    import subprocess
    import tempfile

    sa = json.loads(service_account_json)
    client_email = sa["client_email"]
    private_key_pem = sa["private_key"]
    token_uri = sa["token_uri"]

    now = int(_time.time())
    claim_set = {
        "iss": client_email,
        "scope": "https://www.googleapis.com/auth/datastore",
        "aud": token_uri,
        "iat": now,
        "exp": now + 3600,
    }

    def b64url(data: bytes) -> str:
        return base64.urlsafe_b64encode(data).rstrip(b"=").decode()

    header  = b64url(json.dumps({"alg": "RS256", "typ": "JWT"}).encode())
    payload = b64url(json.dumps(claim_set).encode())
    signing_input = f"{header}.{payload}".encode()

    with tempfile.NamedTemporaryFile(delete=False, suffix=".pem", mode="w") as f:
        f.write(private_key_pem)
        pem_path = f.name

    try:
        result = subprocess.run(
            ["openssl", "dgst", "-sha256", "-sign", pem_path],
            input=signing_input,
            capture_output=True,
            timeout=10
        )
        if result.returncode != 0:
            raise RuntimeError(f"openssl dgst failed: {result.stderr.decode()}")
        signature = b64url(result.stdout)
    finally:
        os.unlink(pem_path)

    jwt_token = f"{header}.{payload}.{signature}"

    token_body = (
        f"grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer"
        f"&assertion={jwt_token}"
    ).encode()

    req = urllib.request.Request(token_uri, data=token_body, method="POST")
    req.add_header("Content-Type", "application/x-www-form-urlencoded")
    with urllib.request.urlopen(req, timeout=15) as resp:
        return json.loads(resp.read())["access_token"]

# ---------------------------------------------------------------------------
# Firestore helpers
# ---------------------------------------------------------------------------

def list_all_users(token: str) -> list:
    url = f"{FIRESTORE_BASE}/farmtimers"
    req = urllib.request.Request(url)
    req.add_header("Authorization", f"Bearer {token}")
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            return json.loads(resp.read()).get("documents", [])
    except urllib.error.HTTPError as e:
        if e.code == 404:
            print("No farmtimers collection found yet.")
            return []
        raise


def patch_field(user_key: str, field_name: str, value_obj: dict, token: str):
    """Update a single field in a user document via PATCH + field mask."""
    url = (f"{FIRESTORE_BASE}/farmtimers/{user_key}"
           f"?updateMask.fieldPaths={field_name}")
    body = json.dumps({"fields": {field_name: value_obj}}).encode()
    req = urllib.request.Request(url, data=body, method="PATCH")
    req.add_header("Content-Type", "application/json")
    req.add_header("Authorization", f"Bearer {token}")
    try:
        with urllib.request.urlopen(req, timeout=10):
            pass
    except Exception as e:
        print(f"    Warning: could not update {field_name}: {e}")


def clear_field(user_key: str, field_name: str, token: str):
    patch_field(user_key, field_name, {"nullValue": None}, token)


def set_bool_field(user_key: str, field_name: str, value: bool, token: str):
    patch_field(user_key, field_name, {"booleanValue": value}, token)


def send_discord_webhook(webhook_url: str, message: str):
    webhook_url = webhook_url.strip()
    body = json.dumps({"content": message}).encode()
    req = urllib.request.Request(webhook_url, data=body, method="POST")
    req.add_header("Content-Type", "application/json")
    req.add_header("User-Agent", "FarmRunNotifier/1.0 (RuneLite Plugin)")
    try:
        with urllib.request.urlopen(req, timeout=10) as resp:
            print(f"      Discord notified (HTTP {resp.status}).")
    except urllib.error.HTTPError as e:
        error_body = e.read().decode("utf-8", errors="replace")
        print(f"      Discord webhook failed: HTTP {e.code} {e.reason}")
        print(f"      Discord response: {error_body}")
    except Exception as e:
        print(f"      Discord webhook failed: {e}")

# ---------------------------------------------------------------------------
# Field parsing helpers
# ---------------------------------------------------------------------------

def get_string(fields: dict, key: str) -> str:
    val = fields.get(key, {})
    return val.get("stringValue", "").strip()


def get_int(fields: dict, key: str):
    val = fields.get(key, {})
    if "integerValue" in val:
        try:
            return int(val["integerValue"])
        except (ValueError, TypeError):
            pass
    return None


def get_bool(fields: dict, key: str) -> bool:
    val = fields.get(key, {})
    return bool(val.get("booleanValue", False))


def is_null(fields: dict, key: str) -> bool:
    val = fields.get(key, {})
    return "nullValue" in val or key not in fields

# ---------------------------------------------------------------------------
# Main
# ---------------------------------------------------------------------------

def main():
    missing = [k for k, v in {
        "FIREBASE_PROJECT_ID":      PROJECT_ID,
        "FIREBASE_SERVICE_ACCOUNT": SERVICE_ACCOUNT,
    }.items() if not v]

    if missing:
        print(f"ERROR: Missing secrets: {', '.join(missing)}")
        sys.exit(1)

    print("Authenticating with Firebase...")
    token = get_access_token(SERVICE_ACCOUNT)

    print("Fetching all user timer documents...")
    documents = list_all_users(token)

    if not documents:
        print("No user documents found — nothing to check.")
        return

    now_ms = int(time.time() * 1000)
    print(f"Checking {len(documents)} user(s) at {now_ms} ms...\n")

    for doc in documents:
        doc_name = doc.get("name", "")
        user_key = doc_name.split("/")[-1]
        fields   = doc.get("fields", {})

        webhook_url        = get_string(fields, "discord_webhook_url")
        discord_uid        = get_string(fields, "discord_user_id")
        notify_mins_before = get_int(fields, "notify_minutes_before") or 0
        mention            = f"<@{discord_uid}> " if discord_uid else ""

        if not webhook_url:
            print(f"  [{user_key}] No webhook URL — skipping.")
            continue

        print(f"  [{user_key}]")

        # Find all patch keys from fields: anything ending in "_ready"
        patch_keys = set()
        for field_name in fields:
            if field_name.startswith("p_") and field_name.endswith("_ready"):
                # e.g. "p_falador_herb_ready" → key is "falador_herb"
                patch_keys.add(field_name[2:-6])  # strip "p_" prefix and "_ready" suffix

        if not patch_keys:
            print(f"    No patch timers found.")
            continue

        fired_any = False

        for patch_key in sorted(patch_keys):
            ready_field   = f"p_{patch_key}_ready"
            health_field  = f"p_{patch_key}_health"
            warned_field  = f"p_{patch_key}_warned"

            if is_null(fields, ready_field):
                continue  # No active timer

            ready_at_ms = get_int(fields, ready_field)
            if ready_at_ms is None:
                continue

            health  = get_string(fields, health_field) or "HEALTHY"
            warned  = get_bool(fields, warned_field)

            display_name = patch_key.replace("_", " ").title()

            # --- Patch is ready ---
            if now_ms >= ready_at_ms:
                health_note = ""
                if health == "DISEASED":
                    health_note = " ⚠️ Note: patch was diseased — check before harvesting."
                elif health == "DEAD":
                    print(f"    {display_name}: timer expired but patch is dead — clearing.")
                    clear_field(user_key, ready_field, token)
                    clear_field(user_key, health_field, token)
                    clear_field(user_key, warned_field, token)
                    fired_any = True
                    continue

                print(f"    {display_name}: READY — notifying Discord.")
                msg = f"{mention}🌿 **{display_name}** is ready to harvest!{health_note}"
                send_discord_webhook(webhook_url, msg)

                # Clear all patch fields
                clear_field(user_key, ready_field, token)
                clear_field(user_key, health_field, token)
                clear_field(user_key, warned_field, token)
                fired_any = True

            # --- Warn before ready ---
            elif notify_mins_before > 0 and not warned:
                warn_at_ms = ready_at_ms - notify_mins_before * 60_000
                if now_ms >= warn_at_ms:
                    mins_left = (ready_at_ms - now_ms) // 60_000
                    print(f"    {display_name}: ~{mins_left} min left — sending warning.")
                    msg = (f"{mention}⏰ **{display_name}** will be ready in "
                           f"~{mins_left} minutes.")
                    send_discord_webhook(webhook_url, msg)
                    set_bool_field(user_key, warned_field, True, token)
                    fired_any = True
                else:
                    remaining_min = (ready_at_ms - now_ms) // 60_000
                    print(f"    {display_name}: {remaining_min} min remaining.")

            else:
                remaining_min = (ready_at_ms - now_ms) // 60_000
                print(f"    {display_name}: {remaining_min} min remaining.")

        if not fired_any:
            print(f"    No expired or warning timers.")

    print("\nDone.")


if __name__ == "__main__":
    main()
