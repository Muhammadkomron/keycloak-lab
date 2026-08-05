#!/usr/bin/env python3
"""Provision a Keycloak realm for password-less login (phone+OTP and/or face), e.g. for Nextcloud SSO.

Creates (idempotently, safe to re-run):
  - a realm
  - an OIDC confidential client for Nextcloud, and prints its secret
  - a top-level browser flow holding the executions the chosen --login mode needs
  - binds that flow as the realm's browser flow, with the matching login theme
  - a test user with the phoneNumber/pinfl attributes and no password credential

Reads Keycloak admin credentials and base URL from the repo-root .env (or environment).

Usage:
  python3 scripts/provision_nextcloud_realm.py <phone-number> [--login sms|sms+face|face] [--pinfl 50905016450010]
"""
import argparse
import json
import os
import urllib.error
import urllib.parse
import urllib.request

ENV_PATH = os.path.join(os.path.dirname(__file__), "..", ".env")

# Each login mode: flow alias, executions in order, requirement, login theme.
# ALTERNATIVE means the user picks between the executions, REQUIRED chains them.
LOGIN_MODES = {
    "sms": ("sms-only-browser", ["sms-login-authenticator"], "REQUIRED", "sms-otp"),
    "sms+face": ("sms-face-browser", ["sms-login-authenticator", "tface-authenticator"], "REQUIRED", "tface"),
    "face": ("face-only-browser", ["tface-authenticator"], "REQUIRED", "tface"),
    "either": ("sms-or-face-browser", ["tface-authenticator", "sms-login-authenticator"], "ALTERNATIVE", "tface"),
}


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
    else:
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
        print("created client 'nextcloud'")
        status, clients = request("GET", f"{base_url}/admin/realms/{realm}/clients?clientId=nextcloud", token)

    client_uuid = clients[0]["id"]
    status, secret = request("GET", f"{base_url}/admin/realms/{realm}/clients/{client_uuid}/client-secret", token)
    print(f"client 'nextcloud' secret: {secret.get('value')}")
    return client_uuid


def ensure_flow(base_url, token, realm, alias, providers, requirement):
    status, flows = request("GET", f"{base_url}/admin/realms/{realm}/authentication/flows", token)
    if not any(f["alias"] == alias for f in flows):
        status, body = request("POST", f"{base_url}/admin/realms/{realm}/authentication/flows", token, {
            "alias": alias,
            "providerId": "basic-flow",
            "topLevel": True,
            "builtIn": False,
        })
        print(f"created flow '{alias}' -> {status}")

    executions_url = f"{base_url}/admin/realms/{realm}/authentication/flows/{alias}/executions"
    status, executions = request("GET", executions_url, token)
    # Executions are appended in order, so adding them in `providers` order is
    # what puts e.g. the face step after the phone step.
    for provider in providers:
        if not any(e.get("providerId") == provider for e in executions):
            status, body = request("POST", f"{executions_url}/execution", token, {"provider": provider})
            print(f"added '{provider}' execution -> {status}")

    status, executions = request("GET", executions_url, token)
    for execution in executions:
        if execution.get("providerId") in providers and execution.get("requirement") != requirement:
            execution["requirement"] = requirement
            status, body = request("PUT", executions_url, token, execution)
            print(f"set '{execution['providerId']}' execution to {requirement} -> {status}")

    return alias


def bind_browser_flow(base_url, token, realm, alias, theme):
    status, realm_repr = request("GET", f"{base_url}/admin/realms/{realm}", token)
    changed = False
    if realm_repr.get("browserFlow") != alias:
        realm_repr["browserFlow"] = alias
        changed = True
    if realm_repr.get("loginTheme") != theme:
        realm_repr["loginTheme"] = theme
        changed = True
    if not changed:
        print("realm browserFlow/loginTheme already set")
        return
    status, body = request("PUT", f"{base_url}/admin/realms/{realm}", token, realm_repr, expect_json=False)
    print(f"bound browserFlow='{alias}' and loginTheme='{theme}' on realm '{realm}' -> {status}")


def ensure_tface_url(base_url, token, realm, alias, tface_url):
    """Point the TFace execution at a service URL. Everything else (credentials,
    thresholds) is left to the Admin Console -- secrets don't belong in a CLI arg."""
    status, executions = request(
        "GET", f"{base_url}/admin/realms/{realm}/authentication/flows/{alias}/executions", token
    )
    execution = next((e for e in executions if e.get("providerId") == "tface-authenticator"), None)
    if execution is None:
        return
    if execution.get("authenticationConfig"):
        print("tface execution already configured, leaving as-is")
        return
    status, body = request(
        "POST",
        f"{base_url}/admin/realms/{realm}/authentication/executions/{execution['id']}/config",
        token,
        {"alias": "tface", "config": {"tfaceUrl": tface_url}},
        expect_json=False,
    )
    print(f"set tface Service URL to {tface_url} -> {status}")


