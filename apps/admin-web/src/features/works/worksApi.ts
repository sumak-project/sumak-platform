import { graphql, GraphqlFailure } from '../../session';

/** A work as the BFF exposes it (contracts/graphql/works-v1.graphqls); amounts are decimal strings in USD. */
export interface WorkCard {
  workId: string;
  title: string;
  titleKi: string | null;
  description: string;
  descriptionKi: string | null;
  parishRef: string;
  programRef: string;
  budgetLineRef: string;
  publicationVersion: number;
  publishedAt: string;
  incidentRef: string | null;
  version: number;
  status: string;
  cup: string;
  sectorName: string;
  sectorNameKi: string | null;
  categoryName: string;
  categoryNameKi: string | null;
  workType: string;
  fiscalYear: number;
  plannedStart: string;
  plannedEnd: string;
  termMonths: number;
  plannedAmount: string;
  remainingAmount: string;
  physicalProgress: number;
  financialProgress: number;
  supervisorName: string;
  phase: number;
  carryover: boolean;
}

/** Kept for callers that only need the list columns. */
export type PublishedWork = WorkCard;

export interface WorkInput {
  title: string;
  titleKi: string | null;
  description: string;
  descriptionKi: string | null;
  cup: string;
  parishRef: string;
  programRef: string;
  budgetLineRef: string;
  sectorRef: string | null;
  sectorName: string;
  sectorNameKi: string | null;
  categoryName: string;
  categoryNameKi: string | null;
  workType: string;
  fiscalYear: number;
  plannedStart: string;
  plannedEnd: string;
  plannedAmount: string;
  supervisorName: string;
  phase: number;
  carryover: boolean;
}

export interface ProgressInput {
  physicalProgress: number;
  financialProgress: number;
  phase: number;
}

/** Result of a write: the new optimistic version to send with the next command. */
export interface WorkChange {
  workId: string;
  version: number;
}

const FIELDS = `workId title titleKi description descriptionKi parishRef programRef budgetLineRef publicationVersion publishedAt incidentRef
  version status cup sectorName sectorNameKi categoryName categoryNameKi workType fiscalYear plannedStart plannedEnd termMonths
  plannedAmount remainingAmount physicalProgress financialProgress supervisorName phase carryover`;

export interface VoucherInput {
  certificateRef: string;
  workId: string;
  lineRef: string;
  /** Idempotency key of the claim; the caller keeps it stable while the same claim is retried. */
  requestRef: string;
  claimedAmount: string;
}

/** First page of published works, newest first. Throws on failure. */
export async function fetchWorks(accessToken: string): Promise<PublishedWork[]> {
  const data = await graphql(
    accessToken,
    `query($first: Int!) {
      works(first: $first) {
        items { ${FIELDS} }
      }
    }`,
    { first: 50 },
  );
  return data?.works?.items ?? [];
}

/** Registers a payment voucher; works-svc deduplicates by requestRef. Returns the voucher state. */
export async function registerPaymentVoucher(accessToken: string, input: VoucherInput): Promise<string> {
  const data = await graphql(
    accessToken,
    'mutation($input: RegisterPaymentVoucherInput!) { registerPaymentVoucher(input: $input) { state version } }',
    { input },
  );
  if (typeof data?.registerPaymentVoucher?.state !== 'string') throw new Error('no_voucher');
  return data.registerPaymentVoucher.state;
}

/** True when the backend refused the write because the work changed since it was loaded (stale expectedVersion). */
export const isVersionConflict = (failure: unknown): boolean => failure instanceof GraphqlFailure && failure.code === 'CONFLICT';

async function change(accessToken: string, field: string, mutation: string, input: object): Promise<WorkChange> {
  const data = await graphql(accessToken, mutation, { input });
  const result = data?.[field];
  if (typeof result?.workId !== 'string' || typeof result?.version !== 'number') throw new Error('no_work_change');
  return { workId: result.workId, version: result.version };
}

/** Creates a DRAFT work; idempotent by commandId, which the caller keeps stable while the same save is retried. */
export const createWork = (accessToken: string, commandId: string, work: WorkInput) =>
  change(accessToken, 'createWork', 'mutation($input: CreateWorkInput!) { createWork(input: $input) { workId version } }', { commandId, work });

export const updateWork = (accessToken: string, workId: string, expectedVersion: number, commandId: string, work: WorkInput) =>
  change(accessToken, 'updateWork', 'mutation($input: UpdateWorkInput!) { updateWork(input: $input) { workId version } }', {
    workId, expectedVersion, commandId, work,
  });

export const updateWorkProgress = (accessToken: string, workId: string, expectedVersion: number, commandId: string, progress: ProgressInput) =>
  change(accessToken, 'updateWorkProgress', 'mutation($input: UpdateWorkProgressInput!) { updateWorkProgress(input: $input) { workId version } }', {
    workId, expectedVersion, commandId, ...progress,
  });

/** Makes a DRAFT work visible to citizens. */
export const publishWork = (accessToken: string, workId: string, expectedVersion: number, commandId: string) =>
  change(accessToken, 'publishWork', 'mutation($input: PublishWorkInput!) { publishWork(input: $input) { workId version } }', {
    workId, expectedVersion, commandId,
  });

export interface ParishOption { parishRef: string; code: string; name: string }

/** Active parishes (geo-v1 `parishes`) for the works form dropdown. Throws on failure. */
export async function fetchParishes(accessToken: string): Promise<ParishOption[]> {
  const data = await graphql(accessToken, 'query { parishes { parishRef code name } }');
  if (!Array.isArray(data?.parishes)) throw new Error('no_parishes');
  return data.parishes;
}
