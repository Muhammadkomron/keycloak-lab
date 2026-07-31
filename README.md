# keycloak-lab

Lab for Keycloak customizations and the tooling around them.

## Layout

- `services/<name>/` — deployable services. Each is self-contained with its
  own build file (e.g. `services/sms-otp-authenticator` is a Maven module
  producing a Keycloak provider JAR). Add new services as sibling
  directories here.
- `scripts/` — one-off utility/ops scripts (any language), not deployed
  anywhere.
- `.env` / `.env.example` — single shared credentials file at repo root, read
  by both `docker-compose.yml` and `scripts/*.py`. `.env` is gitignored;
  `.env.example` documents the keys and is committed.
- `docker-compose.yml` — local Keycloak instance for manually testing
  services in `services/`.

## Services

- [`services/sms-otp-authenticator`](services/sms-otp-authenticator/README.md) —
  Keycloak custom Authenticator SPI that sends a login OTP via SMS gateway.

## Local testing

```
cp .env.example .env   # then fill in real values
mvn -f services/sms-otp-authenticator/pom.xml clean package
docker compose up
```

Keycloak: http://localhost:8180 (admin/admin, or whatever you set in `.env`).
