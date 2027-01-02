import { describe, expect, it } from 'vitest';
import { averageProgress, carryoverGroups, categoriesOf, clampPercent, fiscalYears, formatBudget, formatExact, phaseStates, pick, projectsOfCategory } from './trackingLogic';
import { toProject } from './trackingRepository';
import type { PublicWork } from '../../api/works';

const make = (overrides: Partial<PublicWork>) =>
  toProject({
    workId: 'w', title: 'T', titleKi: null, description: 'D', descriptionKi: null, sectorName: 'S', sectorNameKi: null, categoryName: 'Vialidad',
    categoryNameKi: null, workType: 'x', fiscalYear: 2026, plannedStart: '2026-01-01', plannedEnd: '2026-02-01', termMonths: 1, plannedAmount: '100.00',
    remainingAmount: '50.00', physicalProgress: 40, financialProgress: 50, supervisorName: 'X', phase: 0, carryover: false, status: 'IN_PROGRESS', ...overrides,
  });

describe('tracking logic (SCRUM-433)', () => {
  it('averages and clamps progress', () => {
    expect(averageProgress([45, 85])).toBe(65);
    expect(averageProgress([])).toBe(0);
    expect(averageProgress([150, 50])).toBe(75);
    expect(clampPercent(-4)).toBe(0);
    expect(clampPercent(64.6)).toBe(65);
  });

  it('marks phases before the current one done and after it pending', () => {
    expect(phaseStates(1, 3)).toEqual(['done', 'current', 'pending']);
    expect(phaseStates(0, 3)).toEqual(['current', 'pending', 'pending']);
    expect(phaseStates(2, 3)).toEqual(['done', 'done', 'current']);
  });

  it('formats budgets like the reference list', () => {
    expect(formatBudget(2_800_000)).toBe("$2'800.000");
    expect(formatBudget(1_500_000)).toBe("$1'500.000");
    expect(formatBudget(120_000)).toBe('$120.000');
    expect(formatBudget(950)).toBe('$950');
    expect(formatBudget(12_345_678)).toBe("$12'345.678");
  });

  it('formats exact amounts like the project detail', () => {
    expect(formatExact(22_000)).toBe('$22,000.00');
    expect(formatExact(120_000)).toBe('$120,000.00');
    expect(formatExact(5.5)).toBe('$5.50');
  });
});

describe('grouping of published works (SCRUM-441)', () => {
  const projects = [
    make({ workId: 'a', physicalProgress: 40, plannedAmount: '100.00' }),
    make({ workId: 'b', physicalProgress: 60, plannedAmount: '300.50' }),
    make({ workId: 'c', categoryName: 'Salud', fiscalYear: 2026 }),
    make({ workId: 'd', fiscalYear: 2025 }),
    make({ workId: 'e', categoryName: 'Educación', fiscalYear: 2025, carryover: true, remainingAmount: '70.00' }),
    make({ workId: 'f', categoryName: 'Educación', fiscalYear: 2025, carryover: true }),
    make({ workId: 'g', categoryName: 'Saneamiento', fiscalYear: 2024, carryover: true }),
  ];

  it('lists the fiscal years of current works, newest first', () => {
    expect(fiscalYears(projects)).toEqual([2026, 2025]);
    expect(fiscalYears([])).toEqual([]);
  });

  it('derives per-category count, budget and average progress from the works', () => {
    const [roads, health] = categoriesOf(projects, 2026);
    expect([roads?.id, roads?.projectCount, roads?.budget, roads?.progress]).toEqual(['Vialidad', 2, 400.5, 50]);
    expect([health?.id, health?.projectCount]).toEqual(['Salud', 1]);
    expect(categoriesOf(projects, 2023)).toEqual([]);
  });

  it('selects the works of one category and year, never carryover', () => {
    expect(projectsOfCategory(projects, 'Vialidad', 2026).map((p) => p.id)).toEqual(['a', 'b']);
    expect(projectsOfCategory(projects, 'Educación', 2025)).toEqual([]);
  });

  it('groups carryover works by category and original year', () => {
    const groups = carryoverGroups(projects);
    expect(groups.map((g) => [g.id, g.projects.length])).toEqual([['Educación|2025', 2], ['Saneamiento|2024', 1]]);
  });

  it('picks Kichwa only when it exists', () => {
    expect(pick({ es: 'Hola', ki: 'Alli' }, 'ki')).toBe('Alli');
    expect(pick({ es: 'Hola', ki: null }, 'ki')).toBe('Hola');
    expect(pick({ es: 'Hola', ki: 'Alli' }, 'es')).toBe('Hola');
  });
});
