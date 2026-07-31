#!/usr/bin/env python3
"""Provision a Keycloak realm for password-less, phone+OTP-only login (e.g. for Nextcloud SSO).

Creates (idempotently, safe to re-run):
  - a realm
  - an OIDC confidential client (placeholder redirect URIs -- edit once Nextcloud is reachable)
  - a top-level "sms-only-browser" auth flow with a single REQUIRED "SMS Login" execution
  - binds that flow as the realm's browser flow
  - a test user with the given phoneNumber attribute and no password credential

Reads Keycloak admin credentials and base URL from the repo-root .env (or environment).

Usage:
  python3 scripts/provision_nextcloud_realm.py <phone-number> [--realm nextcloud] [--username smsuser]
"""
import argparse
import json
import os
import urllib.error
import urllib.parse
import urllib.request

ENV_PATH = os.path.join(os.path.dirname(__file__), "..", ".env")


def load_dotenv(path):
    if not os.path.exists(path):
        return
    with open(path) as f:
        for line in f:
            line = line.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            key, value = line.split("=", 1)
            os.environ.setdefault(key.strip(), value.strip())


def request(method, url, token=None, body=None, expect_json=True):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", f"Bearer {token}")
    try:
        with urllib.request.urlopen(req, timeout=10) as response:
            raw = response.read()
            return response.status, (json.loads(raw) if raw and expect_json else raw)
    except urllib.error.HTTPError as e:
        return e.code, e.read()


def get_admin_token(base_url):
    data = urllib.parse.urlencode({
        "username": os.environ.get("KC_BOOTSTRAP_ADMIN_USERNAME", "admin"),
        "password": os.environ.get("KC_BOOTSTRAP_ADMIN_PASSWORD", "admin"),
        "grant_type": "password",
        "client_id": "admin-cli",
    }).encode()
    req = urllib.request.Request(
        f"{base_url}/realms/master/protocol/openid-connect/token", data=data, method="POST"
    )
    with urllib.request.urlopen(req, timeout=10) as response:
        return json.load(response)["access_token"]


def ensure_realm(base_url, token, realm):
    status, _ = request("GET", f"{base_url}/admin/realms/{realm}", token, expect_json=False)
    if status == 200:
        print(f"realm '{realm}' already exists")
        return
    status, body = request("POST", f"{base_url}/admin/realms", token, {
        "realm": realm,
        "enabled": True,
        "displayName": "Nextcloud SSO (phone + OTP login)",
    })
    print(f"created realm '{realm}' -> {status}")


def ensure_client(base_url, token, realm, redirect_uris):
    status, clients = request("GET", f"{base_url}/admin/realms/{realm}/clients?clientId=nextcloud", token)
    if status == 200 and clients:
        print("client 'nextcloud' already exists, leaving as-is (delete it in Admin Console to regenerate)")
        return None
    status, body = request("POST", f"{base_url}/admin/realms/{realm}/clients", token, {
        "clientId": "nextcloud",
        "protocol": "openid-connect",
        "publicClient": False,
        "standardFlowEnabled": True,
        "directAccessGrantsEnabled": False,
        "redirectUris": redirect_uris,
        "webOrigins": ["+"],
        "secret": None,
    })
    if status not in (201, 204):
        print(f"failed to create client -> {status} {body}")
        return None
    status, clients = request("GET", f"{base_url}/admin/realms/{realm}/clients?clientId=nextcloud", token)
    client_uuid = clients[0]["id"]
    status, secret = request("GET", f"{base_url}/admin/realms/{realm}/clients/{client_uuid}/client-secret", token)
    print(f"created client 'nextcloud', secret: {secret.get('value')}")
    return client_uuid


def ensure_flow(base_url, token, realm):
    alias = "sms-only-browser"
    status, flows = request("GET", f"{base_url}/admin/realms/{realm}/authentication/flows", token)
    existing = next((f for f in flows if f["alias"] == alias), None)
    if not existing:
        status, body = request("POST", f"{base_url}/admin/realms/{realm}/authentication/flows", token, {
            "alias": alias,
            "providerId": "basic-flow",
            "topLevel": True,
            "builtIn": False,
        })
        print(f"created flow '{alias}' -> {status}")

    status, executions = request(
        "GET", f"{base_url}/admin/realms/{realm}/authentication/flows/{alias}/executions", token
    )
    has_sms_login = any(e.get("providerId") == "sms-login-authenticator" for e in executions)
    if not has_sms_login:
        status, body = request(
            "POST",
            f"{base_url}/admin/realms/{realm}/authentication/flows/{alias}/executions/execution",
            token,
            {"provider": "sms-login-authenticator"},
        )
        print(f"added SMS Login execution -> {status}")

    status, executions = request(
        "GET", f"{base_url}/admin/realms/{realm}/authentication/flows/{alias}/executions", token
    )
    for execution in executions:
        if execution.get("providerId") == "sms-login-authenticator" and execution.get("requirement") != "REQUIRED":
            execution["requirement"] = "REQUIRED"
            status, body = request(
                "PUT", f"{base_url}/admin/realms/{realm}/authentication/flows/{alias}/executions", token, execution
            )
            print(f"set SMS Login execution to REQUIRED -> {status}")

    return alias


