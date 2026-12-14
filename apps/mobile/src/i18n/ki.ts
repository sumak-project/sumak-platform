import type { TranslationKey } from './es';

/**
 * Kichwa (kichwa unificado). DRAFT: written without a native-speaker review (`pendiente`); a missing
 * key falls back to Spanish, so the interface never breaks. Entries are shared with admin-web.
 */
export const ki: Partial<Record<TranslationKey, string>> = {
  app_tagline: 'Tukuypak alli kawsay, sut’i llankay',
  ok: 'Ari',
  close: 'Wichkana',

  logout: 'Llukshina',

  error_citizen_only: 'Kay aplicación llaktamasikunapallami. Instituciónpak kuentawan kashpaka, webmanta uta computadora aplikaciónmanta yaykuy.',
  nav_home: 'Kallari',

  settings: 'Allichiykuna',
  settings_theme: 'Llimpi',
  settings_theme_light: 'Achik',
  settings_theme_dark: 'Tuta',
  settings_theme_system: 'Sistema',
  settings_language: 'Shimi',
  settings_language_es: 'Español',
  settings_language_ki: 'Kichwa',
  settings_text_size: 'Killkay hatun',
  settings_text_size_sm: 'Uchilla',
  settings_text_size_md: 'Chawpi',
  settings_text_size_lg: 'Hatun',
  settings_text_size_xl: 'Ancha hatun',

  home_welcome: 'Alli puncha, {name}',
  settings_note: 'Kay maskanallapimi paktan.',

  telegram_later: 'Kunanka mana',
  telegram_connect: 'Telegramwan tinkichina',
  telegram_linked: 'Telegramwan tinkichishka',

  login_title: 'Tantanakuy Yuyaykuna',
  login_subtitle: 'Pedro Moncayo Kitilli',
  login_password_label: 'Pakasha shimi',
  login_button: 'Yaykuna',
  footer_initiative: 'TANTANAKUSHPA RURAY',
};
