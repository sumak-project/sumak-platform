# admin-web (SCRUM-177, SCRUM-247)

Vite + React + TypeScript. Sign-in, role-based shell, identity, users list, logout. Synthetic data only.

It calls the real DEV gateway (`guides/postman.md`): Authorization Code + PKCE (S256) with the public Keycloak client (`<realm>-cli`), then the GraphQL query `myAdminIdentity`. The browser is redirected to Keycloak (forced password change for pre-registered staff happens there); the token exchange goes through the same-origin proxy. Set `SUMAK_AUTH_URL` (or `authUrl` in the gateway's `/app-config.json`) to the browser-facing Keycloak URL, for example `http://localhost:18080` on the local stack.

## Interface

Sidebar, top bar, light/dark/system theme, Spanish/Kichwa, four text sizes, faint logo watermark and restrained animations. Built as a token-driven design system with atomic layers: see `UI-GUIDE.md` (where to change a color, font, size, text or screen) and ADR-0018. Source layout: `src/design` (tokens and themes), `src/ui` (atoms to templates), `src/features` (screens), `src/i18n`, `src/preferences`.

## Requirements

- Node 22 and npm.
- DEV running, and this machine's public address in the ALB operator list (guide section 2.1).
- The gateway certificate `~/.sumak/tls/dev/selfsigned.crt` (exists only on the machine that created it).

## Run

From the repository root:

```bash
scripts/dev/demo-ui.sh        # http://localhost:5173
```

Or by hand:

```bash
cd apps/admin-web
cp .env.example .env.local    # first time only
npm ci
npm run dev
```

There is no login window: with no session the app redirects straight to Keycloak (themed login `sumak`, see `infra/keycloak/themes/README.md`). After a logout the app goes straight to the Keycloak login page. A failed login, a redirect that returns nothing, or a redirect attempted in the last 15 seconds shows a short message with an "Ingresar" button instead of redirecting again (no redirect loop). Sign in with the cédula or demo user (for example `demo-superadmin`); the guide, section 3, says where to read the password. Five wrong passwords lock the user temporarily. Each successful DEV login sends the Telegram login notice.

## Proxy

The browser only talks to the Vite server, which forwards two exact paths to the gateway: `/realms/<realm>/protocol/openid-connect/token` and `/graphql`. No CORS change or hosts entry is needed. TLS verification stays on: the CA comes from `SUMAK_GATEWAY_CA`, and `SUMAK_GATEWAY_HOST` is sent as Host and SNI. All settings are in `.env.local` (ignored by Git); `.env.example` documents them, including the SSM port-forward alternative. Update `SUMAK_GATEWAY_TARGET` if the load balancer or account is recreated.

`SUMAK_PROXY_LAN=true` also serves the app and proxy on the local network over **plain HTTP**, for a phone. Use it only on a trusted network.

The access token is kept in memory only and renewed shortly before it expires. The refresh and ID tokens are kept in `sessionStorage` so a reload keeps the session; they are removed on logout (which also ends the Keycloak session) and vanish when the tab closes. Trade-off: sessionStorage is readable by script in the page, so the app serves no third-party scripts. Nothing is logged.

## Telegram window

After sign-in the app queries `myTelegramLink { state }`. While the state is `NOT_LINKED` a modal "Conecta Telegram" opens; "Conectar con Telegram" calls `createTelegramLink(commandId)` (fresh UUID per press) and opens the deep link in a new tab, and the state becomes `PENDING` (15 minutes) so the window does not return. "Ahora no" or Esc closes it and it appears again at the next login. `LINKED` and `PENDING` show only a status chip. If the query fails (no notification backend) nothing is shown. The greeting name is decoded from the token's `given_name`/`name` claim for display only.

## Browser push (FCM, SCRUM-258)

Opt-in button on the signed-in screen ("Activar avisos en este navegador"): it requests the notification permission (only on click), obtains the FCM token with the Firebase JS SDK (modular, messaging only) and registers it through `registerMyDevice` with a stable `device_key` kept in `localStorage` (`sumak.push.device-key`). Logout calls `revokeMyDevice` first (best effort, 3 s cap). `public/firebase-messaging-sw.js` is a plain Web Push service worker with no configuration: it shows background notifications and forwards foreground ones to the page, which shows a toast. The token is never logged or stored.

Configuration (public identifiers, no secrets; push is disabled while any is empty): `SUMAK_FIREBASE_API_KEY`, `_AUTH_DOMAIN`, `_PROJECT_ID`, `_MESSAGING_SENDER_ID`, `_APP_ID`, `_VAPID_KEY` in `.env.local`, or a `firebase` object with `apiKey, authDomain, projectId, messagingSenderId, appId, vapidKey` in the gateway's `/app-config.json`. Limit: the api-gateway serves only `index.html`, `/assets/*` and `/app-config.json`; to use push from the gateway-served bundle it must also serve `/firebase-messaging-sw.js` at the root and emit the `firebase` object (follow-up, not part of this ticket).

## One session per administrator (SCRUM-261)

Keycloak allows one session per administrator for this client. A second sign-in shows the Keycloak confirmation page; Continuar ends
the other session, Cancelar returns here with `error=access_denied`, shown as "Ingreso cancelado..." with the retry link (no automatic
redirect, so no loop). The replaced tab notices on its next token refresh (`invalid_grant`): `refreshTokens` clears the stored session
and the app redirects to Keycloak once (guarded by the redirect-attempt marker). See `infra/keycloak/session-spi/README.md`.

## Run against the local stack

Sign in with cédula and password. In `.env.local` (values also in `.env.example`):

```bash
SUMAK_REALM=sumak-local
SUMAK_CLIENT_ID=sumak-local-cli
SUMAK_KEYCLOAK_TARGET=http://127.0.0.1:18080   # setting this enables local mode
SUMAK_GATEWAY_TARGET=http://127.0.0.1:18106
npm run dev
```

Local mode proxies the token path to Keycloak and `/graphql` to the gateway over plain HTTP (no CA, no Host header). Without `SUMAK_KEYCLOAK_TARGET` the AWS gateway mode above applies unchanged. `SUMAK_CLIENT_ID` defaults to `<realm>-cli`.

## Screenshots

Taken on 2026-11-30 against the real DEV gateway with the synthetic user `demo-superadmin`: [login](screenshots/web-login.png), [signed in](screenshots/web-session.png), [phone width, login](screenshots/web-phone-login.png), [phone width, signed in](screenshots/web-phone-session.png).

## Checks and limits

```bash
npm run build                 # type check and production bundle
```

The proxy exists only in the development server. In the environments the api-gateway image builds and serves `dist/` on the environment domain, and the page reads its realm from `/app-config.json`. There are no automated UI tests.

| Message after pressing the button | Meaning |
|---|---|
| Wrong user or password | Keycloak answered 400 or 401 |
| Access rejected | 403 (for example the WAF) or the account may not read its identity |
| Cannot connect | Proxy timeout or 5xx: DEV stopped, address not allowed, or wrong settings; see the terminal |


## Shell

After sign-in a navigation bar shows only the sections the roles allow: Home (identity, Telegram), Users (needs `identity.users.read`; status filter over `institutionalUsers`) and, per role, Works and finance, Incidents and complaints, Communication: the last three are "under construction" pages. SUPER_ADMINISTRATOR sees all. Mobile and citizen screens are out of scope.

## Form kit and Nielsen conventions

Reusable controls for the content-entry screens (everything the mobile app shows is entered here). Atoms and tokens are unchanged; the kit lives in `src/ui/molecules` and `src/ui/organisms` and reads only tokens from `src/design` (the raw-value guard test enforces it). Colors follow the mobile theme tokens.

| Component | Purpose |
|---|---|
| `TextField`, `TextArea` (counter), `NumberField` (`number or null`), `DateField` (ISO), `SelectField` | Controlled fields: `label`, `help`, `error`, `required`, `optionalLabel`, `onChange(value)` |
| `BilingualField` | Spanish required plus Kichwa optional pair (`{ es, ki }`, `errors`, `multiline`) |
| `Repeater` | Add, remove and keyboard reorder rows (`rows`, `newRow`, `renderRow`, `maxRows`) |
| `ConfirmDialog` | Second step before destructive or public actions; focus starts on the safe choice |
| `FormErrorSummary` | Alert with links that focus each invalid field |
| `SaveBar` | `status` (`idle`, `saving`, `saved`, `error`), `dirty` indicator, save draft, publish and discard behind confirmation |

Heuristics applied: visible system status (SaveBar), inline plain-language errors (`role="alert"`, `aria-describedby`), error prevention (confirmations, required markers), recognition over recall (labels, help, example placeholders), consistency (one field shell), draft before publish, full keyboard and aria support. Button texts have English defaults and can be overridden through `labels` props for localisation.

## Works management (SCRUM-441)

`Obras y finanzas` lists the works and manages them end to end: **Nueva obra** (create a draft, then publish after a confirmation), **Editar** (updates the content with the loaded optimistic version) and **Avance** (physical %, financial %, phase). Every field of the mobile "Seguimiento de proyectos" screens is an input (Spanish required, Kichwa optional; amounts are decimal strings). A stale version answers `CONFLICT` and the screen asks the user to reopen the work. Limits: drafts are not listed (the BFF `works` query returns published works), so a draft is edited only in the session that created it; the sector reference is not returned by the BFF and must be pasted again when editing; catalog pickers for parish, program and budget line are pending (identifiers are pasted).
