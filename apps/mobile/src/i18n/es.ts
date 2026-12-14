/** Source language: every key lives here and TranslationKey comes from it (a missing key is a compile error). */
export const es = {
  app_name: 'SUMAK',
  app_tagline: 'Bienestar Colectivo y Transparencia',
  ok: 'Aceptar',
  close: 'Cerrar',

  environment_label: 'Ambiente',
  environment_local: 'LOCAL',
  login_title: 'Propuesta Participativa',
  login_subtitle: 'Municipio de Pedro Moncayo',
  login_username_label: 'Usuario ciudadano',
  login_username_placeholder: 'Ingrese su usuario',
  login_password_label: 'Contraseña',
  login_password_placeholder: '••••••••',
  login_button: 'Ingresar',
  login_show_password: 'Mostrar contraseña',
  login_hide_password: 'Ocultar contraseña',
  footer_initiative: 'INICIATIVA CONJUNTA',
  logout: 'Cerrar sesión',

  error_missing: 'Ingrese su usuario y contraseña.',
  error_unavailable: 'Este ambiente todavía no está disponible.',
  error_credentials: 'Usuario o contraseña incorrectos.',
  error_forbidden: 'El acceso fue rechazado para esta cuenta.',
  error_citizen_only: 'Esta aplicación es solo para la ciudadanía. Si usa una cuenta institucional, ingrese desde la web o la aplicación de escritorio.',
  error_network: 'No se pudo conectar con el servidor de la demostración.',
  error_unexpected: 'El servidor respondió con un error. Intente nuevamente.',

  nav_home: 'Inicio',

  settings: 'Preferencias',
  settings_theme: 'Tema',
  settings_theme_light: 'Claro',
  settings_theme_dark: 'Oscuro',
  settings_theme_system: 'Sistema',
  settings_language: 'Idioma',
  settings_language_es: 'Español',
  settings_language_ki: 'Kichwa',
  settings_text_size: 'Tamaño del texto',
  settings_text_size_sm: 'Pequeño',
  settings_text_size_md: 'Normal',
  settings_text_size_lg: 'Grande',
  settings_text_size_xl: 'Muy grande',
  settings_note: 'Se guardan en este dispositivo.',

  home_welcome: 'Hola, {name}',

  telegram_title: 'Conecta Telegram',
  telegram_greeting_named: 'Hola, {name}.',
  telegram_greeting: 'Hola.',
  telegram_body:
    'Conecta tu cuenta y recibirás por Telegram aviso de todo: inicios de sesión, cambios y elementos que lleguen.',
  telegram_connect: 'Conectar con Telegram',
  telegram_later: 'Ahora no',
  telegram_opened: 'Abre Telegram y pulsa Iniciar; el enlace vence en 15 minutos.',
  telegram_error: 'No se pudo crear el enlace. Intente nuevamente.',
  telegram_linked: 'Telegram conectado',
  telegram_pending: 'Esperando que pulses Iniciar en Telegram',
} as const;

export type TranslationKey = keyof typeof es;
