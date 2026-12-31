/** Pure tracking logic: progress, phase state and money formatting. No React, no I/O. */

export type PhaseState = 'done' | 'current' | 'pending';

export const clampPercent = (value: number): number => Math.min(100, Math.max(0, Math.round(value)));

/** Rounded mean of the given percentages; an empty list is 0. */
export function averageProgress(values: ReadonlyArray<number>): number {
  if (values.length === 0) return 0;
  return clampPercent(values.reduce((sum, v) => sum + clampPercent(v), 0) / values.length);
}

/** Stepper state per phase: before the current one is done, after it pending. */
export function phaseStates(current: number, count: number): PhaseState[] {
  return Array.from({ length: count }, (_, i) => (i < current ? 'done' : i === current ? 'current' : 'pending'));
}

const group3 = (n: number): string => String(n).padStart(3, '0');

/** Budget as in the reference list: $2'800.000, $120.000, $950. */
export function formatBudget(amount: number): string {
  const n = Math.max(0, Math.round(amount));
  if (n >= 1_000_000) return `$${Math.floor(n / 1_000_000)}'${group3(Math.floor((n % 1_000_000) / 1000))}.${group3(n % 1000)}`;
  if (n >= 1000) return `$${Math.floor(n / 1000)}.${group3(n % 1000)}`;
  return `$${n}`;
}

/** Exact amount as in the project detail: $22,000.00. */
export function formatExact(amount: number): string {
  const [whole, cents] = Math.max(0, amount).toFixed(2).split('.');
  return `$${whole.replace(/\B(?=(\d{3})+(?!\d))/g, ',')}.${cents}`;
}
