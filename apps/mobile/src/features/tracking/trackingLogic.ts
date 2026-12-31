import type { CarryoverGroup, CategoryView, Localized, Project } from './trackingRepository';

/** Pure tracking logic: progress, phase state, money formatting and grouping of works. No React, no I/O. */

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

/** Spanish text unless the user's language is Kichwa and the administrators entered a Kichwa text. */
export function pick(text: Localized, language: 'es' | 'ki'): string {
  return language === 'ki' && text.ki ? text.ki : text.es;
}

/** Fiscal years that have current (non carryover) works, newest first. */
export function fiscalYears(projects: ReadonlyArray<Project>): number[] {
  return [...new Set(projects.filter((p) => !p.carryover).map((p) => p.year))].sort((a, b) => b - a);
}

/** One card per category of the year; the budget is the sum of the works' amounts. */
export function categoriesOf(projects: ReadonlyArray<Project>, year: number): CategoryView[] {
  const byCategory = new Map<string, Project[]>();
  for (const project of projects.filter((p) => !p.carryover && p.year === year)) {
    byCategory.set(project.group, [...(byCategory.get(project.group) ?? []), project]);
  }
  return [...byCategory.entries()].map(([id, group]) => ({
    id,
    year,
    name: group[0]!.tag,
    budget: group.reduce((sum, p) => sum + p.amount, 0),
    projectCount: group.length,
    progress: averageProgress(group.map((p) => p.progress)),
  }));
}

export const projectsOfCategory = (projects: ReadonlyArray<Project>, categoryId: string, year: number): Project[] =>
  projects.filter((p) => !p.carryover && p.year === year && p.group === categoryId);

/** Carryover works grouped by category and original fiscal year. */
export function carryoverGroups(projects: ReadonlyArray<Project>): CarryoverGroup[] {
  const groups = new Map<string, CarryoverGroup>();
  for (const project of projects.filter((p) => p.carryover)) {
    const id = `${project.group}|${project.year}`;
    const found = groups.get(id);
    groups.set(id, found ? { ...found, projects: [...found.projects, project] } : { id, name: project.tag, year: project.year, projects: [project] });
  }
  return [...groups.values()];
}
