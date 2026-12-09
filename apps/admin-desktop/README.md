# admin-desktop: SUMAK desktop shell (SCRUM-270)

An Electron window around the **admin-web** that each environment's gateway already serves (same bundle, same Keycloak sign-in with Authorization Code + PKCE, same themes and Spanish/Kichwa preferences, see [../admin-web/UI-GUIDE.md](../admin-web/UI-GUIDE.md)). There is no second UI to maintain: a web change reaches the desktop on the next launch. Synthetic data only.

## Run

```bash
cd apps/admin-desktop && npm install
SUMAK_ENV=qa npm start         # dev | qa | prod (default qa); or: npx electron . --env=qa
npm test                       # unit tests of the policy and the logger
```

| Environment | Loads | Notes |
| --- | --- | --- |
| `dev` | `https://sumak-dev-1117037935.us-east-1.elb.amazonaws.com` | Self-signed certificate: set `SUMAK_DEV_CA` to its public PEM (same file as the Android DEV build, default `~/.sumak/tls/dev/selfsigned.crt`). It is trusted for that host only and only if it matches byte for byte. DEV answers only from the operator IP. |
| `qa` | `https://alomotolenninqa1.distribuidauce.org` | Answers only while its lab session is up. |
| `prod` | `SUMAK_PROD_URL` | No domain yet: the window says the environment is not available. |

Addresses live in `src/policy.js` (no secrets). If the server cannot be reached the window shows a plain message; reload with Ctrl+R.

## Packages

```bash
node scripts/build.mjs qa linux     # <dev|qa|prod> <linux|win|mac>; output in dist/<env>/
```

The environment is baked into the package (`resources/environment.json`); the three install side by side (different `appId`). Cross-building Windows/macOS needs the matching host or CI. No code signing, no auto-update, no store distribution (out of scope): unsigned packages trigger the OS warnings.

## Security

`contextIsolation`, `sandbox`, no `nodeIntegration`, no preload and no IPC: the page has no access to Node. Navigation is limited to the environment origin (add an extra origin in `EXTRA_ORIGINS` if Keycloak is ever served from another host); `window.open` and other links go to the system browser only if they are plain `https:`; every device permission is denied; one instance at a time; the menu is removed. Tokens are never written by the shell (the web keeps the access token in memory, the refresh token in `sessionStorage`).

## Logging and observability

JSON lines on stderr with the standard scheme (`timestamp`, `level`, `service`, `version`, `environment`, `message`, `correlation_id`, `operation`, `error_code`); four levels, `DEBUG` only with `SUMAK_LOG_DEBUG=1`; URLs, tokens and user data are never logged. **Scoped exception:** no OpenTelemetry instrumentation; the shell is a thin client with no backend calls of its own (all traffic is the web page's, traced at the gateway). Revisit if the shell ever calls an API.

## Limits (`NOT_RUN`)

- Sign-in and screens against a live environment: QA was down when checked (`ERR_NAME_NOT_RESOLVED`); only the unavailable-environment and load-failure paths were run (Electron 45 on Linux).
- **Push:** the web push uses a service worker and Firebase web messaging, which Electron does not support; the browser notification toggle will not work here. Use the Android app or the browser for push.
- No Windows/macOS build run, no WCAG audit, no code signing.
