// Offline design preview (SCRUM-427): a build flag, never set in the environment builds that talk to a backend.
// The credentials are synthetic, public and open nothing: the signed-in session carries no real token.
export const PREVIEW = process.env.EXPO_PUBLIC_PREVIEW === '1';
export const PREVIEW_CEDULA = '0000000000';
export const PREVIEW_PASSWORD = 'vista-previa';
export const PREVIEW_TOKEN = 'preview';

export function isPreviewLogin(cedula: string, password: string, enabled: boolean = PREVIEW): boolean {
  return enabled && cedula === PREVIEW_CEDULA && password === PREVIEW_PASSWORD;
}
