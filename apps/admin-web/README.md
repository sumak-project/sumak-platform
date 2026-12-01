# admin-web: demo login (SCRUM-177)

Vite + React + TypeScript. One flow: login, signed-in identity, logout. Synthetic data only.

It calls the real DEV gateway (`guides/postman.md`): Keycloak password grant with the `sumak-dev-cli` client, then the GraphQL query `myAdminIdentity`. The password grant is a demonstration flow, not the production sign-in.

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

Sign in with `demo-superadmin` or `demo-works-admin`; the guide, section 3, says where to read the password. Five wrong passwords lock the user temporarily. Each successful DEV login sends the Telegram login notice.

## Proxy

The browser only talks to the Vite server, which forwards two exact paths to the gateway: `/realms/<realm>/protocol/openid-connect/token` and `/graphql`. No CORS change or hosts entry is needed. TLS verification stays on: the CA comes from `SUMAK_GATEWAY_CA`, and `SUMAK_GATEWAY_HOST` is sent as Host and SNI. All settings are in `.env.local` (ignored by Git); `.env.example` documents them, including the SSM port-forward alternative. Update `SUMAK_GATEWAY_TARGET` if the load balancer or account is recreated.

`SUMAK_PROXY_LAN=true` also serves the app and proxy on the local network over **plain HTTP**, for a phone. Use it only on a trusted network.

The access token is used for the identity query and is never stored. Reloading the page returns to the login.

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
