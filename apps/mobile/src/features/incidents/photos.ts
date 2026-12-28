// Pure logic of the photo attachments of an incident report: validation, per-photo state machine and
// the upload pipeline. Nothing here touches React, the picker or the network directly (see PhotoDeps).
import { IncidentFailure, type IncidentErrorCode } from '../../api/incidents';
import { log } from '../../api/log';

export const MAX_PHOTOS = 5;
export const MAX_PHOTO_BYTES = 5 * 1024 * 1024;
export const ALLOWED_TYPES = ['image/jpeg', 'image/png', 'image/webp'] as const;

export type PhotoFailureReason =
  | 'photo_limit' | 'photo_type' | 'photo_too_large' | 'photo_empty' | 'photo_read'
  | 'photo_network' | 'photo_service' | 'photo_session' | 'photo_expired' | 'photo_rejected' | 'photo_unexpected';

export type PhotoStatus = 'selected' | 'hashing' | 'intent' | 'uploading' | 'confirming' | 'ready' | 'failed';

export interface PhotoAsset {
  uri: string;
  contentType: string;
  sizeBytes: number;
}

export interface Photo extends PhotoAsset {
  localId: string;
  status: PhotoStatus;
  /** Idempotency ids: a retry repeats them, so the server never stores the photo twice. */
  commandId: string;
  confirmCommandId: string;
  /** Kept in memory only to confirm and to skip the hashing on retry; never shown or logged. */
  sha256?: string;
  mediaId?: string;
  intentId?: string;
  reason?: PhotoFailureReason;
  retryable?: boolean;
}

export type PhotoEvent =
  | { type: 'hash' }
  | { type: 'hashed'; sha256: string }
  | { type: 'intent'; mediaId: string; intentId: string }
  | { type: 'uploaded' }
  | { type: 'confirmed' }
  | { type: 'fail'; reason: PhotoFailureReason; retryable: boolean };

export function validatePhoto(asset: PhotoAsset, currentCount: number): PhotoFailureReason | null {
  if (currentCount >= MAX_PHOTOS) return 'photo_limit';
  if (!(ALLOWED_TYPES as readonly string[]).includes(asset.contentType)) return 'photo_type';
  if (asset.sizeBytes <= 0) return 'photo_empty';
  if (asset.sizeBytes > MAX_PHOTO_BYTES) return 'photo_too_large';
  return null;
}

export function addPhoto(asset: PhotoAsset, newId: () => string): Photo {
  return { ...asset, localId: newId(), status: 'selected', commandId: newId(), confirmCommandId: newId() };
}

const NEXT: Record<string, { from: PhotoStatus; to: PhotoStatus }> = {
  hash: { from: 'selected', to: 'hashing' },
  hashed: { from: 'hashing', to: 'intent' },
  intent: { from: 'intent', to: 'uploading' },
  uploaded: { from: 'uploading', to: 'confirming' },
  confirmed: { from: 'confirming', to: 'ready' },
};

/** Returns the same object when the event does not fit the state. */
export function transition(photo: Photo, event: PhotoEvent): Photo {
  if (event.type === 'fail') {
    if (photo.status === 'ready' || photo.status === 'failed') return photo;
    return { ...photo, status: 'failed', reason: event.reason, retryable: event.retryable };
  }
  const step = NEXT[event.type];
  if (photo.status !== step.from) return photo;
  const next: Photo = { ...photo, status: step.to };
  if (event.type === 'hashed') next.sha256 = event.sha256;
  if (event.type === 'intent') {
    next.mediaId = event.mediaId;
    next.intentId = event.intentId;
  }
  return next;
}

export function retryPhoto(photo: Photo): Photo {
  if (photo.status !== 'failed' || !photo.retryable) return photo;
  const { reason: _reason, retryable: _retryable, ...rest } = photo;
  return { ...rest, status: 'selected' };
}

