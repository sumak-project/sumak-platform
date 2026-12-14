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
  login_show_password: 'Pakasha shimita rikuchina',
  login_hide_password: 'Pakasha shimita pakana',
  cedula: 'Cédula',
  cedula_hint: '10 yupaykuna',
  register: 'Mushuk kuentata rurana',
  registered: 'Kuentaka rurashkami. Pakasha shimiwan yaykuy.',
  back_login: 'Yaykunaman tikrana',
  synthetic_only: 'Yachankapak wallpashka willaykunallata churay. Wacharishka punchata, antanikpa yupaytapash mana wakaychanchikchu.',
  first_names: 'Shutikuna',
  last_names: 'Ayllu shutikuna',
  birth_date: 'Wacharishka puncha (wata-killa-puncha)',
  date_format: 'YYYY-MM-DD',
  email: 'Anta chaski',
  phone: 'Antanikpa yupay',
  confirm_password: 'Pakasha shimita kutin killkay',
  password_policy: '12 manta 128 kama killkakunata churay: hatun killka, uchilla killka, yupay, unancha.',
  error_cedula: 'Cédulapa 10 yupaykunata churay.',
  error_names: 'Shutikunata, ayllu shutikunatapash churay. Shukllapi 100 killkakama.',
  error_birth_date: 'Wacharishka punchata alli churay (YYYY-MM-DD). Kipa puncha mana kanchu.',
  error_email: 'Anta chaskita rikuy.',
  error_phone: '7 manta 15 kama yupaykunata churay. Kallariypi + churay ushanki.',
  error_confirmation: 'Pakasha shimikuna mana paktankunachu.',
  error_registration: 'Kuentata rurashkata mana yachanchikchu. Willaykunata rikuy uta yaykuy.',
  error_missing: 'Cédulata, pakasha shimitapash churay.',
  error_credentials: 'Cédula uta pakasha shimi mana allichu.',
  error_unavailable: 'Kay llankana manarak tiyanchu.',
  error_network: 'Mana tinkiy usharirkachu.',
  error_unexpected: 'Pantay tiyarka. Kutin ruray.',
  error_forbidden: 'Kay kuentawan mana yaykuy ushankichu.',
  login_button: 'Yaykuna',
  footer_initiative: 'TANTANAKUSHPA RURAY',
};
