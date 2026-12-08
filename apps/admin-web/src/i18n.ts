// Strings without a reviewed Kichwa source stay in Spanish through the fallback.
const es = {
  login_retry: 'Ingresar',
  error_credentials: 'La sesión expiró o las credenciales no son válidas. Ingrese nuevamente.',
  error_forbidden: 'El acceso fue rechazado para esta cuenta.',
  error_network: 'No se pudo conectar con el servidor de la demostración.',
  error_unexpected: 'El servidor respondió con un error. Intente nuevamente.',
  error_session_cancelled: 'Ingreso cancelado: la sesión abierta en otro navegador o dispositivo sigue activa.',
  identity_title: 'Sesión iniciada',
  identity_account: 'Cuenta',
  identity_roles: 'Roles',
  identity_scopes: 'Alcances',
  identity_actions: 'Acciones permitidas',
  identity_version: 'Versión',
  identity_none: 'Ninguno',
  push_enable: 'Activar avisos en este navegador',
  push_enabled: 'Avisos del navegador activados',
  push_blocked: 'Los avisos están bloqueados en este navegador. Habilítelos en la configuración del sitio.',
  push_error: 'No se pudieron activar los avisos. Intente nuevamente.',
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
  loading: 'Cargando',
  nav_label: 'Secciones',
  nav_home: 'Inicio',
  nav_users: 'Usuarios',
  nav_works: 'Obras y finanzas',
  nav_incidents: 'Incidentes y quejas',
  nav_communication: 'Comunicación y participación',
  under_construction: 'Esta sección está en construcción.',
  users_status: 'Estado',
  users_all: 'Todos',
  users_empty: 'No hay usuarios con ese estado.',
  users_error: 'No se pudo cargar la lista de usuarios.',
  logout: 'Cerrar Sesión',
};

export type TranslationKey = keyof typeof es;
export type Language = 'es' | 'ki';

const ki: Partial<Record<TranslationKey, string>> = {
  login_retry: 'Yaykuna',
  logout: 'Llukshina',
  push_enable: 'Kay wasipi willachikunata kichay',
};

export const translate = (language: Language, key: TranslationKey): string =>
  (language === 'ki' ? ki[key] : undefined) ?? es[key];