export const collectMediaIds = (photos: Photo[]): string[] =>
  photos.filter((photo) => photo.status === 'ready' && photo.mediaId).map((photo) => photo.mediaId as string);

export const hasUploadsInFlight = (photos: Photo[]): boolean =>
  photos.some((photo) => photo.status !== 'ready' && photo.status !== 'failed');

/** Everything the pipeline needs from the outside world. */
export interface PhotoDeps {
  readBytes: (uri: string) => Promise<ArrayBuffer>;
  sha256: (bytes: ArrayBuffer) => Promise<string>;
  createUploadIntent: (input: { contentType: string; sizeBytes: number; sha256: string; commandId: string }) =>
    Promise<{ mediaId: string; intentId: string }>;
  upload: (intentId: string, bytes: ArrayBuffer) => Promise<void>;
  confirm: (input: { intentId: string; sha256: string; commandId: string }) =>
    Promise<{ status: string; reasonCode: string | null }>;
}

const FAILURES: Partial<Record<IncidentErrorCode, { reason: PhotoFailureReason; retryable: boolean }>> = {
  error_network: { reason: 'photo_network', retryable: true },
  error_service_unavailable: { reason: 'photo_service', retryable: true },
  error_rate_limited: { reason: 'photo_service', retryable: true },
  error_session: { reason: 'photo_session', retryable: false },
  error_forbidden: { reason: 'photo_session', retryable: false },
  error_upload_expired: { reason: 'photo_expired', retryable: true },
  error_upload_rejected: { reason: 'photo_rejected', retryable: false },
  error_incident_invalid: { reason: 'photo_rejected', retryable: false },
};

function failureOf(failure: unknown): { reason: PhotoFailureReason; retryable: boolean } {
  if (failure instanceof IncidentFailure) {
    return FAILURES[failure.code] ?? { reason: 'photo_unexpected', retryable: true };
  }
  return { reason: 'photo_unexpected', retryable: true };
}

/**
 * Runs the pipeline from the current state of a `selected` photo and returns the final photo (ready or
 * failed). Every transition is reported through onChange. Only fixed messages are logged.
 */
export async function uploadPhoto(start: Photo, deps: PhotoDeps, onChange: (photo: Photo) => void): Promise<Photo> {
  let photo = start;
  const apply = (event: PhotoEvent) => {
    photo = transition(photo, event);
    onChange(photo);
  };
  const fail = (reason: PhotoFailureReason, retryable: boolean) => {
    log(retryable ? 'WARN' : 'ERROR', { operation: 'photo_upload', error_code: reason, message: 'Photo upload failed' });
    apply({ type: 'fail', reason, retryable });
    return photo;
  };
  try {
    apply({ type: 'hash' });
    let bytes: ArrayBuffer;
    try {
      bytes = await deps.readBytes(photo.uri);
    } catch {
      return fail('photo_read', true);
    }
    if (bytes.byteLength > MAX_PHOTO_BYTES) return fail('photo_too_large', false);
    if (bytes.byteLength === 0) return fail('photo_empty', false);
    const sha256 = photo.sha256 ?? (await deps.sha256(bytes));
    apply({ type: 'hashed', sha256 });
    const { mediaId, intentId } = await deps.createUploadIntent({
      contentType: photo.contentType, sizeBytes: bytes.byteLength, sha256, commandId: photo.commandId,
    });
    apply({ type: 'intent', mediaId, intentId });
    await deps.upload(intentId, bytes);
    apply({ type: 'uploaded' });
    const confirmation = await deps.confirm({ intentId, sha256, commandId: photo.confirmCommandId });
    if (confirmation.status === 'REJECTED') return fail('photo_rejected', false);
    if (confirmation.status !== 'QUARANTINED') return fail('photo_unexpected', true);
    apply({ type: 'confirmed' });
    log('INFO', { operation: 'photo_upload', message: 'Photo upload completed' });
    return photo;
  } catch (failure) {
    const { reason, retryable } = failureOf(failure);
    return fail(reason, retryable);
  }
}
