#!/usr/bin/env python3
"""Bulk-load pinfl/phoneNumber onto existing Keycloak users from a CSV.

Face login matches a person by the PINFL TFace returns; SMS login matches by phone.
Neither works until those attributes exist on the user, and Keycloak's declarative
User Profile silently drops attributes it doesn't declare -- so this declares them
first, then fills them in.

CSV needs a header row; `username` plus at least one of `pinfl` / `phone`:

    username,pinfl,phone
    aafanasyev,50905016450010,998901234567
    abahtiyorov,50905016450011,

Usage:
  export KC_BOOTSTRAP_ADMIN_USERNAME=... KC_BOOTSTRAP_ADMIN_PASSWORD=...
  python3 scripts/load_user_attributes.py users.csv --realm telecom-cloud \\
      --base-url https://keycloak.dev.uzinfra.uz --dry-run
"""
import argparse
import csv
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from provision_nextcloud_realm import (  # noqa: E402
    ENV_PATH,
    ensure_user_attributes,
    get_admin_token,
    load_dotenv,
    request,
)


def digits(value):
    """Stored phone numbers are digits-only -- SmsLoginAuthenticator normalises
    submitted input the same way, so '+998 90 123 45 67' has to land as digits."""
    return "".join(c for c in (value or "") if c.isdigit())


def read_rows(path):
    with open(path, newline="", encoding="utf-8-sig") as f:
        reader = csv.DictReader(f)
        if "username" not in (reader.fieldnames or []):
            raise SystemExit(f"{path}: no 'username' column, got {reader.fieldnames}")
        for line, row in enumerate(reader, start=2):
            username = (row.get("username") or "").strip()
            if not username:
                continue
            attributes = {}
            pinfl = digits(row.get("pinfl"))
            phone = digits(row.get("phone") or row.get("phoneNumber"))
            if pinfl:
                attributes["pinfl"] = pinfl
            if phone:
                attributes["phoneNumber"] = phone
            if not attributes:
                print(f"  строка {line}: у '{username}' нет ни pinfl, ни phone -- пропуск")
                continue
            yield username, attributes


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("csv_path", help="CSV with username,pinfl,phone")
    parser.add_argument("--realm", required=True)
    parser.add_argument("--base-url", default=os.environ.get("KC_BASE_URL", "http://localhost:8180"))
    parser.add_argument("--dry-run", action="store_true", help="show what would change, touch nothing")
    args = parser.parse_args()

    rows = list(read_rows(args.csv_path))
    if not rows:
        raise SystemExit("нечего загружать")

    load_dotenv(ENV_PATH)
    token = get_admin_token(args.base_url)

    if args.dry_run:
        print(f"-- dry-run, реалма '{args.realm}', {len(rows)} строк --")
    else:
        ensure_user_attributes(args.base_url, token, args.realm, ["pinfl", "phoneNumber"])

    updated = missing = 0
    for username, attributes in rows:
        status, users = request(
            "GET", f"{args.base_url}/admin/realms/{args.realm}/users?username={username}&exact=true", token
        )
        if status != 200 or not users:
            print(f"  НЕТ ТАКОГО: {username}")
            missing += 1
            continue
        user = users[0]
        if args.dry_run:
            print(f"  {username}: {user.get('attributes') or {}} -> {attributes}")
            updated += 1
            continue
        user["attributes"] = {
            **(user.get("attributes") or {}),
            **{name: [value] for name, value in attributes.items()},
        }
        status, body = request(
            "PUT", f"{args.base_url}/admin/realms/{args.realm}/users/{user['id']}", token, user, expect_json=False
        )
        if status in (204, 200):
            updated += 1
        else:
            print(f"  ОШИБКА {username} -> {status} {body}")

    print(f"\nобновлено: {updated}, не найдено: {missing}")


if __name__ == "__main__":
    main()
