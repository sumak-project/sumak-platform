import { PREVIEW_TOKEN } from '../../api/preview';
import { firstNameFromToken, usernameFromToken } from '../../api/session';

/** Synthetic identity shown in the offline design preview. */
export const PREVIEW_IDENTITY = { name: 'Juan Pérez', cedula: '1712345678' } as const;

/** Keeps the first two and last two digits: 17******78. Anything that is not a 10-digit cedula is hidden. */
export function maskCedula(value: string | null): string {
  if (!value || !/^\d{10}$/.test(value)) return '**********';
  return `${value.slice(0, 2)}******${value.slice(-2)}`;
}

export const isPreviewSession = (accessToken: string): boolean => accessToken === PREVIEW_TOKEN;

export interface DisplayIdentity {
  name: string | null;
  maskedCedula: string;
}

/** Name and masked cedula for the greeting and profile; preview sessions never read the token. */
export function identityOf(accessToken: string): DisplayIdentity {
  if (isPreviewSession(accessToken)) return { name: PREVIEW_IDENTITY.name, maskedCedula: maskCedula(PREVIEW_IDENTITY.cedula) };
  const name = firstNameFromToken(accessToken);
  return { name: name && !/\d/.test(name) ? name : null, maskedCedula: maskCedula(usernameFromToken(accessToken)) };
}
