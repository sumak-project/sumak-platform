# mobile: SUMAK app (SCRUM-177, SCRUM-269, SCRUM-315, SCRUM-318, SCRUM-340)

Expo SDK 51 (React Native). This citizen client accepts sign-in only when the access token's `realm_access.roles` explicitly contains `CITIZEN`. Mixed-role accounts see only the citizen UI. Credentials are never stored; access tokens remain in memory only. Home provides a greeting and Telegram entry point; Settings provide theme/language preferences. Logout is in the top bar. Design rules and layout: [UI-GUIDE.md](UI-GUIDE.md). Login and Home follow the reference design (SCRUM-423); es/ki key parity is enforced by `src/i18n/i18n.parity.test.ts`. Use synthetic data only.

Android packages call their configured gateway over HTTPS. Local browser and Expo Go development use the proxy in `apps/admin-web`; set that up first ([admin web README](../admin-web/README.md)).

## Citizen incidents (SCRUM-340)

Home opens **Reportar incidencia** and **Mis incidencias**; each incident has a detail with its status and parish name. The app calls `POST <base URL>/graphql` (`reportIncident`, `myIncidents`, `incident`, `parishes`) with the citizen access token; the base URL is the same configured address used for sign-in.

- The form reads the device location once, in the foreground (`expo-location`). The point, the text and the token are never logged.
- A retry of an unchanged report sends the same `commandId` and `clientOperationId`. Leaving the screen discards them.
- The categories are the seven of RF-INC-02, sent as `ROADS`, `WATER`, `DRAINS`, `STREET_LIGHTING`, `COMMUNITY_SPACES`, `SEWERAGE`, `WORK_COMPLAINT`. Photos and linking a work are not implemented.
- Backend needed: `bff-admin` with `BFF_ADMIN_INCIDENT_GRPC_*` and `BFF_ADMIN_GEO_GRPC_*`, plus `incident-svc`, `geo-svc` and Kafka. The local Compose stack runs them ([infra/local](../../infra/local/README.md), "Citizen incident flow"); the AWS deploy scripts do not yet, so there the screens show "El servicio no está disponible". End-to-end run: `NOT_RUN`.

### Incident photos (SCRUM-377)

The report screen can attach up to 5 photos (JPEG, PNG or WebP, 5 MiB each), picked from the photo library only (`expo-image-picker`; no camera, microphone or location extras, EXIF not requested). Each photo runs `createUploadIntent` -> HTTP PUT with the exact returned headers -> `confirmMediaUpload`, with one `refreshUploadIntent` when the target expired; only photos in `ready` state send their `mediaIds` in `reportIncident`. A text-only report still works when photos are absent or failed; sending is blocked only while an upload is in flight. Upload targets, headers and hashes are never logged or shown. Logic: `src/features/incidents/photos.ts`, `src/api/media.ts`. Dependency `expo-image-picker@~15.1.0` was added; the lockfile was regenerated with `npm install`. On-device picking and real uploads against the backend are `NOT_RUN`.

## Android packages

From the repository root (the first build downloads the image and dependencies):

```bash
scripts/dev/build-apk.sh all      # or dev | qa | prod; output in apps/mobile/dist-apk/
```

| APK | App name | Package | Gateway | Realm |
| --- | --- | --- | --- | --- |
| `sumak-dev.apk` | SUMAK DEV | `ec.edu.uce.sumak.dev` | `sumak-dev-1117037935.us-east-1.elb.amazonaws.com` | `sumak-dev` |
| `sumak-qa.apk` | SUMAK QA | `ec.edu.uce.sumak.qa` | `qa.100-29-99-200.sslip.io` | `sumak-qa` |
| `sumak-prod.apk` | SUMAK | `ec.edu.uce.sumak` | Configured production gateway | `sumak-prod` |

The three packages install side by side. Settings live in `environments.js`; `APP_ENV` selects one in `app.config.js`. Cleartext traffic is disabled.

