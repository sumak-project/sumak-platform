// Citizen incident and parish operations of the BFF (contracts/graphql/incident-v1 and geo-v1).
import { log } from './log';

export const CATEGORIES = [
  'ROADS', 'WATER', 'DRAINS', 'STREET_LIGHTING', 'COMMUNITY_SPACES', 'SEWERAGE', 'WORK_COMPLAINT',
] as const;
export type Category = (typeof CATEGORIES)[number];

export const STATUSES = ['VALIDATING', 'PENDING', 'IN_REVIEW', 'ASSIGNED', 'RESOLVED', 'REJECTED'] as const;
export type IncidentStatus = (typeof STATUSES)[number];

export interface GeoInput {
  latitude: number;
  longitude: number;
  accuracyMeters: number;
}

export interface ReportIncidentInput {
  category: Category;
  summary: string;
  description: string;
  geo: GeoInput;
  clientOperationId: string;
  commandId: string;
  /** Ready uploads (at most 5, distinct); absent for a text-only report. */
  mediaIds?: string[];
}

export interface Incident {
  incidentId: string;
  category: string;
  summary: string;
  description: string;
  status: IncidentStatus;
  parishRef: string | null;
  reasonCode: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface IncidentPage {
  items: Incident[];
  nextCursor: string | null;
}

export interface Parish {
  parishRef: string;
  name: string;
}

export type IncidentErrorCode =
  | 'error_session'
  | 'error_forbidden'
  | 'error_network'
  | 'error_service_unavailable'
  | 'error_incident_invalid'
  | 'error_incident_conflict'
  | 'error_incident_not_found'
  | 'error_rate_limited'
  | 'error_upload_expired'
  | 'error_upload_rejected'
  | 'error_unexpected';

export class IncidentFailure extends Error {
  constructor(readonly code: IncidentErrorCode) {
    super(code);
  }
}

const GRAPHQL_CODES: Record<string, IncidentErrorCode> = {
  UNAUTHENTICATED: 'error_session',
  FORBIDDEN: 'error_forbidden',
  UNAVAILABLE: 'error_service_unavailable',
  DEADLINE_EXCEEDED: 'error_service_unavailable',
  VALIDATION_FAILED: 'error_incident_invalid',
  CONFLICT: 'error_incident_conflict',
  NOT_FOUND: 'error_incident_not_found',
  RATE_LIMITED: 'error_rate_limited',
};

const HTTP_CODES: Record<number, IncidentErrorCode> = {
  401: 'error_session',
  403: 'error_forbidden',
  429: 'error_rate_limited',
};

const TIMEOUT_MS = 15000;

export interface Connection {
  baseUrl: string;
  accessToken: string;
  /** Fresh id per call, sent as x-correlation-id. */
  newId: () => string;
}

async function send(connection: Connection, correlationId: string, body: string): Promise<Response> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), TIMEOUT_MS);
  try {
    return await fetch(`${connection.baseUrl}/graphql`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${connection.accessToken}`,
        'X-Correlation-Id': correlationId,
      },
      body,
      signal: controller.signal,
    });
  } catch {
    throw new IncidentFailure('error_network');
  } finally {
    clearTimeout(timer);
  }
}

export async function execute<T>(
  connection: Connection,
  operation: string,
  field: string,
  query: string,
  variables: object,
): Promise<T> {
  const correlation_id = connection.newId();
  const started = Date.now();
  log('DEBUG', { operation, correlation_id, message: 'Request started' });
  try {
    const response = await send(connection, correlation_id, JSON.stringify({ query, variables }));
    if (!response.ok) {
      const code = HTTP_CODES[response.status];
      throw new IncidentFailure(code ?? (response.status >= 500 ? 'error_network' : 'error_unexpected'));
    }
    const result = await response.json().catch(() => null);
    if (result?.errors?.length) {
      throw new IncidentFailure(GRAPHQL_CODES[result.errors[0]?.extensions?.code] ?? 'error_unexpected');
    }
    const data = result?.data?.[field];
    if (data === undefined || data === null) throw new IncidentFailure('error_unexpected');
    log('INFO', { operation, correlation_id, duration_ms: Date.now() - started, message: 'Request completed' });
    return data as T;
  } catch (failure) {
    const code = failure instanceof IncidentFailure ? failure.code : 'error_unexpected';
    log(code === 'error_unexpected' ? 'ERROR' : 'WARN', {
      operation, correlation_id, duration_ms: Date.now() - started, error_code: code, message: 'Request failed',
    });
    throw failure instanceof IncidentFailure ? failure : new IncidentFailure(code);
  }
}

const FIELDS = 'incidentId category summary description status parishRef reasonCode createdAt updatedAt';

export function reportIncident(
  connection: Connection,
  input: ReportIncidentInput,
): Promise<{ incidentId: string; status: IncidentStatus }> {
  return execute(
    connection,
    'report_incident',
    'reportIncident',
    'mutation($input: ReportIncidentInput!) { reportIncident(input: $input) { incidentId status } }',
    { input },
  );
}

export function fetchMyIncidents(connection: Connection, after: string | null): Promise<IncidentPage> {
  return execute(
    connection,
    'my_incidents',
    'myIncidents',
    `query($after: String) { myIncidents(first: 20, after: $after) { items { ${FIELDS} } nextCursor } }`,
    { after },
  );
}

export function fetchIncident(connection: Connection, incidentId: string): Promise<Incident> {
  return execute(
    connection,
    'incident',
    'incident',
    `query($id: ID!) { incident(incidentId: $id) { ${FIELDS} } }`,
    { id: incidentId },
  );
}

export function fetchParishes(connection: Connection): Promise<Parish[]> {
  return execute(connection, 'parishes', 'parishes', '{ parishes { parishRef name } }', {});
}
