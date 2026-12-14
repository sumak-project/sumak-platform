# mobile UI guide (SCRUM-269, SCRUM-315)

The app follows the web design decisions ([ADR-0018](../../architecture/decisions/ADR-0018-web-ui-design-system.md), [admin-web UI guide](../admin-web/UI-GUIDE.md)): tokens, atomic layers, typed Spanish/Kichwa dictionaries and user preferences. The first client slice is citizen-only and intentionally has no admin identity query, Users screen, section navigation, or placeholder sections. Home provides the citizen greeting and Telegram entry point; Settings provide preferences, with logout in the top bar. The UX follows `docs/01_Producto/03_Interfaces_pantallas_y_estados.md` and RF-AUTH-13 (authoritative sources; do not edit `docs/`).

## Citizen access and refusal

- The demonstration Keycloak password flow accepts an access token only when `realm_access.roles` explicitly includes `CITIZEN`; extra roles do not change the citizen-only UI. Missing or unknown roles are refused before session creation or push registration.
- Refusal uses localized `error_citizen_only` in Spanish and Kichwa, with Spanish fallback. Authorization denial does not trigger network failover.
- Credentials are never stored; access tokens remain in memory only. On refused sign-in only, attempt best-effort refresh-token revocation if Keycloak issued a `refresh_token`. Logout does not attempt this. Gateway browser logout is QA-only.
- This is a UI gate only. The app does not verify JWT signatures on device; servers must enforce authorization. See [synthetic citizen setup](README.md#citizen-access-decision-2026-12-13). `myAdminIdentity` remains STAFF-only and is not part of this slice.
- Do not log credentials, tokens, claims, or other sensitive identity data.

## Rules and file locations

1. **No raw values in components.** Colors, font sizes, radii and spacing come from `src/theme/tokens.ts` through `useTheme()` (`colors`, `fs('md')`) and the `space`/`radius` scales. A hex/rgb color or numeric `fontSize` outside `src/theme/` fails `tokens.guard.test.ts`.
2. **No raw text in components.** Visible strings and accessibility labels go through `useI18n()` and `t(key, params)`; server-code translation helper `translateCode` is not used for citizen refusal messaging.
3. **Layers, one direction:** `components/atoms` -> `molecules` -> `organisms` -> `templates` -> `features`/`screens`. Generic components do not know GraphQL or roles.
4. **Touch targets** are at least `controlHeight` (48 dp); icon buttons use `hitSlop`; interactive elements carry accessibility roles/states.
5. **Where things live:** theme tokens in `src/theme/tokens.ts`; add themes through `themes`, `THEMES`, and `settings_theme_*`; Spanish source and partial Kichwa dictionary (Spanish fallback) in `src/i18n/es.ts` and `src/i18n/ki.ts`; register languages in `src/i18n/translate.ts` and add `settings_language_xx`; preferences in `src/preferences/` (AsyncStorage key `sumak.preferences`, no personal data).

## Screens

Login -> citizen Home (greeting and Telegram entry point). Top bar contains Settings and logout. No admin identity, Users, section navigation, or placeholder screens are part of this slice. Push registration is gated on accepted citizen sign-in (see README).

The logo assets have white backgrounds; dark themes show them on a light rounded tile.

## Checks

```bash
cd apps/mobile
npm test
npm run typecheck
```

`npm test` (Vitest, pure logic) covers raw-values guard, i18n fallback/placeholders/key parity, preferences parsing, citizen authorization and Telegram link allow-list. Prior recorded validation includes Android bundle export and a headless-browser render of login (light); this does not validate the current citizen flow. Limits: no component/e2e tests, no real-device run, no WCAG audit (`NOT_RUN`); the Kichwa file remains an unreviewed draft (`pendiente`). For SCRUM-315, run tests before type-checking; no APK build, AWS operation, or promotion is in scope.
