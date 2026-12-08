# Keycloak themes

`sumak/login` is the SUMAK login theme (Keycloak 26, parent `keycloak.v2`): light palette of
`apps/admin-web`, SUMAK logo, Spanish texts in `messages/messages_es.properties`.

- Logo master: `apps/admin-web/public/brand/logo_SUMAK.jpeg` (copied from the read-only `docs/logo_SUMAK.jpeg`).
  The theme keeps its own copy in `sumak/login/resources/img/`; update both together.
- Runtime path: `/opt/keycloak/themes/sumak` (so the login theme lives at `/opt/keycloak/themes/sumak/login`).
  - Local: `infra/local/compose.yaml` mounts `infra/keycloak/themes/sumak` there, read-only.
  - QA/PROD: bake it in the image (`COPY infra/keycloak/themes/sumak /opt/keycloak/themes/sumak`) or mount it at the same
    path; no change to the realm is needed beyond `loginTheme: sumak`.
- Realm: `loginTheme: sumak`, `internationalizationEnabled: true`, `defaultLocale: es` in
  `infra/local/keycloak/sumak-dev-realm.json`. The import only runs on the first start of an empty volume.
  For a running realm use kcadm (local example):

  ```bash
  docker compose -f infra/local/compose.yaml exec keycloak bash -c '
    /opt/keycloak/bin/kcadm.sh config credentials --server http://localhost:8080 --realm master \
      --user "$KC_BOOTSTRAP_ADMIN_USERNAME" --password "$KC_BOOTSTRAP_ADMIN_PASSWORD" &&
    /opt/keycloak/bin/kcadm.sh update realms/sumak-dev -s loginTheme=sumak \
      -s internationalizationEnabled=true -s defaultLocale=es -s "supportedLocales=[\"es\"]"'
  ```

- Check: `curl -s "http://localhost:18080/realms/sumak-dev/protocol/openid-connect/auth?client_id=...&response_type=code&redirect_uri=http://localhost:5173/&scope=openid"`
  must reference `/resources/<version>/login/sumak/css/sumak.css`.

## Session confirmation page (SCRUM-261)

`login/sumak-session-confirm.ftl` (messages `sessionConfirm*` in `messages_es.properties`) is rendered by the `sumak-single-session`
authenticator (`infra/keycloak/session-spi/`) when an administrator already has a session for admin-web: Continuar / Cancelar.
It needs the provider jar in the Keycloak image; without it the template is simply never used.
