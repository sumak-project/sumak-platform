import type { IconName } from '../../components/atoms/Icon';
import { log } from '../../api/log';
import type { TranslationKey } from '../../i18n/translate';
import { canSubmit, type ProjectDuration } from './votingLogic';

export type ProgramTint = 'blue' | 'pink' | 'teal' | 'green' | 'orange' | 'purple';

export interface Project {
  readonly id: string;
  readonly name: TranslationKey;
  readonly duration: ProjectDuration;
  readonly costUsd: number;
}

export interface Program {
  readonly id: string;
  readonly icon: IconName;
  readonly tint: ProgramTint;
  readonly title: TranslationKey;
  readonly description: TranslationKey;
  readonly audioSeconds: number;
  readonly projects: ReadonlyArray<Project>;
}

export interface ActiveVote {
  readonly id: string;
  readonly title: TranslationKey;
  readonly description: TranslationKey;
  readonly daysLeft: number;
}

export interface HistoryEntry {
  readonly id: string;
  readonly title: TranslationKey;
}

/**
 * Port for the vote flow. Today only the in-memory mock below exists: a real adapter (gRPC/GraphQL to the
 * voting services) replaces it later without touching the screens. Nothing here is a real vote.
 */
export interface VotingRepository {
  listPrograms(): ReadonlyArray<Program>;
  getProgram(id: string): Program | undefined;
  getActiveVote(): ActiveVote;
  listHistory(): ReadonlyArray<HistoryEntry>;
  hasVoted(): boolean;
  /** Throws on an invalid or repeated submission. */
  submitVote(picks: readonly string[]): void;
}

const months = (value: number): ProjectDuration => ({ value, unit: 'months' });
const weeks = (value: number): ProjectDuration => ({ value, unit: 'weeks' });

const PROGRAMS: ReadonlyArray<Program> = [
  {
    id: 'roads', icon: 'car', tint: 'blue', title: 'prog_roads_title', description: 'prog_roads_desc', audioSeconds: 105,
    projects: [
      { id: 'roads-1', name: 'proj_roads_1', duration: months(2), costUsd: 120000 },
      { id: 'roads-2', name: 'proj_roads_2', duration: months(1.5), costUsd: 85000 },
      { id: 'roads-3', name: 'proj_roads_3', duration: months(6), costUsd: 350000 },
      { id: 'roads-4', name: 'proj_roads_4', duration: weeks(3), costUsd: 40000 },
    ],
  },
  {
    id: 'health', icon: 'pulse', tint: 'pink', title: 'prog_health_title', description: 'prog_health_desc', audioSeconds: 130,
    projects: [
      { id: 'health-1', name: 'proj_health_1', duration: months(4), costUsd: 250000 },
      { id: 'health-2', name: 'proj_health_2', duration: months(1), costUsd: 75000 },
      { id: 'health-3', name: 'proj_health_3', duration: months(12), costUsd: 60000 },
    ],
  },
  {
    id: 'education', icon: 'book', tint: 'teal', title: 'prog_education_title', description: 'prog_education_desc', audioSeconds: 120,
    projects: [
      { id: 'education-1', name: 'proj_education_1', duration: months(4), costUsd: 90000 },
      { id: 'education-2', name: 'proj_education_2', duration: months(12), costUsd: 45000 },
    ],
  },
  {
    id: 'environment', icon: 'leaf', tint: 'green', title: 'prog_environment_title', description: 'prog_environment_desc', audioSeconds: 115,
    projects: [
      { id: 'environment-1', name: 'proj_environment_1', duration: months(6), costUsd: 55000 },
      { id: 'environment-2', name: 'proj_environment_2', duration: months(5), costUsd: 130000 },
    ],
  },
  {
    id: 'security', icon: 'shield', tint: 'orange', title: 'prog_security_title', description: 'prog_security_desc', audioSeconds: 110,
    projects: [
      { id: 'security-1', name: 'proj_security_1', duration: months(2), costUsd: 30000 },
      { id: 'security-2', name: 'proj_security_2', duration: months(3), costUsd: 95000 },
    ],
  },
  {
    id: 'production', icon: 'basket', tint: 'purple', title: 'prog_production_title', description: 'prog_production_desc', audioSeconds: 125,
    projects: [
      { id: 'production-1', name: 'proj_production_1', duration: months(1), costUsd: 20000 },
      { id: 'production-2', name: 'proj_production_2', duration: months(3), costUsd: 35000 },
    ],
  },
];

const ACTIVE_VOTE: ActiveVote = { id: 'pb-2027', title: 'home_vote_title', description: 'home_vote_desc', daysLeft: 10 };

const HISTORY: ReadonlyArray<HistoryEntry> = [
  { id: 'pb-2025', title: 'votes_history_2025' },
  { id: 'pb-2024', title: 'votes_history_2024' },
];

/** Mock adapter: synthetic data, state kept in memory for the lifetime of the instance. */
export function createInMemoryVotingRepository(): VotingRepository {
  let voted = false;
  return {
    listPrograms: () => PROGRAMS,
    getProgram: (id) => PROGRAMS.find((program) => program.id === id),
    getActiveVote: () => ACTIVE_VOTE,
    listHistory: () => HISTORY,
    hasVoted: () => voted,
    submitVote(picks) {
      const known = picks.every((id) => PROGRAMS.some((program) => program.id === id));
      if (voted || !canSubmit(picks) || !known || new Set(picks).size !== picks.length) {
        log('WARN', { operation: 'vote_submit', error_code: voted ? 'already_voted' : 'invalid_picks', message: 'Mock vote rejected' });
        throw new Error('invalid vote submission');
      }
      voted = true;
      log('INFO', { operation: 'vote_submit', message: 'Mock vote recorded in memory' });
    },
  };
}
