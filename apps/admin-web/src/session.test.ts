import { describe, expect, it, vi } from 'vitest';
import {
  createTelegramLink, fetchTelegramState, fetchUsers, firstNameFromToken, loadIdentity,
  registerMyDevice, revokeMyDevice, usernameFromToken,
} from './session';
import { fakeToken, mockGraphql } from './test/helpers';

const identity = { accountRef: 'ref', roles: [], effectiveActions: [], scopes: [], version: 1 };
const reply = (body: unknown, status = 200) =>
  vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify(body), { status })));

describe('loadIdentity', () => {
  it('sends the bearer token and returns the identity', async () => {
    const fetchMock = mockGraphql(() => ({ myAdminIdentity: identity }));
    await expect(loadIdentity('abc')).resolves.toEqual(identity);
    expect(fetchMock.mock.calls[0][1]?.headers).toMatchObject({ Authorization: 'Bearer abc' });
  });

  it.each([
    [{}, 401, 'error_forbidden'],
    [{}, 403, 'error_forbidden'],
    [{}, 502, 'error_network'],
    [{}, 404, 'error_unexpected'],
    [{ errors: [{}] }, 200, 'error_forbidden'],
    [{ data: {} }, 200, 'error_unexpected'],
  ])('maps %j with status %i to %s', async (body, status, code) => {
    reply(body, status);
    await expect(loadIdentity('abc')).rejects.toMatchObject({ code });
  });

  it('reports an unreachable gateway', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => { throw new TypeError('offline'); }));
    await expect(loadIdentity('abc')).rejects.toMatchObject({ code: 'error_network' });
  });
});

describe('graphql operations', () => {
  it('lists users with the status filter', async () => {
    const node = { accountRef: 'a', status: 'ACTIVE', roles: [], version: 2 };
    const fetchMock = mockGraphql(() => ({ institutionalUsers: { edges: [{ node }] } }));
    await expect(fetchUsers('t', 'ACTIVE')).resolves.toEqual([node]);
    expect(String(fetchMock.mock.calls[0][1]?.body)).toContain('"status":"ACTIVE"');
    mockGraphql(() => ({}));
    await expect(fetchUsers('t', null)).resolves.toEqual([]);
  });

  it('fails on HTTP or GraphQL errors', async () => {
    reply({}, 500);
    await expect(fetchUsers('t', null)).rejects.toThrow('graphql_status');
    reply({ errors: [{ message: 'no' }] });
    await expect(fetchUsers('t', null)).rejects.toThrow('graphql_errors');
  });

  it('reads the Telegram state and hides unknown or failed answers', async () => {
    mockGraphql(() => ({ myTelegramLink: { state: 'PENDING' } }));
    await expect(fetchTelegramState('t')).resolves.toBe('PENDING');
    mockGraphql(() => ({ myTelegramLink: { state: 'OTHER' } }));
    await expect(fetchTelegramState('t')).resolves.toBeNull();
    reply({}, 503);
    await expect(fetchTelegramState('t')).resolves.toBeNull();
  });

  it('returns a deep link or fails', async () => {
    const link = { deepLink: 'https://t.me/bot?start=x', expiresAt: '2030-01-01T00:00:00Z' };
    mockGraphql(() => ({ createTelegramLink: link }));
    await expect(createTelegramLink('t')).resolves.toEqual(link);
    mockGraphql(() => ({ createTelegramLink: null }));
    await expect(createTelegramLink('t')).rejects.toThrow('no_link');
  });

  it('registers and revokes the browser device', async () => {
    mockGraphql(() => ({ registerMyDevice: { status: 'UNCHANGED' } }));
    await expect(registerMyDevice('t', 'key', 'fcm')).resolves.toBe('UNCHANGED');
    mockGraphql(() => ({ registerMyDevice: { status: 'NO' } }));
    await expect(registerMyDevice('t', 'key', 'fcm')).rejects.toThrow('no_status');
    const fetchMock = mockGraphql(() => ({ revokeMyDevice: { status: 'REVOKED' } }));
    await revokeMyDevice('t', 'key');
    expect(String(fetchMock.mock.calls[0][1]?.body)).toContain('revokeMyDevice');
  });
});

describe('display claims', () => {
  it('reads names and tolerates malformed tokens', () => {
    expect(usernameFromToken(fakeToken({ preferred_username: 'demo' }))).toBe('demo');
    expect(usernameFromToken('garbage')).toBe('');
    expect(firstNameFromToken(fakeToken({ name: 'Ana Maria' }))).toBe('Ana');
    expect(firstNameFromToken(fakeToken({}))).toBeNull();
    expect(firstNameFromToken(fakeToken({ name: 5 }))).toBe('5');
  });
});
