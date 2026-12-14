# mobile: SUMAK app (SCRUM-177, SCRUM-269, SCRUM-315)

Expo SDK 51 (React Native). This first client slice is citizen-only: Keycloak password-demo sign-in accepts only an access token whose `realm_access.roles` explicitly contains `CITIZEN`. Mixed-role accounts see only the citizen UI. Credentials are never stored, and the access token remains in memory only. Home provides a greeting and Telegram entry point; Settings provide theme/language preferences. Logout is in the top bar. Design rules and layout: [UI-GUIDE.md](UI-GUIDE.md). Synthetic data only.

There are two ways to run it: the Android packages below, which call each gateway directly over HTTPS, or the local setup (browser, Expo Go), which reaches DEV through the proxy of `apps/admin-web`; set that up first ([../admin-web/README.md](../admin-web/README.md)).

## Android packages

From the repository root (needs Docker only; the first build downloads the image and dependencies):

```bash
scripts/dev/build-apk.sh all      # or dev | qa | prod; output in apps/mobile/dist-apk/
```

| APK | App name | Package | Gateway | Realm |
| --- | --- | --- | --- | --- |
| `sumak-dev.apk` | SUMAK DEV | `ec.edu.uce.sumak.dev` | `sumak-dev-1117037935.us-east-1.elb.amazonaws.com` | `sumak-dev` |
| `sumak-qa.apk` | SUMAK QA | `ec.edu.uce.sumak.qa` | `alomotolenninqa1.distribuidauce.org` | `sumak-qa` |
| `sumak-prod.apk` | SUMAK | `ec.edu.uce.sumak` | `alomotolenninprod1.distribuidauce.org` (QA name with `qa` replaced by `prod`; override with `SUMAK_PROD_API_URL`) | `sumak-prod` |

The three install side by side. Settings live in `environments.js`; `APP_ENV` selects one (`app.config.js`). Cleartext traffic is disabled in all three.

