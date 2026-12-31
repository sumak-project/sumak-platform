import { graphql } from '../../session';

export type ProcessStatus = 'DRAFT' | 'OPEN' | 'CLOSED';
export type Tint = 'BLUE' | 'PINK' | 'TEAL' | 'GREEN' | 'ORANGE' | 'PURPLE';
export type DurationUnit = 'MONTHS' | 'WEEKS';

export interface VotingProject {
  nameEs: string;
  nameKi: string | null;
  durationValue: string;
  durationUnit: DurationUnit;
  costUsd: string;
}

export interface VotingOption {
  optionId: string;
  programRef: string;
  parishRef: string | null;
  displayLabel: string;
  enabled: boolean;
  position: number;
  content: {
    labelKi: string | null;
    descriptionEs: string | null;
    descriptionKi: string | null;
    icon: string | null;
    tint: Tint | null;
    audioSeconds: number;
  };
  projects: VotingProject[];
}

export interface VotingProcess {
  processId: string;
  title: string;
  content: { titleKi: string | null; descriptionEs: string | null; descriptionKi: string | null };
  opensAt: string;
  closesAt: string;
  status: ProcessStatus;
  rowVersion: number;
  options: VotingOption[];
}

export type VotingProcessSummary = Pick<VotingProcess, 'processId' | 'title' | 'opensAt' | 'closesAt' | 'status' | 'rowVersion'>;

const SUMMARY = 'processId title opensAt closesAt status rowVersion';
const FULL = `${SUMMARY}
  content { titleKi descriptionEs descriptionKi }
  options { optionId programRef parishRef displayLabel enabled position
    content { labelKi descriptionEs descriptionKi icon tint audioSeconds }
    projects { nameEs nameKi durationValue durationUnit costUsd } }`;

/** DRAFT, OPEN and CLOSED processes: without a status the backend answers only OPEN and CLOSED. */
export async function fetchProcesses(accessToken: string): Promise<VotingProcessSummary[]> {
  const query = `query($status: VotingProcessStatus) { votingProcesses(status: $status) { ${SUMMARY} } }`;
  const [drafts, others] = await Promise.all([
    graphql(accessToken, query, { status: 'DRAFT' }),
    graphql(accessToken, query, {}),
  ]);
  return [...(drafts?.votingProcesses ?? []), ...(others?.votingProcesses ?? [])];
}

export async function fetchProcess(accessToken: string, id: string): Promise<VotingProcess> {
  const data = await graphql(accessToken, `query($id: ID!) { votingProcess(id: $id) { ${FULL} } }`, { id });
  if (!data?.votingProcess) throw new Error('no_process');
  return data.votingProcess;
}

export interface ProjectInput {
  nameEs: string;
  nameKi: string | null;
  durationValue: string;
  durationUnit: DurationUnit;
  costUsd: string;
}

export interface OptionContentInput {
  labelKi: string | null;
  descriptionEs: string | null;
  descriptionKi: string | null;
  icon: string | null;
  tint: Tint | null;
  audioSeconds: number;
}

export interface ProcessContentInput {
  titleKi: string | null;
  descriptionEs: string | null;
  descriptionKi: string | null;
}

export interface OptionInput {
  programRef: string;
  parishRef: string | null;
  displayLabel: string;
  content: OptionContentInput;
  position: number;
  projects: ProjectInput[];
}

export interface Command { processId: string; rowVersion: number; status: ProcessStatus }

const COMMAND = 'processId status rowVersion';

export async function createProcess(
  accessToken: string,
  input: {
    title: string;
    opensAt: string;
    closesAt: string;
    ruleRef: string;
    protocolVersion: string;
    content: ProcessContentInput;
    options: OptionInput[];
  },
): Promise<Command> {
  const data = await graphql(
    accessToken,
    `mutation($input: CreateVotingProcessInput!) { createVotingProcess(input: $input) { ${COMMAND} } }`,
    { input: { commandId: crypto.randomUUID(), ...input } },
  );
  return data.createVotingProcess;
}

export async function updateProcess(
  accessToken: string,
  input: { processId: string; expectedVersion: number; title: string; opensAt: string; closesAt: string; content: ProcessContentInput },
): Promise<Command> {
  const data = await graphql(
    accessToken,
    `mutation($input: UpdateVotingProcessInput!) { updateVotingProcess(input: $input) { ${COMMAND} } }`,
    { input: { commandId: crypto.randomUUID(), ...input } },
  );
  return data.updateVotingProcess;
}

export async function addOption(
  accessToken: string,
  input: { processId: string; expectedVersion: number; option: OptionInput },
): Promise<Command> {
  const data = await graphql(
    accessToken,
    `mutation($input: AddVotingOptionInput!) { addVotingOption(input: $input) { ${COMMAND} } }`,
    { input: { commandId: crypto.randomUUID(), ...input } },
  );
  return data.addVotingOption;
}

export async function updateOption(
  accessToken: string,
  input: {
    processId: string;
    optionId: string;
    expectedVersion: number;
    parishRef: string | null;
    displayLabel: string;
    enabled: boolean;
    position: number;
    content: OptionContentInput;
    projects: ProjectInput[];
  },
): Promise<Command> {
  const data = await graphql(
    accessToken,
    `mutation($input: UpdateVotingOptionInput!) { updateVotingOption(input: $input) { ${COMMAND} } }`,
    { input: { commandId: crypto.randomUUID(), ...input } },
  );
  return data.updateVotingOption;
}

export async function openProcess(accessToken: string, processId: string, expectedVersion: number): Promise<Command> {
  const data = await graphql(
    accessToken,
    `mutation($input: VotingProcessCommandInput!) { openVotingProcess(input: $input) { ${COMMAND} } }`,
    { input: { commandId: crypto.randomUUID(), processId, expectedVersion } },
  );
  return data.openVotingProcess;
}

export async function closeProcess(accessToken: string, processId: string, expectedVersion: number): Promise<Command> {
  const data = await graphql(
    accessToken,
    `mutation($input: VotingProcessCommandInput!) { closeVotingProcess(input: $input) { ${COMMAND} } }`,
    { input: { commandId: crypto.randomUUID(), processId, expectedVersion } },
  );
  return data.closeVotingProcess;
}
