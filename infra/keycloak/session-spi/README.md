# Keycloak single admin session (SCRUM-261)

Decision (2026-12-08): admin-web is for administrators only, so each administrator may hold **one** simultaneous session in
the admin-web client. This module is the Keycloak 26.8.2 authenticator that enforces it.

## Behaviour

- Provider id `sumak-single-session` (`SingleSessionAuthenticatorFactory`), placed after the username/password form in the
  browser flow `sumak-admin-browser`. Config property `client_id`: the protected OAuth client; any other client passes through.
- No other session of the user for that client: nothing is shown.
- Another session exists: the SUMAK-themed page `sumak-session-confirm.ftl` (Spanish) asks "Ya tienes una sesion iniciada en otro
  navegador o dispositivo. Deseas continuar aqui? Si continuas, se cerrara la otra sesion." with **Continuar** / **Cancelar**.
  - Continuar: ends the other sessions of that client only (`backchannelLogoutUserSessionFromClient`) and finishes the login.
    Their refresh tokens stop working (`invalid_grant`), so the old admin-web tab returns to the Keycloak login on its next
    refresh (access tokens already issued live out their lifetime, 5 minutes in the local realm).
  - Cancelar: the login is cancelled (redirect with `error=access_denied`, admin-web shows "Ingreso cancelado...") and the other
    session stays.
- Each ended session records a Keycloak `LOGOUT` event with detail `reason=session_replaced` (event types cannot be extended).
  notification-svc polls it and sends the notice "Tu sesion se cerro porque iniciaste sesion en otro dispositivo"
  (`SESSION_REPLACED` template; the event never revokes the user's push devices).
- Idempotent: repeating the step with no other session succeeds at once. Logs use JBoss Logging (the Keycloak logger), no user
  name, id, address or token. This is an internal Keycloak SPI (it may change between Keycloak versions): rebuild and test on upgrade.

## Realm wiring

The flow is applied with kcadm by `scripts/apply-flow.sh`, not by the realm import: the import only runs for a realm that does not
exist yet, and importing custom flows drops the built-in ones. The script is idempotent, creates `sumak-admin-browser`
(username/password + this step; the SSO-cookie shortcut is disabled so a reload cannot bypass the check), stores the client id in the authenticator config and binds the flow to that one client
(`authenticationFlowBindingOverrides.browser`). It never touches users or sessions.

Variables: `KC_ADMIN_USER`, `KC_ADMIN_PASSWORD`, `SESSION_PROTECTED_CLIENT_ID` (required), `SESSION_REALM` (default `sumak-dev`),
`KEYCLOAK_URL` (default `http://keycloak:8080`).

- Local: the one-shot `keycloak-session-flow-init` (profile `apps`, `ADMIN_WEB_CLIENT_ID`, default `sumak-local-cli`) runs it on every
  `./stack.sh up`. For an existing local realm nothing else is needed (no reset). Local Keycloak is built by
  `infra/local/keycloak/Dockerfile` (official 26.8.2 image + the jar in `/opt/keycloak/providers`).
- Local check: `./stack.sh smoke` signs in twice as the demo administrator with PKCE (two cookie jars) and asserts the
  confirmation page, Cancelar (first session kept), Continuar (first refresh token dead, one session left).

## Rollout to QA and PROD (not done; needs the owner's approval, no Terraform or AWS call was made)

1. Bake the jar into the Keycloak image (`infra/images/keycloak/Dockerfile`): build it with `./gradlew :infra:keycloak-session-spi:jar`
   and `COPY` it to `/opt/keycloak/providers/`, then run `kc.sh build` (already in that Dockerfile). Also the theme (`infra/keycloak/themes/sumak`).
2. After the new image is running, run `apply-flow.sh` once against the realm with that environment's admin client id
   (`sumak-qa-cli`, ...) and admin credentials from its secret store. `infra/k8s/*/sumak-*-realm.json` are deliberately unchanged: a
   realm import without the jar would fail.
3. The admin-web client of QA/PROD must use `standardFlowEnabled=true` (the DEV/QA k8s realms currently only allow direct grant).

## QA (SCRUM-313)

`infra/images/keycloak/Dockerfile` ships the provider jar and the `sumak` theme (build context: repository root). After Keycloak
rolls out, `sumak deploy qa` runs the `keycloak-session-flow` Job: `scripts/apply-flow.sh` for client `sumak-qa-web`, then
`loginTheme=sumak` on the realm. PROD is not wired yet.
