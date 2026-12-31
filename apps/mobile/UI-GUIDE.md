# mobile UI guide (SCRUM-269, SCRUM-315, SCRUM-318)

The app follows the web design decisions ([ADR-0018](../../architecture/decisions/ADR-0018-web-ui-design-system.md), [admin-web UI guide](../admin-web/UI-GUIDE.md)): tokens, atomic layers, typed Spanish/Kichwa dictionaries and user preferences. The client is citizen-only, with no admin identity query, Users screen, or placeholder sections. Home provides a citizen greeting, the Telegram entry point and the incident actions; inner screens have a back button in the top bar (and the Android back key); Settings provide preferences, with logout in the top bar. Authoritative product UX: [RF-AUTH](../../docs/01_Producto/Requisitos_Trazados/RF_AUTH.md) and the [mobile UI decisions](https://sumak-project.atlassian.net/wiki/spaces/SUMAK/pages/10158109). Do not edit `docs/`.

## Citizen access and refusal

- Sign-in accepts an access token only when `realm_access.roles` explicitly includes `CITIZEN`; extra roles do not change the citizen-only UI. Missing or unknown roles are refused before session creation or push registration.
- Refusal uses localized messaging in Spanish and Kichwa, with Spanish fallback. Authorization denial does not trigger network failover.
- Credentials are never stored; access tokens remain in memory only. Do not log credentials, tokens, claims, or other sensitive identity data.
- This is a UI gate only. The app does not verify JWT signatures on device; servers must enforce authorization.
- Push registration is gated on accepted citizen sign-in. Logout revokes the device best-effort.

## Synthetic registration

- Synthetic QA/local-proxy use only. Do not use DEV or production endpoints or real personal data.
- Use atomic fields (cedula, first/second name and surname, birth date as day/month/year pick lists, email, phone, password with checklist), localized es/ki UI, and the approved `graphql/citizen-registration-v1.graphqls` operation and variables.
- Cedula must be exactly 10 numeric digits. Do not validate a check digit or perform lookups.
- Birth date format is `YYYY-MM-DD` and future dates are invalid.
- Phone is required and must contain 7–15 digits; an optional leading `+` is allowed.
- Password confirmation, birth date, and phone are client-only; do not send them to Identity or persist them.
- Password length is 12–128 characters and must contain lowercase, uppercase, digit, and special character.
- Registration errors are uniform. Never log cedula, password, email, phone, birth date, tokens, or other PII.
- Never automatically replay a registration after an ambiguous network failure; require an explicit user retry.
- On success, honor the `CITIZEN` role gate and return to sign-in with cedula prefilled.
- QA API defaults to `https://qa.100-29-99-200.sslip.io`; `SUMAK_QA_API_URL` overrides it through `scripts/dev/build-apk.sh qa`. Local registration uses the local development proxy.

## Rules and file locations

1. **No raw values in components.** Colors, font sizes, radii and spacing come from `src/theme/tokens.ts` through `useTheme()` (`colors`, `fs('md')`) and the `space`/`radius` scales. A hex/rgb color or numeric `fontSize` outside `src/theme/` fails `tokens.guard.test.ts`.
2. **No raw text in components.** Visible strings and accessibility labels go through `useI18n()` and `t(key, params)`; server-code translation helper `translateCode` is not used for citizen refusal messaging.
3. **Layers, one direction:** `components/atoms` -> `molecules` -> `organisms` -> `templates` -> `features`/`screens`. Generic components do not know GraphQL or roles.
4. **Touch targets** are at least `controlHeight` (48 dp); icon buttons use `hitSlop`; interactive elements carry accessibility roles/states.
5. **Where things live:** theme tokens in `src/theme/tokens.ts`; add themes through `themes`, `THEMES`, and `settings_theme_*`; Spanish source and Kichwa dictionary in `src/i18n/es.ts` and `src/i18n/ki.ts`; register languages in `src/i18n/translate.ts`; preferences in `src/preferences/`.

## Reference design (SCRUM-423)

Login and Home follow the instructor-team reference app (`ldalomoto/SUMAK`, branch `feature/mobile_version`): centred logo, title and subtitle, bordered card, icon-led inputs, underlined link action for the secondary path (`Button variant="link"`), and menu rows (`ActionCard`: round icon, title, description, chevron). Only the look is taken; colors, spacing and sizes come from tokens and every string from es/ki. Not adopted: bilingual button subtitles (the language is a preference, not shown twice), the header language pill (the settings sheet is the single place for theme and language), and hardcoded colors.

**Kichwa keys:** every new key goes in both `es.ts` and `ki.ts`. `i18n.parity.test.ts` fails on a Spanish key without Kichwa unless it is in its `KI_PENDING` ratchet list (known debt: incidents, photos, Telegram text); remove keys from that list as they are translated, never add new ones.

## Bottom navigation and Home (SCRUM-429)

`BottomNav` (organism) shows three tabs left to right: Noticias, Inicio, Perfil; the active tab is a raised brand circle with a bold label. It appears only on main routes (`isMainRoute` in `src/screens/routes.ts`: home, news, profile); inner screens keep the back button. News and Profile are placeholders with mock content (profile shows the name, the cedula masked as `17******78`, preferences and logout). Home shows the active-vote card first, then "Menu Principal"; rows without a backend show a "Proximamente" notice. When the session token is `preview` (`PREVIEW_TOKEN`) Home makes no network call and uses the synthetic identity in `features/profile/identity.ts`. New brand colors (brand, brandStrong, positive, alert, tints, nav circles) live in `tokens.ts` with dark variants.

## Vote flow, real content (SCRUM-430, SCRUM-439)

Home "Votar Ahora" opens the vote screen; the Menu Principal "Votacion" row opens Votaciones Ciudadanas (active vote plus history). Every text (title, description, programs with icon, tint, description and audio seconds, projects with name, duration and cost) is typed by administrators in admin-web (Votaciones) and read through `votingProcesses` of `contracts/graphql/voting-v1.graphqls` by the GraphQL adapter in `features/voting/votingRepository.ts` behind the `VotingRepository` port (`useVoting` loads it once per session; loading, error with retry and "no active vote" states are in `VoteUnavailable`). Kichwa text is shown when provided, otherwise Spanish (`localize`). Pick up to three programs in order (green border, check, `p1`..`p3`, counter `n / 3`), "Ver detalles" opens the program detail, sticky "Enviar votacion" -> "Confirma tu Votacion" -> "En construccion" (`screens/UnderConstructionScreen.tsx`, reusable): casting a ballot is not built, so nothing is recorded and no success is faked. The offline preview session (`preview` token) makes no call and shows "no active vote". Pure logic is in `features/voting/votingLogic.ts`. Not built: ballot casting, audio playback, hero image, results pages.

## Perfil and Noticias, mock data (SCRUM-431)

Perfil shows the identity card (initials avatar, name, user id), Datos Personales, Mi Actividad tiles (votes, reports, surveys), Preferencias (a language switch es/ki and a notifications switch that only lives on the screen) and Cerrar Sesion; the Settings button (theme, language, text size) stays reachable. Data comes from the `ProfileRepository` port (`features/profile/profileRepository.ts`): the preview session returns synthetic contact data and counts, a real session returns only name and masked cedula, never invented data. Noticias lists the PUBLISHED articles that administrators write in admin-web (Noticias), read through `news` of `contracts/graphql/engagement-v1.graphqls` by the GraphQL adapter in `features/news/newsRepository.ts` behind the `NewsRepository` port (`useNews` loads it once per session; loading, error with retry and empty states are in `NewsScreen`; Kichwa falls back to Spanish through `localize`); a card opens the detail (lead, paragraphs, pull quote, headings, bullets, author, "Compartir Noticia" opens the system share sheet with the title). No news photos exist: pictures are tinted placeholders with the tag chip. The Perfil adapter is in-memory, no network call. New tokens: `plum`, `avatarSize`, `heroHeight`; new atoms/molecules: `Avatar`, `FieldCard`, `StatTile`, `ToggleRow`, `NewsCard`. Not built: avatar editing, real news images, real counts.

## Mantente Informado and Encuestas, mock data (SCRUM-432)

Home "Mantente Informado" opens a hub with two rows: Encuestas (chip with the active count) and Noticias (opens the news tab). Encuestas lists pending surveys (crimson tag and button when three days or fewer remain, brand navy otherwise), closed unanswered ones (grey, disabled "Cerrada") and completed ones. "Hacer ahora" starts a one-question-at-a-time flow (radio options, "Siguiente", then "Enviar encuesta") and a thanks screen; the answered survey moves to Realizadas. Both hub and list show the bottom bar with no tab highlighted and keep the back button. Pure logic (answer state machine, time-left format, urgency) is in `features/surveys/surveyLogic.ts`; data comes from the `SurveysRepository` port, whose only adapter is the in-memory mock `surveysRepository.ts` (synthetic surveys, no network call, answers kept in memory and not sent anywhere). New token `crimson`; new molecules `SurveyCard`, `OptionRadio`, `SectionHeading`; `ActionCard` accepts a `badge`. Not built: Reuniones y Actas, real survey service, per-question types other than single choice.

## Reportar Daño, restyle (SCRUM-434)

The report form follows the reference: "Reportar Daño" title and subtitle, bold sentence-case labels (`InputField`/`OptionList` with `reference`), a location card (`LocationCard`: map placeholder with a pin and "Obtener coordenadas actuales"), a dashed photo box (`UploadBox`) and a navy block submit button (`Button brand`). My incidents uses `IncidentCard` rows (category icon, status chip, chevron) and the detail uses `FieldCard`s. Behaviour is unchanged: same API calls, photo upload pipeline, location reading and idempotent retry. In preview sessions (`PREVIEW_TOKEN`) nothing touches the network: synthetic incidents and parishes (`features/incidents/previewIncidents.ts`), a synthetic location, local-only photo "upload" and a local "sent" result. Not built: the reference Fecha and Barrio/Sector fields (the report contract has no such fields; the server dates the report and assigns the parish) and a real map (needs a map provider decision).

## Screens

Login -> citizen Home (greeting, Telegram entry point, incidents) -> Report incident / My incidents -> Incident detail. Registration success returns to login with cedula prefilled. Top bar contains Settings and logout. No admin identity, Users, or placeholder screens are in scope. Navigation is a small route state in `src/screens/`; there is no navigation library.

The logo assets have white backgrounds; dark themes show them on a light rounded tile.

## Checks

```bash
cd apps/mobile
npm test
npm run typecheck
npm run bundle
bash -n ../../scripts/dev/build-apk.sh
```

`npm test` (Vitest) covers pure logic including raw-values guard, i18n fallback/placeholders/key parity, preferences parsing, citizen authorization and Telegram link allow-list. Record actual results. No QA APK build or distribution is claimed; component/e2e tests, real-device run, and WCAG audit are `NOT_RUN` unless separately evidenced.

## Entry sequence and app bar (SCRUM-435)

Before sign-in the app shows the splash, then the biometric screen, then the password login (`src/screens/entry.ts` is the tested stage machine). The biometric screen is visual only: there is no native biometric module, so the sensor and the button fall through to the password login. The app bar (menu or back, SUMAK logo, "Pedro Moncayo", ES/Kichwa pill, logout) opens the preferences from the menu button; on the password login the preferences stay reachable through the gear icon. Password recovery has no backend yet and shows a notice.
