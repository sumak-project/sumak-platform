// Vote content of the BFF (contracts/graphql/voting-v1.graphqls): OPEN and CLOSED processes with their enabled options.
import { execute, type Connection } from './incidents';

export interface RawProject {
  projectId: string;
  nameEs: string;
  nameKi: string | null;
  durationValue: string;
  durationUnit: 'MONTHS' | 'WEEKS';
  costUsd: string;
}

export interface RawOption {
  optionId: string;
  displayLabel: string;
  position: number;
  content: {
    labelKi: string | null;
    descriptionEs: string | null;
    descriptionKi: string | null;
    icon: string | null;
    tint: string | null;
    audioSeconds: number;
  };
  projects: RawProject[];
}

export interface RawProcess {
  processId: string;
  title: string;
  content: { titleKi: string | null; descriptionEs: string | null; descriptionKi: string | null };
  opensAt: string;
  closesAt: string;
  status: 'OPEN' | 'CLOSED' | 'DRAFT';
  options: RawOption[];
}

const QUERY = `{ votingProcesses {
  processId title opensAt closesAt status
  content { titleKi descriptionEs descriptionKi }
  options { optionId displayLabel position
    content { labelKi descriptionEs descriptionKi icon tint audioSeconds }
    projects { projectId nameEs nameKi durationValue durationUnit costUsd } }
} }`;

export function fetchVotingProcesses(connection: Connection): Promise<RawProcess[]> {
  return execute(connection, 'voting_processes', 'votingProcesses', QUERY, {});
}
