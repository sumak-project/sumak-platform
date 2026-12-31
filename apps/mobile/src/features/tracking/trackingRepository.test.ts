import { describe, expect, it } from 'vitest';
import { es } from '../../i18n/es';
import { ki } from '../../i18n/ki';
import { averageProgress } from './trackingLogic';
import { createInMemoryTrackingRepository } from './trackingRepository';

describe('in-memory tracking repository (mock, SCRUM-433)', () => {
  const repo = createInMemoryTrackingRepository();

  it('matches the reference category cards for 2026', () => {
    const [roads, health] = repo.categories(2026);
    expect([roads?.projectCount, roads?.budget, roads?.progress]).toEqual([2, 2_800_000, 65]);
    expect([health?.projectCount, health?.budget, health?.progress]).toEqual([1, 1_500_000, 80]);
    expect(repo.categories(2025)).toEqual([]);
    expect(repo.fiscalYears()).toEqual([2026, 2025]);
  });

  it('matches the reference carryover summary', () => {
    const projects = repo.carryover().flatMap((g) => g.projects);
    expect(projects.reduce((sum, p) => sum + p.remaining, 0)).toBe(1_700_000);
    expect(averageProgress(projects.map((p) => p.progress))).toBe(65);
  });

  it('finds projects by id and returns undefined for unknown ones', () => {
    expect(repo.getProject('sucre')?.phase).toBe(1);
    expect(repo.getProject('nope')).toBeUndefined();
  });

  it('keeps valid percentages and phases', () => {
    for (const p of repo.carryover().flatMap((g) => g.projects).concat(repo.projectsOf('roads'), repo.projectsOf('health'))) {
      for (const v of [p.progress, p.accrued]) expect(v >= 0 && v <= 100).toBe(true);
      expect(p.phase >= 0 && p.phase <= 2).toBe(true);
    }
  });

  it('has Spanish and Kichwa text for every project, category and group', () => {
    const keys = [
      ...repo.categories(2026).map((c) => c.name),
      ...repo.carryover().map((g) => g.heading),
      ...repo.carryover().flatMap((g) => g.projects),
      ...repo.projectsOf('roads'),
      ...repo.projectsOf('health'),
    ].flatMap((x) => (typeof x === 'string' ? [x] : 'title' in x ? [x.tag, x.title, x.description, x.sector, x.supervisor] : []));
    expect(keys.length).toBeGreaterThan(10);
    for (const key of keys) {
      expect(es[key], key).toBeTruthy();
      expect(ki[key as keyof typeof ki], key).toBeTruthy();
    }
  });
});
