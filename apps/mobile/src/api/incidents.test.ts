import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { fetchIncident, fetchMyIncidents, fetchParishes, reportIncident, type ReportIncidentInput } from './incidents';

let id = 0;
const connection = { baseUrl: 'https://api.invalid', accessToken: 'secret-token', newId: () => `id-${++id}` };
const input: ReportIncidentInput = {
  category: 'ROADS', summary: 'secret summary', description: 'secret description',
  geo: { latitude: 0.123456, longitude: -78.123456, accuracyMeters: 8 },
  clientOperationId: 'operation', commandId: 'command',
};
const reply = (body: unknown, status = 200) => {
  const fetchMock = vi.fn(async (_url: string, _init?: RequestInit) => new Response(JSON.stringify(body), { status }));
  vi.stubGlobal('fetch', fetchMock);
  return fetchMock;
};
let logged: string[] = [];

beforeEach(() => {
  logged = [];
  for (const level of ['debug', 'info', 'warn', 'error'] as const) {
    vi.spyOn(console, level).mockImplementation((line: string) => void logged.push(line));
  }
});
afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe('citizen incident operations', () => {
  it('sends the input with the bearer token and both idempotency ids, and logs no sensitive data', async () => {
    const fetchMock = reply({ data: { reportIncident: { incidentId: 'i', status: 'VALIDATING' } } });
    await expect(reportIncident(connection, input)).resolves.toEqual({ incidentId: 'i', status: 'VALIDATING' });
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('https://api.invalid/graphql');
    expect(init?.headers).toMatchObject({ Authorization: 'Bearer secret-token' });
    expect(JSON.parse(String(init?.body)).variables).toEqual({ input });
    expect(logged.length).toBeGreaterThan(0);
    expect(logged.join()).not.toMatch(/secret|78\.12|0\.1234/);
  });

  it('reads pages, one incident and parishes', async () => {
    const fetchMock = reply({ data: { myIncidents: { items: [], nextCursor: null } } });
    await expect(fetchMyIncidents(connection, 'cursor')).resolves.toEqual({ items: [], nextCursor: null });
    expect(JSON.parse(String(fetchMock.mock.calls[0][1]?.body)).variables).toEqual({ after: 'cursor' });
    reply({ data: { incident: { incidentId: 'i' } } });
    await expect(fetchIncident(connection, 'i')).resolves.toEqual({ incidentId: 'i' });
    reply({ data: { parishes: [{ parishRef: 'p', name: 'Tupigachi' }] } });
    await expect(fetchParishes(connection)).resolves.toHaveLength(1);
  });

  it.each([
    [{ data: null, errors: [{ extensions: { code: 'UNAUTHENTICATED' } }] }, 200, 'error_session'],
    [{ data: null, errors: [{ extensions: { code: 'UNAVAILABLE' } }] }, 200, 'error_service_unavailable'],
    [{ data: null, errors: [{ extensions: { code: 'CONFLICT' } }] }, 200, 'error_incident_conflict'],
    [{ data: null, errors: [{}] }, 200, 'error_unexpected'],
    [{}, 200, 'error_unexpected'],
    [{}, 401, 'error_session'],
    [{}, 503, 'error_network'],
    [{}, 404, 'error_unexpected'],
  ])('maps %j with status %i to %s', async (body, status, code) => {
    reply(body, status);
    await expect(reportIncident(connection, input)).rejects.toMatchObject({ code });
  });

  it('reports an unreachable server', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => { throw new TypeError('offline'); }));
    await expect(fetchParishes(connection)).rejects.toMatchObject({ code: 'error_network' });
  });
});

describe('reportIncident with media', () => {
  it('sends mediaIds in the input', async () => {
    const fetchMock = reply({ data: { reportIncident: { incidentId: 'i', status: 'VALIDATING' } } });
    await reportIncident(connection, { ...input, mediaIds: ['m1'] });
    expect(JSON.parse(String(fetchMock.mock.calls[0][1]?.body)).variables.input.mediaIds).toEqual(['m1']);
  });
});
