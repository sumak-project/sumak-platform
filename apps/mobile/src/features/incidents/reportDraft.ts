import type { Category, GeoInput, ReportIncidentInput } from '../../api/incidents';

/** Same bounds as incident-svc, counted in code points. */
export const MAX_SUMMARY = 240;
export const MAX_DESCRIPTION = 4000;

export interface ReportForm {
  category: Category | null;
  summary: string;
  description: string;
  geo: GeoInput | null;
  /** Ids of the photos that finished uploading. */
  mediaIds: string[];
}

export const EMPTY_FORM: ReportForm = { category: null, summary: '', description: '', geo: null, mediaIds: [] };

export type ReportFormError = 'error_category' | 'error_summary' | 'error_description' | 'error_location_missing';

type Content = Omit<ReportIncidentInput, 'clientOperationId' | 'commandId'>;

const fits = (text: string, max: number) => text.length > 0 && [...text].length <= max;

export function validateReport(form: ReportForm): { content: Content } | { error: ReportFormError } {
  const summary = form.summary.trim();
  const description = form.description.trim();
  if (!form.category) return { error: 'error_category' };
  if (!fits(summary, MAX_SUMMARY)) return { error: 'error_summary' };
  if (!fits(description, MAX_DESCRIPTION)) return { error: 'error_description' };
  if (!form.geo) return { error: 'error_location_missing' };
  const content: Content = { category: form.category, summary, description, geo: form.geo };
  if (form.mediaIds.length > 0) content.mediaIds = [...form.mediaIds];
  return { content };
}

export interface Submission {
  fingerprint: string;
  input: ReportIncidentInput;
}

/**
 * A retry of the same content keeps both idempotency ids, so the server stores one incident. Changed
 * content is a different command: the server rejects a reused id that carries other data.
 */
export function prepareSubmission(previous: Submission | null, content: Content, newId: () => string): Submission {
  const fingerprint = JSON.stringify(content);
  if (previous?.fingerprint === fingerprint) return previous;
  return { fingerprint, input: { ...content, clientOperationId: newId(), commandId: newId() } };
}
