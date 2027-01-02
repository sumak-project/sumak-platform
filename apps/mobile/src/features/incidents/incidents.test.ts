import { describe, expect, it } from 'vitest';
import { CATEGORIES, STATUSES } from '../../api/incidents';
import { es } from '../../i18n/es';
import { backFrom } from '../../screens/routes';
import { categoryIcon, categoryKey, formatDate, parishName, reasonKey, statusKey } from './presentation';
import { MAX_SUMMARY, prepareSubmission, validateReport, type ReportForm } from './reportDraft';

const form: ReportForm = {
  mediaIds: [],
  category: 'WATER', summary: ' Leak ', description: 'Synthetic leak',
  geo: { latitude: 0, longitude: -78, accuracyMeters: 5 },
};

describe('report draft', () => {
  it('trims text and requires every field', () => {
    expect(validateReport(form)).toMatchObject({ content: { summary: 'Leak' } });
    expect(validateReport({ ...form, category: null })).toEqual({ error: 'error_category' });
    expect(validateReport({ ...form, summary: ' ' })).toEqual({ error: 'error_summary' });
    expect(validateReport({ ...form, summary: 'a'.repeat(MAX_SUMMARY + 1) })).toEqual({ error: 'error_summary' });
    expect(validateReport({ ...form, description: '' })).toEqual({ error: 'error_description' });
    expect(validateReport({ ...form, geo: null })).toEqual({ error: 'error_location_missing' });
  });

  it('keeps the ids for a retry and renews them when the content changes', () => {
    let next = 0;
    const newId = () => String(++next);
    const content = (validateReport(form) as Extract<ReturnType<typeof validateReport>, { content: unknown }>).content;
    const first = prepareSubmission(null, content, newId);
    expect(first.input.clientOperationId).not.toBe(first.input.commandId);
    expect(prepareSubmission(first, content, newId)).toBe(first);
    const changed = prepareSubmission(first, { ...content, summary: 'Other' }, newId);
    expect(changed.input.commandId).not.toBe(first.input.commandId);
    expect(changed.input.clientOperationId).not.toBe(first.input.clientOperationId);
  });
});

describe('presentation', () => {
  it('has an icon for every category and a fallback', () => {
    for (const category of CATEGORIES) expect(categoryIcon(category)).toBeTruthy();
    expect(categoryIcon('unknown')).toBe('wrench');
  });

  it('has Spanish text for every category and status', () => {
    for (const category of CATEGORIES) expect(es[categoryKey(category)]).toBeTruthy();
    for (const status of STATUSES) expect(es[statusKey(status)]).toBeTruthy();
    expect(categoryKey('NEW')).toBe('category_other');
    expect(statusKey('NEW')).toBe('status_unknown');
    expect(reasonKey('OUTSIDE_TERRITORY')).toBe('reason_outside_territory');
    expect(reasonKey('X')).toBe('reason_other');
  });

  it('resolves parish names and formats dates', () => {
    expect(parishName([{ parishRef: 'p', name: 'Tocachi' }], 'p')).toBe('Tocachi');
    expect(parishName([], null)).toBeNull();
    expect(formatDate('2026-12-20T10:05:00')).toBe('20/12/2026 10:05');
    expect(formatDate('nope')).toBe('');
  });

  it('returns to the screen the detail was opened from', () => {
    expect(backFrom({ name: 'detail', incidentId: 'i', from: 'list' })).toEqual({ name: 'list' });
    expect(backFrom({ name: 'detail', incidentId: 'i', from: 'home' })).toEqual({ name: 'home' });
    expect(backFrom({ name: 'report' })).toEqual({ name: 'home' });
  });
});

describe('report draft with photos', () => {
  it('omits mediaIds when there are no photos and includes them otherwise', () => {
    const none = validateReport(form) as { content: Record<string, unknown> };
    expect('mediaIds' in none.content).toBe(false);
    const withPhotos = validateReport({ ...form, mediaIds: ['m1', 'm2'] }) as { content: Record<string, unknown> };
    expect(withPhotos.content.mediaIds).toEqual(['m1', 'm2']);
    const a = prepareSubmission(null, none.content as never, () => 'x');
    const b = prepareSubmission(a, withPhotos.content as never, () => 'y');
    expect(b).not.toBe(a);
    expect(b.input.mediaIds).toEqual(['m1', 'm2']);
  });
});
