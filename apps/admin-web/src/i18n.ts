// Strings without a reviewed Kichwa source stay in Spanish through the fallback.
const es = {
  login_title: 'Propuesta Participativa',
  login_subtitle: 'Municipio de Pedro Moncayo',
  login_username_label: 'Cédula',
  login_username_placeholder: 'Ej. 1700000001',
  login_password_label: 'Contraseña',
  login_password_placeholder: '••••••••',
  login_button: 'Ingresar',
  error_missing: 'Ingrese su cédula y contraseña.',
  error_credentials: 'Cédula o contraseña incorrectos.',
  error_forbidden: 'El acceso fue rechazado para esta cuenta.',
  error_network: 'No se pudo conectar con el servidor de la demostración.',
  error_unexpected: 'El servidor respondió con un error. Intente nuevamente.',
  identity_title: 'Sesión iniciada',
  identity_account: 'Cuenta',
  identity_roles: 'Roles',
  identity_scopes: 'Alcances',
  identity_actions: 'Acciones permitidas',
  identity_version: 'Versión',
  identity_none: 'Ninguno',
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
  logout: 'Cerrar Sesión',
  footer_initiative: 'INICIATIVA CONJUNTA',
};

export type TranslationKey = keyof typeof es;
export type Language = 'es' | 'ki';

const ki: Partial<Record<TranslationKey, string>> = {
  login_title: 'Tantanakuy Yuyaykuna',
  login_subtitle: 'Pedro Moncayo Kitilli',
  login_password_label: 'Pakasha shimi',
  login_button: 'Yaykuna',
  logout: 'Llukshina',
  footer_initiative: 'TANTANAKUSHPA RURAY',
};

export const translate = (language: Language, key: TranslationKey): string =>
  (language === 'ki' ? ki[key] : undefined) ?? es[key];
