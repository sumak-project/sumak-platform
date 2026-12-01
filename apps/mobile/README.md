# mobile: demo login (SCRUM-177)

Expo SDK 51 (React Native). One flow: login, signed-in identity, logout. The design comes from the earlier SUMAK mobile prototype. Synthetic data only.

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
| `sumak-prod.apk` | SUMAK | `ec.edu.uce.sumak` | `SUMAK_PROD_API_URL` | `sumak-prod` |

The three install side by side. Settings live in `environments.js`; `APP_ENV` selects one (`app.config.js`). Cleartext traffic is disabled in all three.

- **DEV** trusts a self-signed certificate for the load balancer name only. The build reads the public certificate from `SUMAK_DEV_CA` (default `~/.sumak/tls/dev/selfsigned.crt`); it is not committed. Rebuild when the certificate or the load balancer name changes. The per-host trust needs Android 7 or later.
- **DEV is reachable only from the allowed operator public IP**: the phone must use the same network as the laptop.
- **QA** uses the system trust store (Let's Encrypt) and answers only while its lab session is running.
- **PROD** has no domain yet: the app says the environment is not available and sends nothing. When the domain exists: `SUMAK_PROD_API_URL=https://<domain> scripts/dev/build-apk.sh prod`.
- Packages are signed with the public Android **debug keystore** of the Expo template: demonstration only, not for store distribution.

Install: copy the APK to the phone and open it (allow installation from that source), or `adb install -r apps/mobile/dist-apk/sumak-qa.apk`.

The build works on a copy under `build/mobile-apk/` (also the Gradle and npm caches), so `android/` and `package.json` are not touched here.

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

- The Expo Go from the store supports only recent SDKs. Install the Expo Go build for **SDK 51** from <https://expo.dev/go> (Android APK).
- Phone and laptop must share a network, and the laptop firewall must allow ports 8081 and 5173.
- The app uses the Metro host for the proxy address. To override it, copy `.env.example` to `.env.local` and set `EXPO_PUBLIC_API_BASE_URL=http://<laptop LAN address>:5173`.
- Traffic between phone and laptop is plain HTTP, including the password: trusted networks only.

A physical iPhone cannot run an SDK 51 project in the store Expo Go. iOS and EAS builds are out of scope.

## Checks

```bash
cd apps/mobile
npm ci
npm run typecheck
npm run bundle                    # Android and web bundles into dist/
```

There are no automated UI tests. Strings without a Kichwa source from the prototype are shown in Spanish. Moving off SDK 51 is pending; `npm audit` reports advisories in this toolchain.
