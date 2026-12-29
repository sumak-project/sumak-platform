import { graphql } from '../../session';

export interface PublishedWork {
  workId: string;
  title: string;
  parishRef: string;
  publicationVersion: number;
  publishedAt: string;
  incidentRef: string | null;
}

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
        items { workId title parishRef publicationVersion publishedAt incidentRef }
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