def ensure_user_attributes(base_url, token, realm, names):
    """Keycloak's declarative User Profile silently drops attributes that
    aren't declared in the realm's schema -- even when set via the admin
    API -- so phoneNumber/pinfl have to be registered here first."""
    status, config = request("GET", f"{base_url}/admin/realms/{realm}/users/profile", token)
    declared = {a.get("name") for a in config.get("attributes", [])}
    missing = [name for name in names if name not in declared]
    if not missing:
        print(f"user profile already declares {names}")
        return
    for name in missing:
        config.setdefault("attributes", []).append({
            "name": name,
            "displayName": name,
            "permissions": {"view": ["admin", "user"], "edit": ["admin", "user"]},
            "multivalued": False,
        })
    status, body = request("PUT", f"{base_url}/admin/realms/{realm}/users/profile", token, config, expect_json=False)
    print(f"declared {missing} in user profile -> {status}")


def ensure_test_user(base_url, token, realm, username, attributes):
    # email/first/last are filled in too: without them Keycloak stops the login on
    # a VERIFY_PROFILE required action, and Nextcloud wants them for the account anyway.
    profile = {
        "username": username,
        "enabled": True,
        "emailVerified": True,
        "email": f"{username}@example.com",
        "firstName": username,
        "lastName": "Test",
        "attributes": {name: [value] for name, value in attributes.items()},
    }
    status, users = request("GET", f"{base_url}/admin/realms/{realm}/users?username={username}&exact=true", token)
    if status == 200 and users:
        user_id = users[0]["id"]
        profile["attributes"] = {**users[0].get("attributes", {}), **profile["attributes"]}
        status, body = request("PUT", f"{base_url}/admin/realms/{realm}/users/{user_id}", token, {**users[0], **profile}, expect_json=False)
        print(f"updated existing user '{username}' with {attributes} -> {status}")
        return
    status, body = request("POST", f"{base_url}/admin/realms/{realm}/users", token, profile, expect_json=False)
    print(f"created user '{username}' with {attributes} -> {status}")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("phone", help="Phone number for the test user (must match what the SMS gateway accepts as 'to')")
    parser.add_argument("--realm", default="nextcloud")
    parser.add_argument("--username", default="smsuser")
    parser.add_argument("--login", choices=sorted(LOGIN_MODES), default="sms", help="which login steps the browser flow gets")
    parser.add_argument("--pinfl", help="PINFL for the test user (required for the face modes -- TFace matches on it)")
    parser.add_argument("--tface-url", help="Service URL for the TFace execution (credentials stay in the Admin Console)")
    parser.add_argument("--base-url", default=os.environ.get("KC_BASE_URL", "http://localhost:8180"))
    parser.add_argument(
        "--redirect-uri",
        action="append",
        help="OIDC redirect URI for the Nextcloud client (repeatable). Defaults to placeholders.",
    )
    args = parser.parse_args()

    alias, providers, requirement, theme = LOGIN_MODES[args.login]
    uses_face = "tface-authenticator" in providers
    if uses_face and not args.pinfl:
        parser.error(f"--login {args.login} needs --pinfl (the PINFL TFace will match the face to)")

    load_dotenv(ENV_PATH)
    base_url = args.base_url
    redirect_uris = args.redirect_uri or [
        "https://nextcloud.local/apps/user_oidc/code",
        "http://localhost:8081/apps/user_oidc/code",
    ]
    attributes = {"phoneNumber": args.phone}
    if args.pinfl:
        attributes["pinfl"] = args.pinfl

    token = get_admin_token(base_url)
    ensure_realm(base_url, token, args.realm)
    ensure_client(base_url, token, args.realm, redirect_uris)
    ensure_flow(base_url, token, args.realm, alias, providers, requirement)
    bind_browser_flow(base_url, token, args.realm, alias, theme)
    if uses_face and args.tface_url:
        ensure_tface_url(base_url, token, args.realm, alias, args.tface_url)
    ensure_user_attributes(base_url, token, args.realm, list(attributes))
    ensure_test_user(base_url, token, args.realm, args.username, attributes)

    print()
    print(f"Try it: {base_url}/realms/{args.realm}/account/")


if __name__ == "__main__":
    main()
