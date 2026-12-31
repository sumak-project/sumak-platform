import type { TranslationKey } from './es';

/**
 * Kichwa (kichwa unificado). DRAFT: written without a native-speaker review, so every entry must be
 * validated by the Kichwa reviewer before production. A missing key falls back to Spanish, so the
 * interface never breaks; the review queue is the keys absent here or marked in UI-GUIDE.md.
 */
export const ki: Partial<Record<TranslationKey, string>> = {
  app_tagline: 'Tukuypak alli kawsay, sut’i llankay',
  app_admin: 'Kamachik',
  loading: 'Kargakun',
  ok: 'Ari',
  close: 'Wichkana',

  login_retry: 'Yaykuna',
  logout: 'Llukshina',

  nav_label: 'Kuskakuna',
  nav_home: 'Kallari',
  nav_users: 'Runakuna',
  nav_works: 'Llankaykuna & kullki',
  nav_budget: 'Kullki wakichiy',
  nav_incidents: 'Mutsuriykuna & llakikuna',
  nav_communication: 'Willaykuna & tantanakuy',
  nav_open: 'Menúta kichana',
  nav_close: 'Menúta wichkana',
  under_construction: 'Kay kuska rurakunkallami.',
  under_construction_hint: 'Wakichishka kashpaka, kaypimi rikurinka.',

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
  account_menu: 'Kuenta',

  home_welcome: 'Alli puncha, {name}',
  identity_title: 'Yaykushka',
  identity_account: 'Kuenta',
  identity_roles: 'Ruraykuna',
  identity_none: 'Mana kan',

  home_subtitle: 'Kaymi kikinpak kuenta, shinallatak kay wankurinpi ima rurayta ushashkapash.',
  identity_scopes: 'Chayaykuna',
  identity_actions: 'Ruray ushashkakuna',
  identity_version: 'Versión',
  role_SUPER_ADMINISTRATOR: 'Hatun kamachik',
  role_WORKS_AND_FINANCE_ADMINISTRATOR: 'Llankaykuna & kullki kamachik',
  role_INCIDENTS_AND_COMPLAINTS_OPERATOR: 'Mutsuriykuna & llakikuna llankak',
  role_SOCIAL_COMMUNICATION_AND_CITIZEN_PARTICIPATION: 'Willaykuna & llaktamasi tantanakuy',
  'action_identity.users.read': 'Runakunata rikuna',
  'action_identity.users.link': 'Runakunata tinkichina',
  'action_identity.users.status.write': 'Runakunapak kawsayta shukyachina',
  'action_identity.roles.assign': 'Ruraykunata kuna',
  users_count: '{count} runakuna',
  users_error: 'Runakuna katukta mana charirkanchu.',
  settings_note: 'Kay maskanallapimi paktan.',
  scope_GLOBAL: 'Tukuy',
  status_PRE_REGISTERED: 'Ñawpa killkashka',
  status_ACTIVE: 'Kawsakun',
  status_SUSPENDED: 'Sayachishka',

  users_status: 'Kawsay',
  users_all: 'Tukuy',
  users_empty: 'Chay kawsaypi runakuna mana kan.',

  telegram_later: 'Kunanka mana',
  telegram_connect: 'Telegramwan tinkichina',
  telegram_linked: 'Telegramwan tinkichishka',
  nav_news: 'Willaykuna',
};
