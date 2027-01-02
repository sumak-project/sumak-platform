import { CATEGORIES, STATUSES, type Category, type IncidentStatus, type Parish } from '../../api/incidents';
import type { IconName } from '../../components/atoms/Icon';
import type { Tone } from '../../components/atoms/Chip';
import type { TranslationKey } from '../../i18n/translate';

export const categoryKey = (category: string): TranslationKey =>
  (CATEGORIES as readonly string[]).includes(category) ? `category_${category as Category}` : 'category_other';

export const statusKey = (status: string): TranslationKey =>
  (STATUSES as readonly string[]).includes(status) ? `status_${status as IncidentStatus}` : 'status_unknown';

const TONES: Record<IncidentStatus, Tone> = {
  VALIDATING: 'warning',
  PENDING: 'warning',
  IN_REVIEW: 'neutral',
  ASSIGNED: 'neutral',
  RESOLVED: 'success',
  REJECTED: 'danger',
};

export const statusTone = (status: IncidentStatus): Tone => TONES[status] ?? 'neutral';

export function reasonKey(reasonCode: string): TranslationKey {
  if (reasonCode === 'OUTSIDE_TERRITORY') return 'reason_outside_territory';
  if (reasonCode === 'INSUFFICIENT_ACCURACY') return 'reason_insufficient_accuracy';
  return 'reason_other';
}

/** The parish is assigned by the server after it validates the location. */
export function parishName(parishes: Parish[], parishRef: string | null): string | null {
  return parishes.find((parish) => parish.parishRef === parishRef)?.name ?? null;
}

/** Local date and time as dd/mm/aaaa hh:mm; empty for an unreadable value. */
export function formatDate(iso: string): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '';
  const two = (value: number) => String(value).padStart(2, '0');
  return `${two(date.getDate())}/${two(date.getMonth() + 1)}/${date.getFullYear()} ${two(date.getHours())}:${two(date.getMinutes())}`;
}

const ICONS: Record<Category, IconName> = {
  ROADS: 'car', WATER: 'drop', DRAINS: 'drop', STREET_LIGHTING: 'flame', COMMUNITY_SPACES: 'people',
  SEWERAGE: 'wrench', WORK_COMPLAINT: 'warning',
};

export const categoryIcon = (category: string): IconName => ICONS[category as Category] ?? 'wrench';
