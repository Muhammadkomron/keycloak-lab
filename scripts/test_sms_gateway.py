#!/usr/bin/env python3
"""Send a one-off test SMS through the gateway to manually verify connectivity/creds."""
import os
import sys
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


def send_sms(to, text):
    params = {
        "username": os.environ["SMS_GATEWAY_USERNAME"],
        "password": os.environ["SMS_GATEWAY_PASSWORD"],
        "smsc": os.environ.get("SMS_GATEWAY_SMSC", "smsc1"),
        "to": to,
        "text": text,
        "from": os.environ.get("SMS_GATEWAY_FROM", ""),
        "charset": "utf8",
    }
    url = f"{os.environ['SMS_GATEWAY_URL']}?{urllib.parse.urlencode(params)}"
    with urllib.request.urlopen(url, timeout=10) as response:
        return response.status, response.read().decode()


if __name__ == "__main__":
    if len(sys.argv) != 3:
        print("usage: test_sms_gateway.py <msisdn> <text>")
        sys.exit(1)
    load_dotenv(ENV_PATH)
    status, body = send_sms(sys.argv[1], sys.argv[2])
    print(status, body)
