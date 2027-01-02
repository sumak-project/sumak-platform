import { log } from '../../api/log';
import { identityOf, isPreviewSession } from './identity';

export interface ProfileActivity {
  readonly votes: number;
  readonly reports: number;
  readonly surveys: number;
}

export interface ProfileData {
  readonly name: string | null;
  readonly initials: string;
  readonly maskedCedula: string;
  readonly userId: string | null;
  readonly email: string | null;
  readonly phone: string | null;
  readonly parish: string | null;
  /** Null when the counts are unknown (no backend yet). */
  readonly activity: ProfileActivity | null;
}

/**
 * Port for the citizen profile. Only the in-memory mock exists: the preview session shows synthetic contact
 * data and counts, a real session shows only what the token gives (name, masked cedula) and nothing invented.
 */
export interface ProfileRepository {
  getProfile(accessToken: string): ProfileData;
}

/** First letters of the first two words in upper case; '?' when there is no name. */
export function initialsOf(name: string | null): string {
  const words = (name ?? '').trim().split(/\s+/).filter(Boolean);
  if (words.length === 0) return '?';
  return words.slice(0, 2).map((word) => word.charAt(0).toUpperCase()).join('');
}

const PREVIEW_DETAILS = {
  userId: 'usr_001',
  email: 'juan.perez@ejemplo.com',
  phone: '0987654321',
  parish: 'Tabacundo',
  activity: { votes: 12, reports: 3, surveys: 8 },
} as const;

export function createInMemoryProfileRepository(): ProfileRepository {
  return {
    getProfile(accessToken) {
      const { name, maskedCedula } = identityOf(accessToken);
      const preview = isPreviewSession(accessToken);
      log('DEBUG', { operation: 'profile_get', message: preview ? 'Mock profile read (preview)' : 'Mock profile read (session)' });
      return {
        name,
        initials: initialsOf(name),
        maskedCedula,
        userId: preview ? PREVIEW_DETAILS.userId : null,
        email: preview ? PREVIEW_DETAILS.email : null,
        phone: preview ? PREVIEW_DETAILS.phone : null,
        parish: preview ? PREVIEW_DETAILS.parish : null,
        activity: preview ? PREVIEW_DETAILS.activity : null,
      };
    },
  };
}
