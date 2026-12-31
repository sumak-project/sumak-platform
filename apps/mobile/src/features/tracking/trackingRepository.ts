import { fetchPublicWorks, type PublicWork } from '../../api/works';
import type { Connection } from '../../api/incidents';
import { log } from '../../api/log';

/** Text entered by the administrators in Spanish and, optionally, Kichwa; the app falls back to Spanish. */
export interface Localized {
  readonly es: string;
  readonly ki: string | null;
}

export type ProjectStatus = 'executing' | 'process';

export interface Project {
  readonly id: string;
  /** Category id: the Spanish category name. */
  readonly group: string;
  readonly tag: Localized;
  readonly title: Localized;
  readonly description: Localized;
  readonly sector: Localized;
  readonly supervisor: string;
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
  readonly year: number;
  readonly carryover: boolean;
}

export interface CategoryView {
  readonly id: string;
  readonly year: number;
  readonly name: Localized;
  /** Sum of the planned amounts of the category's works: the per-category budget (budget-svc) is not available yet. */
  readonly budget: number;
  readonly projectCount: number;
  readonly progress: number;
}

export interface CarryoverGroup {
  readonly id: string;
  readonly name: Localized;
  readonly year: number;
  readonly projects: ReadonlyArray<Project>;
}

/** Port for project tracking; the GraphQL adapter below reads what the administrators published. */
export interface TrackingRepository {
  loadProjects(): Promise<ReadonlyArray<Project>>;
}

const MAX_PAGES = 20;

/** yyyy-MM-dd to dd/MM/yyyy as the reference shows dates; anything else is kept as received. */
export function formatIsoDate(iso: string): string {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(iso);
  return match ? `${match[3]}/${match[2]}/${match[1]}` : iso;
}

const localized = (es: string, ki: string | null): Localized => ({ es, ki: ki && ki.trim() ? ki : null });

export function toProject(work: PublicWork): Project {
  return {
    id: work.workId,
    group: work.categoryName,
    tag: localized(work.categoryName, work.categoryNameKi),
    title: localized(work.title, work.titleKi),
    description: localized(work.description, work.descriptionKi),
    sector: localized(work.sectorName, work.sectorNameKi),
    supervisor: work.supervisorName,
    status: work.status === 'IN_PROGRESS' ? 'executing' : 'process',
    progress: work.physicalProgress,
    accrued: work.financialProgress,
    amount: Number(work.plannedAmount),
    remaining: Number(work.remainingAmount),
    termMonths: work.termMonths,
    start: formatIsoDate(work.plannedStart),
    end: formatIsoDate(work.plannedEnd),
    phase: work.phase,
    year: work.fiscalYear,
    carryover: work.carryover,
  };
}

/** GraphQL adapter: follows the cursor until the last page. */
export function createGraphqlTrackingRepository(connection: Connection): TrackingRepository {
  return {
    async loadProjects() {
      const projects: Project[] = [];
      let cursor: string | null = null;
      for (let page = 0; page < MAX_PAGES; page += 1) {
        const result = await fetchPublicWorks(connection, cursor);
        projects.push(...result.items.map(toProject));
        cursor = result.nextCursor;
        if (!cursor) return projects;
      }
      log('WARN', { operation: 'tracking_load', error_code: 'page_cap', message: 'Works list truncated at the page cap' });
      return projects;
    },
  };
}
