import { log } from '../../api/log';
import type { TranslationKey } from '../../i18n/translate';

export interface Meeting {
  readonly id: string;
  readonly tag: TranslationKey;
  readonly title: TranslationKey;
  /** "Hoy, 08:30 AM en la Casa Comunal de Tabacundo Centro." */
  readonly when: TranslationKey;
  readonly urgent: boolean;
}

/**
 * Port for assemblies and meeting minutes. Only the in-memory mock below exists until the assembly
 * service does; a real adapter replaces it without touching the screens. Synthetic content, no network call.
 */
export interface AssembliesRepository {
  list(): ReadonlyArray<Meeting>;
  /** Number of urgent meetings (the "2 Urgentes" chip). */
  urgentCount(): number;
  /** The urgent meeting shown as a card in the hub, if any. */
  featured(): Meeting | undefined;
  hasAttended(id: string): boolean;
  /** Registers attendance once; false when the meeting is unknown or already registered. */
  registerAttendance(id: string): boolean;
}

const MEETINGS: ReadonlyArray<Meeting> = [
  { id: 'budget', tag: 'meeting_tag_today', title: 'meeting_1_title', when: 'meeting_1_when', urgent: true },
  { id: 'workshop', tag: 'meeting_tag_tomorrow', title: 'meeting_2_title', when: 'meeting_2_when', urgent: true },
  { id: 'accounts', tag: 'meeting_tag_upcoming', title: 'meeting_3_title', when: 'meeting_3_when', urgent: false },
];

/** Mock adapter: synthetic meetings; attendance is kept in memory only. */
export function createInMemoryAssembliesRepository(): AssembliesRepository {
  const attended = new Set<string>();
  return {
    list: () => MEETINGS,
    urgentCount: () => MEETINGS.filter((m) => m.urgent).length,
    featured: () => MEETINGS.find((m) => m.urgent),
    hasAttended: (id) => attended.has(id),
    registerAttendance(id) {
      if (!MEETINGS.some((m) => m.id === id) || attended.has(id)) {
        log('WARN', { operation: 'assembly_attendance', error_code: 'not_registrable', message: 'Mock meeting is unknown or already registered' });
        return false;
      }
      attended.add(id);
      log('INFO', { operation: 'assembly_attendance', message: 'Mock attendance registered, kept in memory only' });
      return true;
    },
  };
}
