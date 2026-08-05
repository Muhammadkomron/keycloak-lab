# TFace Authenticator (Keycloak SPI)

Custom Keycloak `Authenticator` that captures a camera frame on the login page and
verifies it against the TFace face recognition service.

It works in either position of a flow:

- **first factor** (no user yet) — the frame is sent on its own and the PINFL TFace
  matches it to picks the Keycloak user (user attribute `pinfl`). Face-only login.
- **second factor** (user already known, e.g. after the SMS step) — the response has
  to come back carrying that user's `pinfl`.

> **Naming.** TFace returns the value under a JSON key called `inn`, but a 14-digit
> PINFL is what it actually is — an Uzbek tax number is 9 digits. The key stays as the
> service sends it; everything on our side (`pinfl` user attribute, `--pinfl` flags)
> is named for the value.

## Build

```
mvn -f services/tface-authenticator/pom.xml clean package
```

Produces `target/tface-authenticator-1.0.0.jar`.

The accept/reject rules have a self-check that runs without a build:

```
java services/tface-authenticator/src/main/java/uz/uzcloud/keycloak/tface/TfacePolicy.java
```

## Service contract

Request — `POST` to the configured URL, HTTP basic auth, `application/json`:

```json
{ "image": "<base64 JPEG>" }
```

The service identifies the person from the frame alone (1:N) — nothing else is sent.
The field name is an admin-console setting (**Photo Field Name**), default `image`.

> Established by probing the live service, not from a spec. `multipart/form-data`
> makes it answer **500 with an empty body** whatever the part is called; JSON gets a
> proper **400 `"No face data detected."`**. The field name can only be pinned down
> with a photo that actually contains a face — with a blank image every name returns
> that same 400.

Response — only these fields are read, the rest of the payload is ignored:

```json
{
  "liveness": "real", "livenessScore": 0.9866914749145508,
  "deepfake": "real", "deepfakeScore": 0.9849665760993958,
  "faceOcclusion": "clear", "mask": "missing",
  "inn": "51407036610029", "similarity": 0.9999077320098877
}
```

(`inn` here is the PINFL — see the naming note above.)

A score the service returns as `null` counts as `-1`: it fails any real threshold, but
still passes a negative one — which is how a check gets switched off.

### Frame quality matters for anti-spoofing

Recognition survives heavy compression; the anti-spoofing score does not. Same face,
same service, only the JPEG differs:

| Capture | Form field | `deepfakeScore` |
|---|---|---|
| original 185KB portrait | — | 0.985 |
| 640px, quality 0.80 | 75KB | 0.708 |
| **720px, quality 0.85** | **114KB** | **0.986** |
| 800px, quality 0.88 | 134KB | 0.992 — but Keycloak **413**s |

So the login page captures at 720px/0.85: the best score that still fits under
Keycloak's ~128KB form-field limit. Raising it further needs
`quarkus.http.limits.max-form-attribute-size` bumped on the server first.

## Deploy (non-docker Keycloak)

```
cp target/tface-authenticator-*.jar $KEYCLOAK_HOME/providers/
$KEYCLOAK_HOME/bin/kc.sh build
```

The real service is reachable from inside the network only, so the Keycloak host needs

```
172.17.6.127 tface.utc.uz
```

in `/etc/hosts` — the call goes out from the server, not from the user's browser.

## Configure

1. Users need a `pinfl` user attribute holding their PINFL. Keycloak's declarative User
   Profile drops undeclared attributes, so declare `pinfl` under Realm settings → User
   profile first (`scripts/provision_nextcloud_realm.py` does this).
2. Admin Console → Authentication → your flow → add execution **TFace (face
   recognition)** → Required.
3. Gear icon on the execution. Each of the first three falls back to an environment
   variable (docker-compose passes them in from the root `.env`) when left blank:
   - **Service URL** (`TFACE_URL`) — `https://tface.utc.uz/verify`
   - **Basic Auth Username** / **Basic Auth Password** (`TFACE_USERNAME` / `TFACE_PASSWORD`)
   - **Photo Field Name** (`TFACE_PHOTO_FIELD`) — JSON field name, default `image`
   - **Min Similarity** — default `0.75`. The one that decides identity; a real match
     scored `0.9999`, so the default has plenty of headroom. Calibrate against real
     captures before changing it.
   - **Min Liveness Score** / **Min Deepfake Score** — default `0.5`, set negative to disable
   - **Reject Occlusion/Mask** — off by default
4. Set the realm's login theme to `tface`.

The `tface` theme inherits from `sms-otp` so one theme covers both the phone step and
the face step — that means the `sms-otp-authenticator` JAR has to be deployed too. To
run this provider on its own, change `parent=sms-otp` to `parent=keycloak` in
`theme/tface/login/theme.properties`.

## Camera access

`getUserMedia` only works in a secure context: `https://`, or `http://localhost`. On
any other host over plain HTTP the page falls back to a file input (which opens the
camera on phones). Serve Keycloak over HTTPS on the dev server.
