import { graphql } from '../../session';

export interface PublishedBudget {
  budgetVersionRef: string;
  year: number;
  publicationVersion: number;
  publishedAt: string;
  totalCodified: string;
  totalCommitted: string;
  totalAccrued: string;
  lineCount: number;
}

/** First page of published budget versions, newest first. Throws on failure. */
export async function fetchPublishedBudgets(accessToken: string): Promise<PublishedBudget[]> {
  const data = await graphql(
    accessToken,
    `query($first: Int!) {
      publishedBudgets(first: $first) {
        items { budgetVersionRef year publicationVersion publishedAt totalCodified totalCommitted totalAccrued lineCount }
      }
    }`,
    { first: 50 },
  );
  return data?.publishedBudgets?.items ?? [];
}

/** Opens a fiscal year in DRAFT; commandId is a fresh UUID per submission (budget-svc deduplicates it). */
export async function createFiscalYear(accessToken: string, year: number): Promise<void> {
  const data = await graphql(
    accessToken,
    'mutation($input: CreateFiscalYearInput!) { createFiscalYear(input: $input) { resourceRef version } }',
    { input: { year, commandId: crypto.randomUUID() } },
  );
  if (typeof data?.createFiscalYear?.resourceRef !== 'string') throw new Error('no_resource');
}