def bind_browser_flow(base_url, token, realm, alias):
    status, realm_repr = request("GET", f"{base_url}/admin/realms/{realm}", token)
    changed = False
    if realm_repr.get("browserFlow") != alias:
        realm_repr["browserFlow"] = alias
        changed = True
    if realm_repr.get("loginTheme") != "sms-otp":
        realm_repr["loginTheme"] = "sms-otp"
        changed = True
    if not changed:
        print(f"realm browserFlow/loginTheme already set")
        return
    status, body = request("PUT", f"{base_url}/admin/realms/{realm}", token, realm_repr, expect_json=False)
    print(f"bound browserFlow='{alias}' and loginTheme='sms-otp' on realm '{realm}' -> {status}")


def ensure_phone_number_attribute(base_url, token, realm):
    """Keycloak's declarative User Profile silently drops attributes that
    aren't declared in the realm's schema -- even when set via the admin
    API -- so phoneNumber has to be registered here first."""
    status, config = request("GET", f"{base_url}/admin/realms/{realm}/users/profile", token)
    if any(a.get("name") == "phoneNumber" for a in config.get("attributes", [])):
        print("user profile already declares 'phoneNumber'")
        return
    config.setdefault("attributes", []).append({
        "name": "phoneNumber",
        "displayName": "Phone Number",
        "permissions": {"view": ["admin", "user"], "edit": ["admin", "user"]},
        "multivalued": False,
    })
    status, body = request("PUT", f"{base_url}/admin/realms/{realm}/users/profile", token, config, expect_json=False)
    print(f"declared 'phoneNumber' in user profile -> {status}")


def ensure_test_user(base_url, token, realm, username, phone):
    status, users = request("GET", f"{base_url}/admin/realms/{realm}/users?username={username}&exact=true", token)
    if status == 200 and users:
        user_id = users[0]["id"]
        users[0]["attributes"] = {**users[0].get("attributes", {}), "phoneNumber": [phone]}
        users[0]["enabled"] = True
        status, body = request("PUT", f"{base_url}/admin/realms/{realm}/users/{user_id}", token, users[0], expect_json=False)
        print(f"updated existing user '{username}' phoneNumber -> {status}")
        return
    status, body = request("POST", f"{base_url}/admin/realms/{realm}/users", token, {
        "username": username,
        "enabled": True,
        "emailVerified": True,
        "attributes": {"phoneNumber": [phone]},
    }, expect_json=False)
    print(f"created user '{username}' with phoneNumber={phone} -> {status}")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("phone", help="Phone number for the test user (must match what the SMS gateway accepts as 'to')")
    parser.add_argument("--realm", default="nextcloud")
    parser.add_argument("--username", default="smsuser")
    parser.add_argument("--base-url", default=os.environ.get("KC_BASE_URL", "http://localhost:8180"))
    parser.add_argument(
        "--redirect-uri",
        action="append",
        help="OIDC redirect URI for the Nextcloud client (repeatable). Defaults to placeholders.",
    )
    args = parser.parse_args()

    load_dotenv(ENV_PATH)
    base_url = args.base_url
    redirect_uris = args.redirect_uri or [
        "https://nextcloud.local/apps/user_oidc/code",
        "http://localhost:8081/apps/user_oidc/code",
    ]

    token = get_admin_token(base_url)
    ensure_realm(base_url, token, args.realm)
    ensure_client(base_url, token, args.realm, redirect_uris)
    alias = ensure_flow(base_url, token, args.realm)
    bind_browser_flow(base_url, token, args.realm, alias)
    ensure_phone_number_attribute(base_url, token, args.realm)
    ensure_test_user(base_url, token, args.realm, args.username, args.phone)

    print()
    print(f"Try it: {base_url}/realms/{args.realm}/account/")


if __name__ == "__main__":
    main()