- **DEV** trusts a self-signed certificate for the load balancer name only. The build reads the public certificate from `SUMAK_DEV_CA` (default `~/.sumak/tls/dev/selfsigned.crt`); it is not committed. The per-host trust needs Android 7 or later. DEV is reachable only from the allowed operator public IP.
- QA synthetic registration uses `https://qa.100-29-99-200.sslip.io` by default. Build QA with `scripts/dev/build-apk.sh qa`; `SUMAK_QA_API_URL` overrides its API URL through that build script.
- **PROD** uses the configured production gateway; synthetic registration is not available on PROD.
- **DNS first, fallback second (SCRUM-271).** Sign-in tries the configured primary address first. A fallback is used only when the server is unreachable, never for credential or authorization responses. The successful address is retained for that session.
- Packages use the Expo template's public Android debug keystore for demonstration only, not store distribution.

The build works on a copy under `build/mobile-apk/`, including Gradle and npm caches, so it does not modify `android/` or `package.json`.
Install a built package by copying it to the phone or using `adb install -r apps/mobile/dist-apk/sumak-qa.apk`.

## Push notifications (FCM, SCRUM-265)

FCM permission, token retrieval and registration are attempted only after the citizen role gate succeeds. Logout revokes the device best-effort. Nothing about the token or user is logged.

- `google-services.json` is never committed. The build script reads it from `SUMAK_GOOGLE_SERVICES` (default `docs/google-services.json`) and enables Firebase only when that file lists the build package.
- Expo Go and the browser do not include the Firebase native module, so push is unavailable there.
- The server-side service-account key stays in notification-svc configuration, not in the app.
- Real-device delivery remains `NOT_RUN`; unit tests cover pure logic only.

## Run in the browser

From the repository root:

```bash
scripts/dev/demo-ui.sh mobile     # proxy on 5173, app on http://localhost:8081
```

Use the browser device toolbar for a phone-sized view. For local synthetic registration, use the local development proxy; do not use DEV or production registration endpoints.

## Run on Android with Expo Go

```bash
scripts/dev/demo-ui.sh phone
```

Use the Expo Go build compatible with SDK 51. Phone and laptop must share a network, and the firewall must allow ports 8081 and 5173. The app uses Metro's host for the proxy address; set `EXPO_PUBLIC_API_BASE_URL` in `.env.local` to override it. Traffic to the local proxy is plain HTTP; use trusted networks only. A physical iPhone cannot run this SDK version in the store Expo Go; iOS and EAS builds are out of scope.

## Checks

```bash
cd apps/mobile
npm ci
npm test
npm run typecheck
npm run bundle
```

Validate the build script with `bash -n scripts/dev/build-apk.sh`. No QA APK build or distribution is claimed here.

## Citizen access and synthetic registration

Missing or unknown roles are refused before session establishment or push registration. This is a UI gate, not device-side JWT verification or an authorization boundary; servers must enforce authorization. Credentials are never stored and sensitive identity data must not be logged.

Synthetic registration is QA/local-proxy only. Use the approved GraphQL operation and variables. Cedula is exactly 10 numeric digits with no check-digit validation or lookup. Birth date is `YYYY-MM-DD` and cannot be in the future. Phone is required, 7–15 digits, with optional leading `+`. Birth date, phone confirmation, and password confirmation are client-only and must not be sent to Identity or persisted. Password must be 12–128 characters and include lowercase, uppercase, digit, and special character. Registration errors are uniform; do not automatically replay a registration after an ambiguous network failure. Success honors the `CITIZEN` gate and returns to sign-in with cedula prefilled.

Registration form UX (SCRUM-421): first and optional second name and surname are separate fields, composed into the unchanged `firstNames`/`lastNames` (single space, trimmed, 100 characters max); the birth date is picked from day, month (Spanish names) and year lists (current year down to 120 years ago; impossible dates such as 30 February cannot be chosen) and sent as `YYYY-MM-DD`; every field has a visible label, helper text and its own inline error after the first submit; the password rules show a live checklist; entered data is kept after a server rejection. Logic: `src/api/registration.ts` (`draftErrors`, `buildBirthDate`, `composeName`); picker: `src/components/molecules/BirthDateField.tsx`. Kichwa strings for the new keys fall back to Spanish.

The synthetic QA demo sign-in was verified against the public QA service. This does not claim an APK build, device test, or real-person readiness.

Authoritative references: [RF-AUTH](../../docs/01_Producto/Requisitos_Trazados/RF_AUTH.md) and [mobile UI decisions](https://sumak-project.atlassian.net/wiki/spaces/SUMAK/pages/10158109).
