# mobile UI guide (SCRUM-269)

The mobile app follows the same design decisions as the web ([ADR-0018](../../architecture/decisions/ADR-0018-web-ui-design-system.md), [admin-web UI guide](../admin-web/UI-GUIDE.md)): tokens, atomic layers, typed Spanish/Kichwa dictionaries and user preferences. The look comes from the SUMAK logo palette; the structure of the earlier mobile prototype (login, bottom navigation) is kept.

## Rules

1. **No raw values in components.** Colors, font sizes, radii and spacing come from `src/theme/tokens.ts` through `useTheme()` (`colors`, `fs('md')`) and the `space`/`radius` scales. A hex/rgb color or a numeric `fontSize` outside `src/theme/` fails `tokens.guard.test.ts`.
2. **No raw text in components.** Every visible string and accessibility label goes through `useI18n()`: `t(key, params)` and `code('role', value)` for server codes (falls back to the raw code).
3. **Layers, one direction:** `components/atoms` -> `molecules` -> `organisms` -> `templates` -> `features`/`screens`. `components/` and `templates/` know nothing about GraphQL or roles.
4. **Touch targets** are at least `controlHeight` (48 dp); icon buttons use `hitSlop`; interactive elements carry `accessibilityRole`/`accessibilityState`.

## Where things live

| Want to change | Edit |
|---|---|
| Brand palette, what a color means per theme, type/space/radius scales | `src/theme/tokens.ts` |
| Add a theme | New entry in `themes` + `THEMES` + `settings_theme_*` keys |
| A text | `src/i18n/es.ts` (source) and `src/i18n/ki.ts` (partial, falls back to Spanish) |
| Add a language | New dictionary, register in `i18n/translate.ts` and add `settings_language_xx` |
| A navigation entry | `src/sections/sections.ts` (+ its screen in `screens/MainScreen.tsx`) |
| Theme / language / text size behavior | `src/preferences/` (stored in AsyncStorage key `sumak.preferences`, no personal data) |

## Screens

Login (environment label, settings, logo, footer logos) -> `MainScreen`: top bar (settings, logout), bottom navigation filtered by role/action (same rules as the web), **Home** (identity summary, Telegram state and the connect sheet when `NOT_LINKED`), **Users** (status filter, needs `identity.users.read`), placeholders for sections not built yet. Push registration is automatic after sign-in (see README).

The logo files have a white background: dark themes show them on a light rounded tile.

## Checks

```bash
cd apps/mobile && npm ci && npm test && npm run typecheck
```

`npm test` (Vitest, pure logic): raw-values guard, i18n fallback/placeholders/key parity, preferences parsing, role-based sections, token claims and Telegram link allow-list. Verified also: Android bundle export and a headless-browser render of the login (light). Limits: no component/e2e tests, no real device run, no WCAG audit (`NOT_RUN`); the Kichwa file is an unreviewed draft (`pendiente`).
