# ADR-0018: admin-web as a token-driven, atomic, translatable design system

- **Record status:** `Accepted` (decision); implementation delivered in `apps/admin-web`, UI tests `NOT_RUN`
- **Decision approval:** project owner direction, 2026-12-08
- **Jira:** to be linked by the implementing PR
- **Runtime evidence:** manual screenshots with mocked data only (light, dark, Kichwa, 390 px); nothing deployed.

## Context

The web had two buttons in half a screen, colors and sizes hard-coded in one stylesheet, and only a few strings translated. The owner needs a professional layout (menu, logo watermark, tasteful motion), a light/dark theme, full Spanish/Kichwa support, and the ability to change colors, fonts, sizes or screens later without touching many files.

## Decision

1. **Design tokens in CSS variables** (primitives, semantic roles per theme, scales). Components use only variables. Themes are `data-theme` blocks on `<html>`; text size is `data-text-size` scaling every rem.
2. **Atomic design** (atoms, molecules, organisms, templates, features) with one-way imports; `ui/` is presentation only.
3. **CSS Modules** for component styles; no new runtime dependency (no UI kit, no CSS-in-JS, no icon or font package, no third-party requests).
4. **i18n as typed dictionaries** with Spanish as the source of the key type and Kichwa as a partial overlay that falls back to Spanish; server codes translated through a prefix convention with raw-code fallback.
5. **Preferences** (theme, language, text size) in a React context persisted in `localStorage`, applied before first render.
6. **Motion** is subtle and removed by `prefers-reduced-motion`.

## Alternatives

| Option | Why not |
|---|---|
| Tailwind or a component kit (MUI, Chakra) | Faster first screens, but adds a dependency and a second source of truth for tokens; the owner asked for simple future changes and a custom look, which tokens plus modules give with no lock-in. |
| i18n library (react-i18next, FormatJS) | Plurals and rich formatting are not needed yet; typed dictionaries give compile-time key checks at zero cost. Revisit when plurals or date/number formatting appear. |
| Inline styles / one global stylesheet (previous state) | Colors repeated, no theming, no encapsulation. |

## Consequences and trade-offs

- A new language, theme or font is a one-file change; a raw color or string in a component is a defect (rule in `apps/admin-web/UI-GUIDE.md`).
- The Kichwa dictionary is a **draft without native review** (`pendiente`); the Spanish fallback keeps the UI usable meanwhile.
- The JPEG logo has a white background, so dark mode blends it with CSS filters. A transparent SVG/PNG logo would be cleaner; recommended when the brand assets are available.
- Keycloak login pages keep their own theme (`infra/keycloak/themes`); aligning their colors with these tokens is a follow-up.
- No automated UI test or contrast audit yet (`NOT_RUN`); WCAG compliance is not claimed.
