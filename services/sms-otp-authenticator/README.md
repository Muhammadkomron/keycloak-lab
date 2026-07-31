# SMS OTP Authenticator (Keycloak SPI)

Custom Keycloak `Authenticator` that sends a one-time passcode over SMS via the
internal SMS gateway and verifies it as a login step.

## Build

```
mvn -f services/sms-otp-authenticator/pom.xml clean package
```

Produces `target/sms-otp-authenticator-1.0.0.jar`.

## Local test (docker compose)

See the root [docker-compose.yml](../../docker-compose.yml) — it starts Keycloak
in dev mode with this module's JAR mounted into `providers/`, and passes the
gateway credentials from the root `.env` into the container as environment
variables (the authenticator falls back to those when the per-execution admin
config is blank — see Configure below). Rebuild + `docker compose up` again to
pick up JAR changes:

```
cp ../../.env.example ../../.env   # then fill in real values, once
mvn -f services/sms-otp-authenticator/pom.xml clean package
docker compose up
```

Keycloak comes up on http://localhost:8180 (admin/admin, or whatever `.env` sets).

## Deploy (non-docker Keycloak)

```
cp target/sms-otp-authenticator-*.jar $KEYCLOAK_HOME/providers/
$KEYCLOAK_HOME/bin/kc.sh build
```

## Configure

1. Users must have a `phoneNumber` user attribute set (whatever format the
   gateway accepts as `to`).
2. Admin Console -> Authentication -> pick/duplicate a flow -> add execution
   "SMS OTP" -> set it to Required or Alternative.
3. Click the gear icon on the execution to configure it. Each field falls back
   to the matching environment variable (set via `.env` in this docker-compose
   setup) when left blank, so in local/dev you often don't need to fill these
   in at all:
   - **SMS Gateway URL** (`SMS_GATEWAY_URL`) — e.g. `http://185.74.5.117:13002/cgi-bin/sendsms`
   - **Gateway Username** / **Gateway Password** (`SMS_GATEWAY_USERNAME` / `SMS_GATEWAY_PASSWORD`)
   - **SMSC** (`SMS_GATEWAY_SMSC`) — e.g. `smsc1`
   - **Sender ID** (`SMS_GATEWAY_FROM`) — e.g. `6100`
   - **OTP Length** / **OTP TTL (seconds)** — no env fallback, defaults to 6 / 300
4. Optionally set the realm's login theme to `sms-otp` to use the bundled OTP
   entry page; otherwise supply your own theme with a `login-sms-otp.ftl`.

In production, prefer setting real values in the Admin Console (or Keycloak's
vault) over relying on container env vars — never hardcode credentials in the
Java code.
