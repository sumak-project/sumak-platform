import { describe, expect, it } from 'vitest';
import { averageProgress, clampPercent, formatBudget, formatExact, phaseStates } from './trackingLogic';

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
