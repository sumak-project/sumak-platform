import { log } from '../../api/log';
import type { TranslationKey } from '../../i18n/translate';
import { averageProgress } from './trackingLogic';

export type ProjectStatus = 'executing' | 'process';

export interface Project {
  readonly id: string;
  /** Category id, or the carryover group id. */
  readonly group: string;
  readonly tag: TranslationKey;
  readonly title: TranslationKey;
  readonly description: TranslationKey;
  readonly sector: TranslationKey;
  readonly supervisor: TranslationKey;
  readonly status: ProjectStatus;
  readonly progress: number;
  /** Share of the budget already accrued (devengado). */
  readonly accrued: number;
  readonly amount: number;
  /** Investment still to spend (used by the carryover summary). */
  readonly remaining: number;
  readonly termMonths: number;
  readonly start: string;
  readonly end: string;
  /** 0 start, 1 works, 2 delivery. */
  readonly phase: number;
}

export interface Category {
  readonly id: string;
  readonly year: number;
  readonly name: TranslationKey;
  /** Budget assigned to the whole category. */
  readonly budget: number;
}

export interface CategoryView extends Category {
  readonly projectCount: number;
  readonly progress: number;
}

export interface CarryoverGroup {
  readonly id: string;
  readonly heading: TranslationKey;
  readonly projects: ReadonlyArray<Project>;
}

/**
 * Port for project tracking. Only the in-memory mock below exists until a projects service does; a real
 * adapter replaces it without touching the screens. Synthetic content, no network call.
 */
export interface TrackingRepository {
  fiscalYears(): ReadonlyArray<number>;
  categories(year: number): ReadonlyArray<CategoryView>;
  projectsOf(categoryId: string): ReadonlyArray<Project>;
  carryover(): ReadonlyArray<CarryoverGroup>;
  getProject(id: string): Project | undefined;
}

const CATEGORIES: ReadonlyArray<Category> = [
  { id: 'roads', year: 2026, name: 'tracking_cat_roads', budget: 2_800_000 },
  { id: 'health', year: 2026, name: 'tracking_cat_health', budget: 1_500_000 },
];

const PROJECTS: ReadonlyArray<Project> = [
  {
    id: 'sucre', group: 'roads', tag: 'tracking_tag_roads', title: 'proj_sucre_title', description: 'proj_sucre_desc',
    sector: 'proj_sucre_sector', supervisor: 'tracking_supervisor_1', status: 'executing', progress: 45, accrued: 60,
    amount: 22_000, remaining: 12_000, termMonths: 3, start: '25/05/2026', end: '25/08/2026', phase: 1,
  },
  {
    id: 'bridge', group: 'roads', tag: 'tracking_tag_roads', title: 'proj_bridge_title', description: 'proj_bridge_desc',
    sector: 'proj_bridge_sector', supervisor: 'tracking_supervisor_2', status: 'executing', progress: 85, accrued: 80,
    amount: 480_000, remaining: 72_000, termMonths: 10, start: '10/02/2026', end: '10/12/2026', phase: 1,
  },
  {
    id: 'clinic', group: 'health', tag: 'tracking_tag_health', title: 'proj_clinic_title', description: 'proj_clinic_desc',
    sector: 'proj_clinic_sector', supervisor: 'tracking_supervisor_2', status: 'executing', progress: 80, accrued: 70,
    amount: 350_000, remaining: 70_000, termMonths: 8, start: '15/03/2026', end: '15/11/2026', phase: 2,
  },
  {
    id: 'labs', group: 'education', tag: 'tracking_tag_education', title: 'proj_labs_title', description: 'proj_labs_desc',
    sector: 'proj_labs_sector', supervisor: 'tracking_supervisor_1', status: 'process', progress: 50, accrued: 45,
    amount: 120_000, remaining: 70_000, termMonths: 8, start: '01/09/2025', end: '01/05/2026', phase: 1,
  },
  {
    id: 'sewer', group: 'sanitation', tag: 'tracking_tag_sanitation', title: 'proj_sewer_title', description: 'proj_sewer_desc',
    sector: 'proj_sewer_sector', supervisor: 'tracking_supervisor_2', status: 'process', progress: 80, accrued: 75,
    amount: 2_000_000, remaining: 1_630_000, termMonths: 14, start: '05/10/2025', end: '05/12/2026', phase: 1,
  },
];

const CARRYOVER_GROUPS: ReadonlyArray<{ id: string; heading: TranslationKey }> = [
  { id: 'education', heading: 'carryover_group_education' },
  { id: 'sanitation', heading: 'carryover_group_sanitation' },
];

/** Mock adapter: synthetic projects, in memory only. */
export function createInMemoryTrackingRepository(): TrackingRepository {
  const projectsOf = (group: string) => PROJECTS.filter((p) => p.group === group);
  return {
    fiscalYears: () => [2026, 2025],
    categories: (year) =>
      CATEGORIES.filter((c) => c.year === year).map((c) => {
        const projects = projectsOf(c.id);
        return { ...c, projectCount: projects.length, progress: averageProgress(projects.map((p) => p.progress)) };
      }),
    projectsOf,
    carryover: () => CARRYOVER_GROUPS.map((g) => ({ ...g, projects: projectsOf(g.id) })),
    getProject(id) {
      const found = PROJECTS.find((p) => p.id === id);
      if (!found) log('WARN', { operation: 'tracking_project', error_code: 'not_found', message: 'Mock project is unknown' });
      return found;
    },
  };
}
