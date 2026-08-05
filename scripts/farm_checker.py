"""
farm_checker.py

Centralized farm run checker for the Farm Run Notifier RuneLite plugin.

Reads ALL user documents from Firebase Firestore, checks each user's timers,
and sends Discord notifications to each user's own webhook when their patches
are ready. Runs every 10 minutes via GitHub Actions.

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

PROJECT_ID       = os.environ.get("FIREBASE_PROJECT_ID", "").strip()
SERVICE_ACCOUNT  = os.environ.get("FIREBASE_SERVICE_ACCOUNT", "").strip()

FIRESTORE_BASE = (
    f"https://firestore.googleapis.com/v1/projects/{PROJECT_ID}"
    f"/databases/(default)/documents"
)

FARM_NAMES = {
    "HERB":          "Herb Patches",
    "TREE":          "Tree Patches",
    "FRUIT_TREE":    "Fruit Tree Patches",
    "HARDWOOD_TREE": "Hardwood Tree Patches",
    "SEAWEED":       "Seaweed Patches",
    "CACTUS":        "Cactus Patch",
    "CALQUAT":       "Calquat Patch",
    "CELASTRUS":     "Celastrus Patch",
    "REDWOOD":       "Redwood Patch",
}

# ---------------------------------------------------------------------------
# Google OAuth2 — get a Bearer token from the service account JSON
# ---------------------------------------------------------------------------

def get_access_token(service_account_json: str) -> str:
    """
    Exchange a service account key for a short-lived Google OAuth2 Bearer token.
    Uses only the standard library — no google-auth package required.
    """
    import base64
    import hashlib
    import hmac
    import struct
    import time as _time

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

    # Build JWT manually (header.payload.signature)
    def b64url(data: bytes) -> str:
        return base64.urlsafe_b64encode(data).rstrip(b"=").decode()

    header = b64url(json.dumps({"alg": "RS256", "typ": "JWT"}).encode())
    payload = b64url(json.dumps(claim_set).encode())
    signing_input = f"{header}.{payload}".encode()

    # Sign with RSA-SHA256 using the private key via subprocess (avoids cryptography lib)
    import subprocess, tempfile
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

    # Exchange JWT for an access token
    token_body = (
        f"grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer"
        f"&assertion={jwt_token}"
    ).encode()

    req = urllib.request.Request(token_uri, data=token_body, method="POST")
    req.add_header("Content-Type", "application/x-www-form-urlencoded")

    with urllib.request.urlopen(req, timeout=15) as resp:
        token_data = json.loads(resp.read())

    return token_data["access_token"]

# ---------------------------------------------------------------------------
# Firestore helpers
# ---------------------------------------------------------------------------

def list_all_users(token: str) -> list:
    """Return all documents in the farmtimers collection."""
    url = f"{FIRESTORE_BASE}/farmtimers"
    req = urllib.request.Request(url)
    req.add_header("Authorization", f"Bearer {token}")

    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            data = json.loads(resp.read())
            return data.get("documents", [])
    except urllib.error.HTTPError as e:
        if e.code == 404:
            print("No farmtimers collection found yet.")
            return []
        raise


def clear_timer_field(user_key: str, field_name: str, token: str):
    """Set one timer field to null in the user's document."""
    url = (f"{FIRESTORE_BASE}/farmtimers/{user_key}"
           f"?updateMask.fieldPaths={field_name}")

    body = json.dumps({"fields": {field_name: {"nullValue": None}}}).encode()
    req = urllib.request.Request(url, data=body, method="PATCH")
    req.add_header("Content-Type", "application/json")
    req.add_header("Authorization", f"Bearer {token}")

    try:
        with urllib.request.urlopen(req, timeout=10):
            pass
    except Exception as e:
        print(f"    Warning: could not clear {field_name}: {e}")


def send_discord_webhook(webhook_url: str, message: str):
    """POST a message to a Discord webhook."""
    webhook_url = webhook_url.strip()
    body = json.dumps({"content": message}).encode()
    req = urllib.request.Request(webhook_url, data=body, method="POST")
    req.add_header("Content-Type", "application/json")
    req.add_header("User-Agent", "FarmRunNotifier/1.0 (RuneLite Plugin)")

    try:
        with urllib.request.urlopen(req, timeout=10) as resp:
            print(f"    Discord notified (HTTP {resp.status}).")
    except urllib.error.HTTPError as e:
        error_body = e.read().decode("utf-8", errors="replace")
        print(f"    Discord webhook failed: HTTP {e.code} {e.reason}")
        print(f"    Discord response body: {error_body}")
    except Exception as e:
        print(f"    Discord webhook failed: {e}")

# ---------------------------------------------------------------------------
# Field parsing helpers
# ---------------------------------------------------------------------------

def get_string(fields: dict, key: str) -> str:
    val = fields.get(key, {})
    return val.get("stringValue", "")


def get_int(fields: dict, key: str):
    val = fields.get(key, {})
    if "integerValue" in val:
        try:
            return int(val["integerValue"])
        except ValueError:
            pass
    return None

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
    print(f"Checking {len(documents)} user(s) at {now_ms}ms...\n")

    for doc in documents:
        # Extract user key from the document name path
        doc_name = doc.get("name", "")
        user_key = doc_name.split("/")[-1]
        fields   = doc.get("fields", {})

        webhook_url = get_string(fields, "discord_webhook_url")
        discord_uid = get_string(fields, "discord_user_id")
        mention     = f"<@{discord_uid}> " if discord_uid else ""

        if not webhook_url:
            print(f"  [{user_key}] No webhook URL — skipping.")
            continue

        print(f"  [{user_key}]")
        fired_any = False

        for field_name, display_name in FARM_NAMES.items():
            ready_at_ms = get_int(fields, field_name)
            if ready_at_ms is None:
                continue  # null or missing — no active timer

            if now_ms >= ready_at_ms:
                print(f"    {display_name} READY — notifying.")
                msg = f"{mention}🌿 **{display_name}** are ready to harvest!"
                send_discord_webhook(webhook_url, msg)
                clear_timer_field(user_key, field_name, token)
                fired_any = True
            else:
                remaining_min = (ready_at_ms - now_ms) // 60000
                print(f"    {display_name}: {remaining_min} min remaining.")

        if not fired_any:
            print(f"    No expired timers.")

    print("\nDone.")


if __name__ == "__main__":
    main()
