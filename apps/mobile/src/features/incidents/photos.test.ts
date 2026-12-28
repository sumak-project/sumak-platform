import { IncidentFailure } from '../../api/incidents';
import { describe, expect, it, vi } from 'vitest';
import {
  ALLOWED_TYPES, MAX_PHOTOS, MAX_PHOTO_BYTES, addPhoto, collectMediaIds, hasUploadsInFlight, retryPhoto,
  transition, uploadPhoto, validatePhoto, type Photo, type PhotoDeps,
} from './photos';

let n = 0;
const newId = () => `id-${++n}`;
const asset = { uri: 'file:///p.jpg', contentType: 'image/jpeg', sizeBytes: 1000 };

describe('photo validation', () => {
  it('limits count, size and type', () => {
    expect(MAX_PHOTOS).toBe(5);
    expect(MAX_PHOTO_BYTES).toBe(5 * 1024 * 1024);
    expect([...ALLOWED_TYPES]).toEqual(['image/jpeg', 'image/png', 'image/webp']);
    expect(validatePhoto(asset, 0)).toBeNull();
    expect(validatePhoto({ ...asset, contentType: 'image/webp' }, 4)).toBeNull();
    expect(validatePhoto(asset, 5)).toBe('photo_limit');
    expect(validatePhoto({ ...asset, contentType: 'image/gif' }, 0)).toBe('photo_type');
    expect(validatePhoto({ ...asset, sizeBytes: MAX_PHOTO_BYTES + 1 }, 0)).toBe('photo_too_large');
    expect(validatePhoto({ ...asset, sizeBytes: MAX_PHOTO_BYTES }, 0)).toBeNull();
    expect(validatePhoto({ ...asset, sizeBytes: 0 }, 0)).toBe('photo_empty');
  });
});

describe('photo state machine', () => {
  const fresh = (): Photo => addPhoto(asset, newId);

  it('walks selected -> ready', () => {
    let p = fresh();
    expect(p.status).toBe('selected');
    p = transition(p, { type: 'hash' });
    expect(p.status).toBe('hashing');
    p = transition(p, { type: 'hashed', sha256: 'a'.repeat(64) });
    expect(p.status).toBe('intent');
    p = transition(p, { type: 'intent', mediaId: 'm', intentId: 'i' });
    expect(p.status).toBe('uploading');
    p = transition(p, { type: 'uploaded' });
    expect(p.status).toBe('confirming');
    p = transition(p, { type: 'confirmed' });
    expect(p).toMatchObject({ status: 'ready', mediaId: 'm' });
  });

  it('ignores events that do not fit the current state', () => {
    const p = fresh();
    expect(transition(p, { type: 'uploaded' })).toBe(p);
    expect(transition(p, { type: 'confirmed' })).toBe(p);
  });

  it('fails with a reason and retries keeping the ids and the hash', () => {
    let p = transition(transition(fresh(), { type: 'hash' }), { type: 'hashed', sha256: 'b'.repeat(64) });
    p = transition(p, { type: 'fail', reason: 'photo_network', retryable: true });
    expect(p).toMatchObject({ status: 'failed', reason: 'photo_network', retryable: true });
    const again = retryPhoto(p);
    expect(again.status).toBe('selected');
    expect(again.commandId).toBe(p.commandId);
    expect(again.confirmCommandId).toBe(p.confirmCommandId);
    expect(again.sha256).toBe(p.sha256);
  });

  it('does not retry a non retryable failure', () => {
    const p = transition(fresh(), { type: 'fail', reason: 'photo_rejected', retryable: false });
    expect(retryPhoto(p)).toBe(p);
  });

  it('collects ids of ready photos only and reports uploads in flight', () => {
    const ready = { ...fresh(), status: 'ready' as const, mediaId: 'm1' };
    const failed = transition(fresh(), { type: 'fail', reason: 'photo_read', retryable: true });
    const busy = transition(fresh(), { type: 'hash' });
    expect(collectMediaIds([ready, failed, busy])).toEqual(['m1']);
    expect(hasUploadsInFlight([ready, failed])).toBe(false);
    expect(hasUploadsInFlight([ready, busy])).toBe(true);
    expect(hasUploadsInFlight([fresh()])).toBe(true);
  });
});

describe('upload pipeline', () => {
  const deps = (over: Partial<PhotoDeps> = {}): PhotoDeps => ({
    readBytes: vi.fn(async () => new Uint8Array([1, 2, 3]).buffer),
    sha256: vi.fn(async () => 'c'.repeat(64)),
    createUploadIntent: vi.fn(async () => ({ mediaId: 'm', intentId: 'i' })),
    upload: vi.fn(async () => undefined),
    confirm: vi.fn(async () => ({ status: 'QUARANTINED', reasonCode: null })),
    ...over,
  });
  const run = async (d: PhotoDeps) => {
    const seen: string[] = [];
    const result = await uploadPhoto(addPhoto(asset, newId), d, (p) => seen.push(p.status));
    return { result, seen };
  };

  it('goes through every state and ends ready', async () => {
    const { result, seen } = await run(deps());
    expect(seen).toEqual(['hashing', 'intent', 'uploading', 'confirming', 'ready']);
    expect(result).toMatchObject({ status: 'ready', mediaId: 'm' });
  });

  it('fails a REJECTED confirmation without retry', async () => {
    const { result } = await run(deps({ confirm: vi.fn(async () => ({ status: 'REJECTED', reasonCode: 'HASH_MISMATCH' })) }));
    expect(result).toMatchObject({ status: 'failed', reason: 'photo_rejected', retryable: false });
  });

  it('maps network and service failures as retryable and session as not', async () => {
    const net = await run(deps({ upload: vi.fn(async () => { throw new IncidentFailure('error_network'); }) }));
    expect(net.result).toMatchObject({ status: 'failed', reason: 'photo_network', retryable: true });
    const svc = await run(deps({ createUploadIntent: vi.fn(async () => { throw new IncidentFailure('error_service_unavailable'); }) }));
    expect(svc.result).toMatchObject({ reason: 'photo_service', retryable: true });
    const ses = await run(deps({ confirm: vi.fn(async () => { throw new IncidentFailure('error_session'); }) }));
    expect(ses.result).toMatchObject({ reason: 'photo_session', retryable: false });
  });

  it('fails when the bytes are unreadable or too large', async () => {
    const read = await run(deps({ readBytes: vi.fn(async () => { throw new Error('io'); }) }));
    expect(read.result).toMatchObject({ reason: 'photo_read', retryable: true });
    const big = await run(deps({ readBytes: vi.fn(async () => new ArrayBuffer(MAX_PHOTO_BYTES + 1)) }));
    expect(big.result).toMatchObject({ reason: 'photo_too_large', retryable: false });
  });

  it('reuses the cached hash on retry', async () => {
    const d = deps({ upload: vi.fn().mockRejectedValueOnce(new Error('x')) });
    const first = await run(d);
    expect(first.result.status).toBe('failed');
    const second = await uploadPhoto(retryPhoto(first.result), d, () => undefined);
    expect(second.status).toBe('ready');
    expect(d.sha256).toHaveBeenCalledTimes(1);
  });
});
