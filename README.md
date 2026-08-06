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
- `docker-compose.yml` — local Keycloak + Nextcloud for manually testing
  services in `services/`.

## Services

- [`services/sms-otp-authenticator`](services/sms-otp-authenticator/README.md) —
  Keycloak custom Authenticator SPI that sends a login OTP via SMS gateway,
  plus a phone-only (no password) login variant.
- [`services/tface-authenticator`](services/tface-authenticator/README.md) —
  Keycloak custom Authenticator SPI that verifies a camera frame against the
  TFace face recognition service, and logs the matched person in.
- `services/eimzo-authenticator` — Keycloak custom Authenticator SPI that signs a
  challenge with the user's E-IMZO key and verifies it through E-IMZO-SERVER.

## Local testing

One-time host setup:

```
127.0.0.1 keycloak
```

in `/etc/hosts` — OIDC needs one issuer URL that resolves the same from your browser
and from inside the `nextcloud` container, and `keycloak:8080` is published on both
sides. (On a server that talks to TFace, you also need `172.17.6.127 tface.utc.uz`,
and that server's public IP has to be allowlisted on the TFace side — without it
every call comes back 403 before the frame is even looked at.)

Then:

```bash
cp .env.example .env   # then fill in real values
```

```bash
mvn -f services/sms-otp-authenticator/pom.xml clean package && mvn -f services/tface-authenticator/pom.xml clean package && docker compose up -d
```

Keycloak: http://localhost:8180 (admin/admin, or whatever `.env` sets).
Nextcloud: http://localhost:8081.

### Face login into Nextcloud

Face login always calls TFace for real, so `.env` needs working `TFACE_*` credentials
and the host has to reach `tface.utc.uz`. The PINFL the service answers with is what
picks the Keycloak user, so the test user's `pinfl` attribute has to be the PINFL of
whoever stands in front of the camera.

Provision the realm, the Nextcloud OIDC client, the login flow and a test user
(`--login` picks the flow: `sms`, `face`, `sms+face`, or `either` for a user-picked
face-or-phone choice). It prints the client secret:

```bash
python3 scripts/provision_nextcloud_realm.py 998998705191 --login either --pinfl 50905016450010 --username faceuser
```

Point Nextcloud at Keycloak (paste the secret from the previous step):

```bash
docker compose exec -u www-data nextcloud php occ app:install user_oidc
```

```bash
docker compose exec -u www-data nextcloud php occ user_oidc:provider keycloak --clientid=nextcloud --clientsecret=PASTE_SECRET --discoveryuri=http://keycloak:8080/realms/nextcloud/.well-known/openid-configuration --mapping-uid=preferred_username --mapping-email=email --mapping-display-name=name
```

Two more settings, needed **only locally** because this setup is plain HTTP — don't
carry them to a real deployment:

```bash
docker compose exec -u www-data nextcloud php occ config:app:set user_oidc allow_insecure_http --value=1 --type=boolean && docker compose exec -u www-data nextcloud php occ config:system:set allow_local_remote_servers --value=true --type=boolean
```

Now open http://localhost:8081 and log in with "Login with keycloak". Or check the
whole chain from a terminal, no webcam needed:

```bash
bash scripts/test_face_login.sh
```

Notes:

- The camera only works over `https://` or on `http://localhost` — anywhere else the
  login page silently falls back to a file input.
- Docker Hub times out from here, so the Nextcloud image comes from Google's mirror
  (`mirror.gcr.io/library/nextcloud`).
- Rebuilding a JAR needs `docker compose restart keycloak` to take effect. Realms
  survive that, and container recreates, via the `keycloak-data` volume.
- Changing the Keycloak version means wiping that volume first
  (`docker volume rm keycloak-lab_keycloak-data`) — the dev H2 file can't be opened
  by a different version, and Keycloak just fails to start with "Wrong user name or
  password". Re-run the provisioning script afterwards.
- The Keycloak version here tracks the dev server (26.5.4), and the provider POMs
  build against the same version.
