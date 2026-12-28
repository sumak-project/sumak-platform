// Citizen media upload operations of the BFF (contracts/graphql/media-v1). The upload target, its
// headers and the hashes are secrets of the upload: they are never logged.
import { execute, IncidentFailure, type Connection, type IncidentErrorCode } from './incidents';
import { log } from './log';

export interface UploadHeader {
  name: string;
  value: string;
}

export interface UploadIntent {
  mediaId: string;
  intentId: string;
  uploadTarget: string;
  expiresAt: string;
  headers: UploadHeader[];
}

export interface MediaUploadConfirmation {
  mediaId: string;
  /** QUARANTINED when accepted for scanning, REJECTED when the stored object does not match. */
  status: string;
  reasonCode: string | null;
}

const INTENT_FIELDS = 'mediaId intentId uploadTarget expiresAt headers { name value }';
const UPLOAD_TIMEOUT_MS = 60000;

export function createUploadIntent(
  connection: Connection,
  input: { contentType: string; sizeBytes: number; sha256: string; commandId: string },
): Promise<UploadIntent> {
  return execute(
    connection,
    'create_upload_intent',
    'createUploadIntent',
    `mutation($input: CreateUploadIntentInput!) { createUploadIntent(input: $input) { ${INTENT_FIELDS} } }`,
    { input: { resourceKind: 'INCIDENT', ...input } },
  );
}

export function confirmMediaUpload(
  connection: Connection,
  input: { intentId: string; sha256: string; commandId: string },
): Promise<MediaUploadConfirmation> {
  return execute(
    connection,
    'confirm_media_upload',
    'confirmMediaUpload',
    'mutation($input: ConfirmMediaUploadInput!) { confirmMediaUpload(input: $input) { mediaId status reasonCode } }',
    { input },
  );
}

export function refreshUploadIntent(connection: Connection, intentId: string): Promise<UploadIntent> {
  return execute(
    connection,
    'refresh_upload_intent',
    'refreshUploadIntent',
    `mutation($intentId: ID!) { refreshUploadIntent(intentId: $intentId) { ${INTENT_FIELDS} } }`,
    { intentId },
  );
}

function statusCode(status: number): IncidentErrorCode {
  if (status === 403) return 'error_upload_expired';
  if (status >= 500) return 'error_service_unavailable';
  if (status === 401) return 'error_session';
  return 'error_upload_rejected';
}

/** HTTP PUT of the bytes with exactly the headers the intent returned; nothing is added. */
export async function uploadBytes(target: string, headers: UploadHeader[], bytes: ArrayBuffer): Promise<void> {
  const started = Date.now();
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), UPLOAD_TIMEOUT_MS);
  log('DEBUG', { operation: 'upload_bytes', message: 'Upload started' });
  try {
    let response: Response;
    try {
      response = await fetch(target, {
        method: 'PUT',
        headers: Object.fromEntries(headers.map((header) => [header.name, header.value])),
        body: bytes,
        signal: controller.signal,
      });
    } catch {
      throw new IncidentFailure('error_network');
    }
    if (!response.ok) throw new IncidentFailure(statusCode(response.status));
    log('INFO', { operation: 'upload_bytes', duration_ms: Date.now() - started, message: 'Upload completed' });
  } catch (failure) {
    const code = failure instanceof IncidentFailure ? failure.code : 'error_unexpected';
    log('WARN', { operation: 'upload_bytes', duration_ms: Date.now() - started, error_code: code, message: 'Upload failed' });
    throw failure instanceof IncidentFailure ? failure : new IncidentFailure(code);
  } finally {
    clearTimeout(timer);
  }
}

export interface UploadActions {
  upload: (target: string, headers: UploadHeader[], bytes: ArrayBuffer) => Promise<void>;
  refresh: () => Promise<UploadIntent>;
  now: () => number;
}

/** Uploads once; the intent is refreshed at most one time, when it already expired or the target rejects it as expired. */
export async function uploadWithRefresh(intent: UploadIntent, bytes: ArrayBuffer, actions: UploadActions): Promise<void> {
  let current = intent;
  if (Date.parse(current.expiresAt) <= actions.now()) current = await actions.refresh();
  else {
    try {
      return await actions.upload(current.uploadTarget, current.headers, bytes);
    } catch (failure) {
      if (!(failure instanceof IncidentFailure) || failure.code !== 'error_upload_expired') throw failure;
      current = await actions.refresh();
    }
  }
  await actions.upload(current.uploadTarget, current.headers, bytes);
}
