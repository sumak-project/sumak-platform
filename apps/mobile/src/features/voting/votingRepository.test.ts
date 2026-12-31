import { afterEach, describe, expect, it, vi } from 'vitest';
import type { Connection } from '../../api/incidents';
import type { RawProcess } from '../../api/voting';
import { createGraphqlVotingRepository, localize, toSnapshot } from './votingRepository';

const NOW = new Date('2027-01-01T00:00:00Z');

const process = (over: Partial<RawProcess> = {}): RawProcess => ({
  processId: 'p1',
  title: 'Presupuesto Participativo 2027',
  content: { titleKi: '2027 Watapa Kullki', descriptionEs: 'Priorice', descriptionKi: null },
  opensAt: '2026-12-01T00:00:00Z',
  closesAt: '2027-01-10T23:59:59Z',
  status: 'OPEN',
  options: [
    {
      optionId: 'o2', displayLabel: 'Salud', position: 1,
      content: { labelKi: null, descriptionEs: 'Centros', descriptionKi: null, icon: 'pulse', tint: 'PINK', audioSeconds: 130 },
      projects: [{ projectId: 'j1', nameEs: 'Subcentro', nameKi: null, durationValue: '1.5', durationUnit: 'MONTHS', costUsd: '75000.00' }],
    },
    {
      optionId: 'o1', displayLabel: 'Vialidad', position: 0,
      content: { labelKi: 'Ñan', descriptionEs: null, descriptionKi: null, icon: 'unknown', tint: null, audioSeconds: 0 },
      projects: [{ projectId: 'j2', nameEs: 'Puente', nameKi: 'Chaka', durationValue: '3.0', durationUnit: 'WEEKS', costUsd: '40000.00' }],
    },
  ],
  ...over,
});

describe('toSnapshot (SCRUM-439)', () => {
  it('maps the open process with programs in admin order, days left and numeric project values', () => {
    const { active } = toSnapshot([process()], NOW);
    expect(active?.id).toBe('p1');
    expect(active?.daysLeft).toBe(10);
    expect(active?.programs.map((p) => p.id)).toEqual(['o1', 'o2']);
    expect(active?.programs[1]).toMatchObject({ icon: 'pulse', tint: 'pink', audioSeconds: 130 });
    expect(active?.programs[1].projects[0]).toMatchObject({ duration: { value: 1.5, unit: 'months' }, costUsd: 75000 });
    expect(active?.programs[0].projects[0].duration).toEqual({ value: 3, unit: 'weeks' });
  });

  it('falls back to a neutral icon and the blue tint for unknown values', () => {
    const first = toSnapshot([process()], NOW).active?.programs[0];
    expect(first).toMatchObject({ icon: 'ballot', tint: 'blue' });
  });

  it('has no active vote without an OPEN process and lists CLOSED ones as history', () => {
    const snapshot = toSnapshot([process({ status: 'CLOSED', processId: 'old', title: 'Presupuesto 2025' })], NOW);
    expect(snapshot.active).toBeNull();
    expect(snapshot.history).toEqual([{ id: 'old', title: { es: 'Presupuesto 2025', ki: '2027 Watapa Kullki' } }]);
  });

  it('never reports negative days left', () => {
    expect(toSnapshot([process({ closesAt: '2026-12-01T00:00:00Z' })], NOW).active?.daysLeft).toBe(0);
  });
});

describe('localize', () => {
  it('uses Kichwa only when selected and provided, otherwise Spanish', () => {
    expect(localize({ es: 'Hola', ki: 'Alli' }, 'ki')).toBe('Alli');
    expect(localize({ es: 'Hola', ki: null }, 'ki')).toBe('Hola');
    expect(localize({ es: 'Hola', ki: 'Alli' }, 'es')).toBe('Hola');
  });
});

describe('GraphQL voting repository', () => {
  afterEach(() => {
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });
  const connection: Connection = { baseUrl: 'https://api.test', accessToken: 'jwt', newId: () => 'cid' };

  it('queries votingProcesses with the bearer token and maps the answer', async () => {
    const fetchMock = vi.fn(async (_url: string, _init?: RequestInit) =>
      new Response(JSON.stringify({ data: { votingProcesses: [process()] } }), { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);
    const snapshot = await createGraphqlVotingRepository(connection, () => NOW).load();
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('https://api.test/graphql');
    expect((init?.headers as Record<string, string>).Authorization).toBe('Bearer jwt');
    expect(JSON.parse(String(init?.body)).query).toContain('votingProcesses');
    expect(snapshot.active?.programs).toHaveLength(2);
  });

  it('returns an empty snapshot for an empty list', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({ data: { votingProcesses: [] } }), { status: 200 })));
    expect(await createGraphqlVotingRepository(connection, () => NOW).load()).toEqual({ active: null, history: [] });
  });

  it('rejects when the service fails so the screens can show the error state', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => undefined);
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
    vi.stubGlobal('fetch', vi.fn(async () => new Response('x', { status: 503 })));
    await expect(createGraphqlVotingRepository(connection, () => NOW).load()).rejects.toBeTruthy();
  });
});
