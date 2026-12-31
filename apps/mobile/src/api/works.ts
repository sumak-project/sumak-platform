// Citizen read of published works through the BFF (contracts/graphql/works-v1.graphqls, publicWorks).
import { execute, type Connection } from './incidents';

/** A published work as the BFF returns it; amounts are decimal strings in USD, progress is a percent 0..100. */
export interface PublicWork {
  workId: string;
  title: string;
  titleKi: string | null;
  description: string;
  descriptionKi: string | null;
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
  status: string;
}

export interface PublicWorkPage {
  items: PublicWork[];
  nextCursor: string | null;
}

const FIELDS = `workId title titleKi description descriptionKi sectorName sectorNameKi categoryName categoryNameKi workType fiscalYear
  plannedStart plannedEnd termMonths plannedAmount remainingAmount physicalProgress financialProgress supervisorName phase carryover status`;

export function fetchPublicWorks(connection: Connection, after: string | null): Promise<PublicWorkPage> {
  return execute(
    connection,
    'public_works',
    'publicWorks',
    `query($after: String) { publicWorks(first: 50, after: $after) { items { ${FIELDS} } nextCursor } }`,
    { after },
  );
}
