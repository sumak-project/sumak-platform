import { describe, expect, it } from 'vitest';
import { CATEGORIES, STATUSES } from '../../api/incidents';
import { PREVIEW_INCIDENT_ID, PREVIEW_PARISHES, previewIncident, previewIncidents } from './previewIncidents';

describe('preview incidents', () => {
  it('lists synthetic incidents with valid categories and statuses and unique ids', () => {
    const items = previewIncidents();
    expect(items.length).toBeGreaterThanOrEqual(3);
    expect(new Set(items.map((item) => item.incidentId)).size).toBe(items.length);
    for (const item of items) {
      expect(CATEGORIES as readonly string[]).toContain(item.category);
      expect(STATUSES as readonly string[]).toContain(item.status);
    }
  });

  it('only references known parishes', () => {
    const known = PREVIEW_PARISHES.map((parish) => parish.parishRef);
    for (const item of previewIncidents()) if (item.parishRef) expect(known).toContain(item.parishRef);
  });

  it('finds an incident by id, including the one a preview report creates', () => {
    expect(previewIncident(PREVIEW_INCIDENT_ID)?.incidentId).toBe(PREVIEW_INCIDENT_ID);
    expect(previewIncident('missing')).toBeNull();
  });
});
