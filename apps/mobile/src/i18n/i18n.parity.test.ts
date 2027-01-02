import { describe, expect, it } from 'vitest';
import { es } from './es';
import { ki } from './ki';

/**
 * Spanish (es) and Kichwa (ki) must stay in step: a key without Kichwa silently shows Spanish.
 * Keys below are KNOWN untranslated debt from screens outside the registration flow (audit in SCRUM-423).
 * This is a ratchet: never add a key here for new work; remove a key as soon as it is translated (the
 * test fails if a listed key already has Kichwa). Target: empty list.
 */
const KI_PENDING: string[] = [
  // incidents
  'category_COMMUNITY_SPACES',
  'category_DRAINS',
  'category_ROADS',
  'category_SEWERAGE',
  'category_STREET_LIGHTING',
  'category_WATER',
  'category_WORK_COMPLAINT',
  'category_other',
  'error_category',
  'error_description',
  'error_incident_conflict',
  'error_incident_invalid',
  'error_incident_not_found',
  'error_location_denied',
  'error_location_missing',
  'error_location_unavailable',
  'error_rate_limited',
  'error_service_unavailable',
  'error_summary',
  'incident_created',
  'incident_parish',
  'incident_parish_pending',
  'incident_parish_unavailable',
  'incident_updated',
  'incidents_empty',
  'incidents_more',
  'reason_insufficient_accuracy',
  'reason_other',
  'reason_outside_territory',
  'report_category',
  'report_description',
  'report_location',
  'report_location_again',
  'report_location_hint',
  'report_location_ready',
  'report_location_use',
  'report_send',
  'report_sent',
  'report_sent_title',
  'report_summary',
  'report_view',
  'status_ASSIGNED',
  'status_IN_REVIEW',
  'status_PENDING',
  'status_REJECTED',
  'status_RESOLVED',
  'status_VALIDATING',
  'status_unknown',
  // photos
  'error_upload_expired',
  'error_upload_rejected',
  'photo_empty',
  'photo_expired',
  'photo_limit',
  'photo_network',
  'photo_read',
  'photo_rejected',
  'photo_remove',
  'photo_retry',
  'photo_service',
  'photo_session',
  'photo_status_checking',
  'photo_status_failed',
  'photo_status_preparing',
  'photo_status_ready',
  'photo_status_uploading',
  'photo_status_waiting',
  'photo_thumbnail',
  'photo_too_large',
  'photo_type',
  'photo_unexpected',
  'photos_add',
  'photos_failed_note',
  'photos_hint',
  'photos_title',
  // telegram
  'telegram_body',
  'telegram_error',
  'telegram_greeting',
  'telegram_greeting_named',
  'telegram_opened',
  'telegram_title',
  // shell
  'error_session',
  'refresh',
];

const esKeys = Object.keys(es);
const kiKeys = Object.keys(ki);
const placeholders = (text: string) => (text.match(/\{\w+\}/g) ?? []).sort();

describe('es/ki parity (SCRUM-423)', () => {
  it('has no Kichwa key without a Spanish source key', () => {
    expect(kiKeys.filter((key) => !(key in es))).toEqual([]);
  });

  it('has no Spanish key without Kichwa, except the listed pending debt', () => {
    expect(esKeys.filter((key) => !(key in ki) && !KI_PENDING.includes(key))).toEqual([]);
  });

  it('keeps the pending list honest (no translated or unknown keys)', () => {
    expect(KI_PENDING.filter((key) => key in ki || !(key in es))).toEqual([]);
  });

  it('translates every registration key', () => {
    const registration = esKeys.filter((key) =>
      /^(register|reg_|first_|second_|birth_|picker_|month_|password_|cedula|email|phone|confirm_|registering|form_fix|error_(required|name_too_long|birth_date|cedula|names|email|phone|confirmation|registration))/.test(key));
    expect(registration.length).toBeGreaterThan(40);
    expect(registration.filter((key) => !(key in ki))).toEqual([]);
  });

  it('keeps the same placeholders in both languages', () => {
    const mismatched = kiKeys.filter((key) => placeholders(ki[key as keyof typeof ki]!) .join() !== placeholders(es[key as keyof typeof es]).join());
    expect(mismatched).toEqual([]);
  });

  it('has no empty translations', () => {
    expect([...esKeys.filter((key) => !es[key as keyof typeof es].trim()), ...kiKeys.filter((key) => !ki[key as keyof typeof ki]?.trim())]).toEqual([]);
  });
});
