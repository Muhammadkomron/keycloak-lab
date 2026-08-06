# eimzo-authenticator

Password-less login with an E-IMZO digital signature key.

The login page asks the E-IMZO desktop app on the user's machine for their keys,
has the chosen one sign a challenge, and posts the resulting PKCS#7 back.
E-IMZO-SERVER verifies the signature, the certificate chain and the revocation
status; the PINFL in that certificate picks the Keycloak user — the same `pinfl`
attribute the face login matches on.

Protocol notes are in [the E-IMZO integration docs](https://github.com/qo0p/e-imzo-doc).

## How the pieces line up

```
browser  --ws://127.0.0.1:64646--> E-IMZO.exe        (list keys, sign)
browser  --form post-----------> Keycloak            (this authenticator)
Keycloak --GET /frontend/challenge--> E-IMZO-SERVER  (issues the challenge)
Keycloak --POST /backend/auth------> E-IMZO-SERVER   (verifies, returns the certificate)
```

The challenge lives in E-IMZO-SERVER's memory for 120 seconds and is burned on
use, so a rejected attempt gets a fresh one rather than a retry of the old.

## Configuration

Set on the flow execution in the Admin Console, or as environment variables:

| Config | Env | What it is |
|---|---|---|
| `eimzoServerUrl` | `EIMZO_SERVER_URL` | Base URL of E-IMZO-SERVER, e.g. `http://e-imzo-server:8080` |
| `eimzoSiteHost` | `EIMZO_SITE_HOST` | Domain sent as the `Host` header on `/backend/auth` |
| `eimzoApiKeys` | `EIMZO_API_KEYS` | `domain,key` pairs the page installs before talking to the desktop app |
| `eimzoAllowUnverified` | `EIMZO_ALLOW_UNVERIFIED` | Test switch, see below. Off by default |

The API key is issued per domain. The built-in default is the `localhost` /
`127.0.0.1` pair published in the E-IMZO docs, which only works when the login
page is served from localhost — a real domain needs its own key.

`Host` is a restricted header for the JDK http client. If E-IMZO-SERVER rejects
the domain, start Keycloak with `-Djdk.httpclient.allowRestrictedHeaders=host`.

## The test switch

`eimzoAllowUnverified=true` **is not authentication.** With no E-IMZO-SERVER to
verify against, the authenticator believes the certificate subject the browser
posts — anyone who can post the form can claim any PINFL. It exists so the page
and the desktop app can be wired up before E-IMZO-SERVER is reachable.

Guards, because a stand-in that quietly looks real is worse than no stand-in:

- off unless explicitly switched on, and it does nothing while a server URL is set
- every use logs a WARN naming the realm and the subject it trusted
- the login page carries a banner saying the signature is not being checked

Turn it off the moment E-IMZO-SERVER answers.

## Self-check

Runs without a build:

```bash
java src/main/java/uz/uzcloud/keycloak/eimzo/EimzoPinfl.java
```

It covers the trap that class exists for: an employee certificate carries the
company INN under `1.2.860.3.16.1.1` right next to the person's PINFL under
`1.2.860.3.16.1.2`, and mixing them up logs someone in as their employer.

## Known ceiling

PFX keys only. ID-cards and USB tokens sit behind the `idcard` / `ftjc` / `ckc`
plugins of the same WebSocket API — add them when someone actually has one.
