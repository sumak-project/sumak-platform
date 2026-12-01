// Strings without a reviewed Kichwa source stay in Spanish through the fallback.
const es = {
  environment_label: 'Ambiente',
  environment_local: 'LOCAL',
  login_title: 'Propuesta Participativa',
  login_subtitle: 'Municipio de Pedro Moncayo',
  login_username_label: 'Usuario institucional',
  login_username_placeholder: 'Ej. demo-superadmin',
  login_password_label: 'Contraseña',
  login_password_placeholder: '••••••••',
  login_button: 'Ingresar',
  error_missing: 'Ingrese su usuario y contraseña.',
  error_unavailable: 'Este ambiente todavía no está disponible.',
  error_credentials: 'Usuario o contraseña incorrectos.',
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
