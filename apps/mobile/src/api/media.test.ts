import { IncidentFailure } from './incidents';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  confirmMediaUpload, createUploadIntent, refreshUploadIntent, uploadBytes, uploadWithRefresh, type UploadIntent,
} from './media';

let id = 0;
const connection = { baseUrl: 'https://api.invalid', accessToken: 'secret-token', newId: () => `id-${++id}` };
const intent: UploadIntent = {
  mediaId: 'm', intentId: 'i', uploadTarget: 'https://bucket.invalid/secret-target?sig=abc',
  expiresAt: '2099-01-01T00:00:00Z', headers: [{ name: 'Content-Type', value: 'image/jpeg' }, { name: 'x-amz-checksum-sha256', value: 'secret-hash' }],
};
let logged: string[] = [];
const graphql = (data: unknown, status = 200) => {
  const fetchMock = vi.fn(async (_u: string, _i?: RequestInit) => new Response(JSON.stringify(data), { status }));
  vi.stubGlobal('fetch', fetchMock);
  return fetchMock;
};

beforeEach(() => {
  logged = [];
  for (const level of ['debug', 'info', 'warn', 'error', 'log'] as const) {
    vi.spyOn(console, level).mockImplementation((line: string) => void logged.push(String(line)));
  }
});
afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe('media GraphQL operations', () => {
  it('creates an intent with bearer, correlation id and the INCIDENT kind', async () => {
    const fetchMock = graphql({ data: { createUploadIntent: intent } });
    await expect(createUploadIntent(connection, { contentType: 'image/jpeg', sizeBytes: 10, sha256: 'a'.repeat(64), commandId: 'c1' }))
      .resolves.toEqual(intent);
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('https://api.invalid/graphql');
    expect(init?.headers).toMatchObject({ Authorization: 'Bearer secret-token' });
    expect((init?.headers as Record<string, string>)['X-Correlation-Id']).toBeTruthy();
    expect(JSON.parse(String(init?.body)).variables.input).toEqual({
      resourceKind: 'INCIDENT', contentType: 'image/jpeg', sizeBytes: 10, sha256: 'a'.repeat(64), commandId: 'c1',
    });
    expect(logged.join()).not.toMatch(/secret|bucket|aaaa/);
  });

  it('confirms and refreshes', async () => {
    const fetchMock = graphql({ data: { confirmMediaUpload: { mediaId: 'm', status: 'QUARANTINED', reasonCode: null } } });
    await expect(confirmMediaUpload(connection, { intentId: 'i', sha256: 'b'.repeat(64), commandId: 'c2' }))
      .resolves.toMatchObject({ status: 'QUARANTINED' });
    expect(JSON.parse(String(fetchMock.mock.calls[0][1]?.body)).variables.input).toEqual({ intentId: 'i', sha256: 'b'.repeat(64), commandId: 'c2' });
    const refresh = graphql({ data: { refreshUploadIntent: intent } });
    await expect(refreshUploadIntent(connection, 'i')).resolves.toEqual(intent);
    expect(JSON.parse(String(refresh.mock.calls[0][1]?.body)).variables).toEqual({ intentId: 'i' });
  });

  it.each([
    [{ data: null, errors: [{ extensions: { code: 'VALIDATION_FAILED' } }] }, 200, 'error_incident_invalid'],
    [{ data: null, errors: [{ extensions: { code: 'UNAUTHENTICATED' } }] }, 200, 'error_session'],
    [{ data: null, errors: [{ extensions: { code: 'RATE_LIMITED' } }] }, 200, 'error_rate_limited'],
    [{}, 503, 'error_network'],
    [{}, 401, 'error_session'],
  ])('maps %j (%i) to %s', async (body, status, code) => {
    graphql(body, status);
    await expect(refreshUploadIntent(connection, 'i')).rejects.toMatchObject({ code });
  });
});

describe('uploadBytes', () => {
  const bytes = new Uint8Array([1, 2]).buffer;
  const put = (status = 200) => {
    const fetchMock = vi.fn(async (_u: string, _i?: RequestInit) => new Response(null, { status }));
    vi.stubGlobal('fetch', fetchMock);
    return fetchMock;
  };

  it('PUTs the bytes with exactly the returned headers and a timeout signal', async () => {
    const fetchMock = put();
    await uploadBytes(intent.uploadTarget, intent.headers, bytes);
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe(intent.uploadTarget);
    expect(init?.method).toBe('PUT');
    expect(init?.headers).toEqual({ 'Content-Type': 'image/jpeg', 'x-amz-checksum-sha256': 'secret-hash' });
    expect(init?.body).toBe(bytes);
    expect(init?.signal).toBeInstanceOf(AbortSignal);
    expect(logged.join()).not.toMatch(/secret|bucket|sig=/);
  });

  it.each([[403, 'error_upload_expired'], [400, 'error_upload_rejected'], [503, 'error_service_unavailable']])(
    'maps status %i to %s', async (status, code) => {
      put(status);
      await expect(uploadBytes(intent.uploadTarget, intent.headers, bytes)).rejects.toMatchObject({ code });
    });

  it('maps a network error', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => { throw new TypeError('offline'); }));
    await expect(uploadBytes(intent.uploadTarget, intent.headers, bytes)).rejects.toMatchObject({ code: 'error_network' });
  });
});

describe('uploadWithRefresh', () => {
  const bytes = new ArrayBuffer(2);
  it('refreshes once when the intent already expired, then uploads', async () => {
    const upload = vi.fn(async () => undefined);
    const refresh = vi.fn(async () => ({ ...intent, uploadTarget: 'https://new.invalid/x' }));
    const expired = { ...intent, expiresAt: '2000-01-01T00:00:00Z' };
    await uploadWithRefresh(expired, bytes, { upload, refresh, now: () => Date.now() });
    expect(refresh).toHaveBeenCalledTimes(1);
    expect(upload).toHaveBeenCalledWith('https://new.invalid/x', intent.headers, bytes);
  });

  it('refreshes once after an expiry rejection and does not loop', async () => {
    const upload = vi.fn(async () => { throw new IncidentFailure('error_upload_expired'); });
    const refresh = vi.fn(async () => intent);
    await expect(uploadWithRefresh(intent, bytes, { upload, refresh, now: () => Date.now() })).rejects.toMatchObject({ code: 'error_upload_expired' });
    expect(refresh).toHaveBeenCalledTimes(1);
    expect(upload).toHaveBeenCalledTimes(2);
  });

  it('does not refresh when the first upload succeeds', async () => {
    const upload = vi.fn(async () => undefined);
    const refresh = vi.fn();
    await uploadWithRefresh(intent, bytes, { upload, refresh, now: () => Date.now() });
    expect(refresh).not.toHaveBeenCalled();
  });
});
