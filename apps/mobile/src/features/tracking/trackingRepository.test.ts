import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { Connection } from '../../api/incidents';
import type { PublicWork } from '../../api/works';
import { createGraphqlTrackingRepository, formatIsoDate, toProject } from './trackingRepository';

const fetchPublicWorks = vi.fn();
vi.mock('../../api/works', () => ({ fetchPublicWorks: (...args: unknown[]) => fetchPublicWorks(...args) }));

const work = (overrides: Partial<PublicWork> = {}): PublicWork => ({
  workId: 'w1', title: 'Asfaltado Calle Sucre', titleKi: null, description: 'Rehabilitación', descriptionKi: ' ', sectorName: 'Tabacundo Centro',
  sectorNameKi: null, categoryName: 'Vialidad y Transporte', categoryNameKi: 'Ñankuna', workType: 'Vial', fiscalYear: 2026,
  plannedStart: '2026-05-25', plannedEnd: '2026-08-25', termMonths: 3, plannedAmount: '22000.00', remainingAmount: '12000.00',
  physicalProgress: 45, financialProgress: 60, supervisorName: 'Ing. Juan Pérez', phase: 1, carryover: false, status: 'IN_PROGRESS', ...overrides,
});

const connection: Connection = { baseUrl: 'http://x', accessToken: 't', newId: () => 'id' };

describe('toProject', () => {
  it('maps a published work to the tracking model', () => {
    const project = toProject(work());
    expect(project).toMatchObject({
      id: 'w1', group: 'Vialidad y Transporte', status: 'executing', progress: 45, accrued: 60, amount: 22000, remaining: 12000,
      start: '25/05/2026', end: '25/08/2026', phase: 1, year: 2026, carryover: false, supervisor: 'Ing. Juan Pérez',
    });
    expect(project.tag).toEqual({ es: 'Vialidad y Transporte', ki: 'Ñankuna' });
  });

  it('treats a blank Kichwa text as absent so the app falls back to Spanish', () => {
    expect(toProject(work()).description.ki).toBeNull();
  });

  it('shows works that are not in progress as "en proceso"', () => {
    expect(toProject(work({ status: 'PLANNED' })).status).toBe('process');
  });
});

describe('formatIsoDate', () => {
  it('formats ISO dates and keeps anything else', () => {
    expect(formatIsoDate('2026-05-25')).toBe('25/05/2026');
    expect(formatIsoDate('soon')).toBe('soon');
  });
});

describe('graphql tracking repository', () => {
  beforeEach(() => fetchPublicWorks.mockReset());

  it('follows the cursor until the last page', async () => {
    fetchPublicWorks
      .mockResolvedValueOnce({ items: [work({ workId: 'a' })], nextCursor: 'c1' })
      .mockResolvedValueOnce({ items: [work({ workId: 'b' })], nextCursor: null });
    const projects = await createGraphqlTrackingRepository(connection).loadProjects();
    expect(projects.map((p) => p.id)).toEqual(['a', 'b']);
    expect(fetchPublicWorks).toHaveBeenNthCalledWith(1, connection, null);
    expect(fetchPublicWorks).toHaveBeenNthCalledWith(2, connection, 'c1');
  });

  it('rejects when the backend fails so the screen can show the error state', async () => {
    fetchPublicWorks.mockRejectedValueOnce(new Error('error_network'));
    await expect(createGraphqlTrackingRepository(connection).loadProjects()).rejects.toThrow('error_network');
  });
});