- **DEV** trusts a self-signed certificate for the load balancer name only. The build reads the public certificate from `SUMAK_DEV_CA` (default `~/.sumak/tls/dev/selfsigned.crt`); it is not committed. Rebuild when the certificate or the load balancer name changes. The per-host trust needs Android 7 or later.
- **DEV is reachable only from the allowed operator public IP**: the phone must use the same network as the laptop.
- **QA** uses the system trust store (Let's Encrypt) and answers only while its lab session is running.
- **PROD** uses the assumed name above; it does not resolve until the DNS record exists (the app then shows the connection error). If the real name differs: `SUMAK_PROD_API_URL=https://<domain> scripts/dev/build-apk.sh prod`.
- **DNS first, fallback second (SCRUM-271).** Each build holds an ordered list of addresses. Sign-in tries the DNS name first and may move to the optional fallback (`SUMAK_QA_FALLBACK_URL` / `SUMAK_PROD_FALLBACK_URL`) only when the server is unreachable. Credential, role-denial, 403, or other authorization responses never fail over. The address that served sign-in is used for the rest of the session, and the next sign-in starts with the DNS name again. A fallback must present a TLS certificate valid for its own hostname; without fallback, only the DNS name is used.
- Packages are signed with the public Android **debug keystore** of the Expo template: demonstration only, not for store distribution.

Install: copy the APK to the phone and open it (allow installation from that source), or `adb install -r apps/mobile/dist-apk/sumak-qa.apk`.

The build works on a copy under `build/mobile-apk/` (also the Gradle and npm caches), so `android/` and `package.json` are not touched here.

## Push notifications (FCM, SCRUM-265)

FCM permission, token retrieval and registration are attempted only after the citizen role gate succeeds. Logout revokes the device best-effort. Nothing about the token or the user is logged.

- **Firebase file:** `google-services.json` of project `sumak-platform` is never committed (`.gitignore`). `scripts/dev/build-apk.sh` reads it from `SUMAK_GOOGLE_SERVICES` (default `docs/google-services.json`) and enables Firebase only when the file lists that build's package. Only `ec.edu.uce.sumak.dev` is registered today; QA and PROD build without push until their packages are added in Firebase and the file is refreshed.
- **Needs a native build:** Expo Go and the browser have no Firebase module, so push is silently disabled there.
- **Server side:** the service-account key stays in notification-svc configuration (`FcmHttpV1Gateway`), not in the app.
- **Limits:** real-device delivery is `NOT_RUN`; unit tests cover pure logic only (see UI-GUIDE.md).

## Run in the browser (verified path)

From the repository root:

```bash
scripts/dev/demo-ui.sh mobile     # proxy on 5173, app on http://localhost:8081
```

Use the browser's device toolbar for a phone-sized view.

## Run on an Android phone with Expo Go (not verified)

```bash
scripts/dev/demo-ui.sh phone      # proxy on the local network, Expo Go QR code
```

- The store Expo Go supports only recent SDKs. Install the Expo Go build for SDK 51 from <https://expo.dev/go> (Android APK).
- Phone and laptop must share a network, and the laptop firewall must allow ports 8081 and 5173.
- The app uses the Metro host for the proxy address. To override it, copy `.env.example` to `.env.local` and set `EXPO_PUBLIC_API_BASE_URL=http://<laptop LAN address>:5173`.
- Traffic between phone and laptop is plain HTTP, including the password: trusted networks only.

A physical iPhone cannot run an SDK 51 project in the store Expo Go. iOS and EAS builds are out of scope.

## Checks

```bash
cd apps/mobile
npm ci
npm test
npm run typecheck
npm run bundle                    # Android and web bundles into dist/
```

For SCRUM-315, run `npm test` then `npm run typecheck`; APK build, AWS and environment promotions are out of scope. No result is claimed here.

## Citizen access decision (2026-12-13)

Missing or unknown roles are refused before session establishment or push registration with localized `error_citizen_only` (es/ki, Spanish fallback); authorization denial does not trigger network failover. This is a UI gate only, not device-side JWT verification or an authorization boundary. Server-side authorization remains required. `myAdminIdentity` is STAFF-only and is not used by this citizen slice. A `refresh_token` is attempted best-effort **only when refusing sign-in**, if Keycloak issued one; logout does not attempt refresh-token revocation. Gateway browser logout remains QA-only.

Local, DEV and QA imports assign `CITIZEN` only to `demo-ciudadano-1`. Use the target realm's `DEMO_USER_PASSWORD` (local `infra/local/.env` or the environment's `keycloak-secrets`). Mobile uses `${realm}-cli`, including `sumak-dev-cli` on local Keycloak. The synthetic password grant is a demo exception to PKCE. Keycloak generates the subject; no staff account or permission is seeded. PROD defines the role only.

### QA synthetic citizen (documented procedure; not run)

Keycloak skips imports for realms already in PostgreSQL. From the repository root with `kcadm.sh` authenticated to QA, inspect `kcadm.sh get roles/CITIZEN -r sumak-qa`. Only on a confirmed 404, run `kcadm.sh create roles -r sumak-qa -s name=CITIZEN`. Stop on errors or a composite role.

Run `kcadm.sh get users -r sumak-qa -q username=demo-ciudadano-1 -q exact=true --fields id,username,email,enabled,federationLink`. Only for an empty result, inject QA's `DEMO_USER_PASSWORD` into the environment with tracing disabled and create the user:

```sh
jq -e '.users[] | select(.username == "demo-ciudadano-1") | del(.realmRoles)
  | .credentials[0].value = (env.DEMO_USER_PASSWORD | select(length > 0))' \
  infra/k8s/qa/sumak-qa-realm.json | kcadm.sh create users -r sumak-qa -f -
```

Repeat the lookup. Require one confirmed synthetic, enabled, non-federated account matching the template. Inspect `kcadm.sh get users/<id>/role-mappings -r sumak-qa` and group membership; stop on collisions, unexpected grants or errors. Never reset existing credentials. If missing, assign `kcadm.sh add-roles -r sumak-qa --uid <id> --rolename CITIZEN`. Verify the mapping and mobile sign-in again after the next restart without printing tokens or passwords.

The decision is mirrored at [Confluence](https://sumak-project.atlassian.net/wiki/spaces/SUMAK/pages/10158109); the authoritative UX source `docs/01_Producto/03_Interfaces_pantallas_y_estados.md` is read-only.
