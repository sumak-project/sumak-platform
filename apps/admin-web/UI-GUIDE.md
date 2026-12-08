# admin-web UI guide

How the interface is built so that changing a color, a font, a size, a language or a screen stays a one-place edit. Decision: `architecture/decisions/ADR-0018-web-ui-design-system.md`.

## Rules (apply to every new screen)

1. **No raw values in components.** Colors, fonts, sizes, spacing, radii, shadows and durations come from CSS variables (`var(--color-surface)`, `var(--text-md)`, `var(--space-4)`, `var(--motion-base)`). A hex code, a `px` font size or a font name outside `src/design/` is a defect.
2. **No raw text in components.** Every visible string, `aria-label` and `title` goes through `useT()` / `useI18n()`. Server codes (role, status, scope, action) go through `code('role', value)`, which falls back to the raw code.
3. **Atomic layers, one direction of dependency:** `ui/atoms` -> `ui/molecules` -> `ui/organisms` -> `ui/templates` -> `features/*` (screens). A lower layer never imports a higher one. `ui/` knows nothing about GraphQL, tokens or business rules; `features/` holds the logic and composes `ui/`.
4. **Styles are CSS Modules** next to the component (`Button.tsx` + `Button.module.css`): no global class names, no cascade surprises.
5. **Motion is optional.** Animations use `--motion-*` and `--ease-out`; `prefers-reduced-motion` switches them all off in `design/base.css`.
6. **Accessible by default:** semantic elements, visible focus ring (`--color-focus`), `aria-*` on dialogs/menus, targets at least `--control-height`.

## Where things live

| Want to change | Edit |
|---|---|
| Brand palette (the logo colors) | `src/design/tokens.css`, primitives `--p-*` |
| What a color means, per theme | `src/design/themes.css`, `--color-*` |
| Add a theme (e.g. high contrast) | New `:root[data-theme='...']` block with the same `--color-*` names + add it to `THEMES` and the label keys (`settings_theme_*`) |
| Font of the whole app, of titles, of the menu, of tables or code | `--font-sans`, or one of `--font-heading`, `--font-nav`, `--font-data`, `--font-code` in `tokens.css`. A section may set them on its wrapper to differ |
| Load a web font | `@font-face` in `design/base.css` and put its name first in `--font-sans` (none is loaded today: no third-party requests) |
| Text size scale | `--text-*` (rem). The user preference multiplies all of them (`--text-scale`, `themes.css`) |
| Spacing, radii, shadows, sidebar width, content width, durations | `tokens.css` |
| Logo file or its dark-theme treatment | `ui/atoms/Logo.tsx` (`LOGO_SRC`) and `--logo-*` / `--watermark-opacity` in `themes.css` |
| A navigation entry | `features/sections/sections.ts` (+ its page in `Shell.tsx`, + a `nav_*` key) |
| A text | `src/i18n/es.ts` (source) and `src/i18n/ki.ts` |
| Add a language | New `xx.ts` dictionary, register it in `i18n/index.ts` (`LANGUAGES`, `dictionaries`) and add `settings_language_xx` |
| A new reusable piece | The lowest layer that fits: a single element is an atom, a few atoms are a molecule |

## Layers

- **design/**: `tokens.css` (raw values and scales), `themes.css` (light, dark, text sizes), `base.css` (reset, focus, motion).
- **ui/atoms**: `Icon`, `Button`/`IconButton`, `Chip`, `Spinner`, `Logo`/`Watermark`.
- **ui/molecules**: `Card`, `DescriptionList`, `Dialog`, `Toast`, `Notice`, `SegmentedControl`, `SelectField`.
- **ui/organisms**: `Sidebar`, `Topbar`, `SettingsMenu`, `DataTable`.
- **ui/templates**: `AppLayout` (signed in: sidebar, topbar, watermark, animated content), `CenteredLayout` (before sign-in).
- **features/**: `home`, `users`, `push`, `telegram`, `sections`. Each screen gets data and composes `ui/`.
- **preferences/** and **i18n/**: React contexts for theme, language and text size (stored in `localStorage` key `sumak.preferences`, no personal data) and for translation. `applyPreferences()` runs before the first render, so there is no flash of the wrong theme.

The authentication code (`auth.ts`, `session.ts`, `push.ts`, `runtimeConfig.ts`) is not part of the UI layers and was not changed by the redesign.

## Translations (Spanish and Kichwa)

- `es.ts` is the source: every key lives there and the `TranslationKey` type comes from it, so a missing key is a compile error.
- `ki.ts` is `Partial`: a key without Kichwa falls back to Spanish, so the screen never shows a hole. Parameters use `{name}`.
- **Status: the Kichwa file is a draft written without a native-speaker review (`pendiente`).** The reviewer should validate every entry before production; keys absent from `ki.ts` are the remaining queue (for example `error_*`, `push_*`, `telegram_body`, `telegram_opened`, `home_*` details).
- Technical identifiers stay untranslated and use the code font (`identity.users.read`, account id); their human label is translated.
- Not translated by this UI because they are not UI strings: the Keycloak login pages (`infra/keycloak/themes`) and server-provided error messages.

## Preferences available to the user

Theme (system, light, dark), language (Spanish, Kichwa) and text size (4 steps) from the gear in the top bar, also before sign-in. "System" follows the operating system live.

## Checks

```bash
cd apps/admin-web && npm ci && npm test && npm run build   # vitest (jsdom) + tsc --noEmit + vite build
```

`npm test` runs 54 tests (SCRUM-264): i18n (fallback, placeholders, every `ki` key exists in `es`), the **raw-values guard** (`src/design/tokens.guard.test.ts` fails on hex/rgb colors, px font sizes or font names outside `src/design/`), preferences and theme, settings menu, role-based navigation, drawer, dialogs and the users page, all with mocked `fetch`. Limits: no end-to-end test against Keycloak, no visual regression, no WCAG audit (`NOT_RUN`). The fallback test uses a real key missing from `ki.ts`; adapt it when the Kichwa dictionary is complete.
