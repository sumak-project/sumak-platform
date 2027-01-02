import type { IconName } from '../../components/atoms/Icon';
import type { Language } from '../../i18n/translate';
import { fetchVotingProcesses, type RawOption, type RawProcess, type RawProject } from '../../api/voting';
import type { Connection } from '../../api/incidents';
import type { ProjectDuration } from './votingLogic';

export type ProgramTint = 'blue' | 'pink' | 'teal' | 'green' | 'orange' | 'purple';

/** Text typed by an administrator: Spanish always, Kichwa when provided. */
export interface Localized {
  readonly es: string;
  readonly ki: string | null;
}

export const localize = (text: Localized, language: Language): string => (language === 'ki' && text.ki ? text.ki : text.es);

export interface Project {
  readonly id: string;
  readonly name: Localized;
  readonly duration: ProjectDuration;
  readonly costUsd: number;
}

export interface Program {
  readonly id: string;
  readonly icon: IconName;
  readonly tint: ProgramTint;
  readonly title: Localized;
  readonly description: Localized;
  readonly audioSeconds: number;
  readonly projects: ReadonlyArray<Project>;
}

export interface ActiveVote {
  readonly id: string;
  readonly title: Localized;
  readonly description: Localized;
  readonly daysLeft: number;
  readonly programs: ReadonlyArray<Program>;
}

export interface HistoryEntry {
  readonly id: string;
  readonly title: Localized;
}

export interface VotingSnapshot {
  /** The newest OPEN process, or null when no vote is active. */
  readonly active: ActiveVote | null;
  readonly history: ReadonlyArray<HistoryEntry>;
}

/** Port of the vote flow. The GraphQL adapter below implements it; casting a ballot is not part of it yet. */
export interface VotingRepository {
  /** Rejects with the API failure (network, session, service) so screens can show an error state. */
  load(): Promise<VotingSnapshot>;
}

/** Icons the administrators can pick in the admin web; anything else falls back to a neutral one. */
const ICONS: ReadonlyArray<IconName> = ['car', 'pulse', 'book', 'leaf', 'shield', 'basket', 'location', 'wrench', 'megaphone', 'flame', 'chart', 'news'];
const TINTS: ReadonlyArray<ProgramTint> = ['blue', 'pink', 'teal', 'green', 'orange', 'purple'];

const DAY_MS = 86_400_000;

const mapProject = (project: RawProject): Project => ({
  id: project.projectId,
  name: { es: project.nameEs, ki: project.nameKi },
  duration: { value: Number(project.durationValue), unit: project.durationUnit === 'WEEKS' ? 'weeks' : 'months' },
  costUsd: Number(project.costUsd),
});

function mapOption(option: RawOption): Program {
  const icon = option.content.icon as IconName | null;
  const tint = option.content.tint?.toLowerCase() as ProgramTint | undefined;
  return {
    id: option.optionId,
    icon: icon && ICONS.includes(icon) ? icon : 'ballot',
    tint: tint && TINTS.includes(tint) ? tint : 'blue',
    title: { es: option.displayLabel, ki: option.content.labelKi },
    description: { es: option.content.descriptionEs ?? '', ki: option.content.descriptionKi },
    audioSeconds: option.content.audioSeconds,
    projects: option.projects.map(mapProject),
  };
}

export function toSnapshot(processes: ReadonlyArray<RawProcess>, now: Date): VotingSnapshot {
  const open = processes.find((process) => process.status === 'OPEN');
  const daysLeft = (closesAt: string) => Math.max(0, Math.ceil((Date.parse(closesAt) - now.getTime()) / DAY_MS));
  return {
    active: open
      ? {
          id: open.processId,
          title: { es: open.title, ki: open.content.titleKi },
          description: { es: open.content.descriptionEs ?? '', ki: open.content.descriptionKi },
          daysLeft: daysLeft(open.closesAt),
          programs: [...open.options].sort((a, b) => a.position - b.position).map(mapOption),
        }
      : null,
    history: processes
      .filter((process) => process.status === 'CLOSED')
      .map((process) => ({ id: process.processId, title: { es: process.title, ki: process.content.titleKi } })),
  };
}

export function createGraphqlVotingRepository(connection: Connection, now: () => Date = () => new Date()): VotingRepository {
  return { load: async () => toSnapshot(await fetchVotingProcesses(connection), now()) };
}

export const EMPTY_SNAPSHOT: VotingSnapshot = { active: null, history: [] };
