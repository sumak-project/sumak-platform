import * as Crypto from 'expo-crypto';
import * as ImagePicker from 'expo-image-picker';
import { useCallback, useMemo, useRef, useState } from 'react';
import type { Connection } from '../../api/incidents';
import { log } from '../../api/log';
import { isPreviewSession } from '../profile/identity';
import {
  confirmMediaUpload, createUploadIntent, refreshUploadIntent, uploadBytes, uploadWithRefresh, type UploadIntent,
} from '../../api/media';
import {
  addPhoto, collectMediaIds, hasUploadsInFlight, MAX_PHOTOS, retryPhoto, uploadPhoto, validatePhoto,
  type Photo, type PhotoDeps, type PhotoFailureReason,
} from './photos';

const toHex = (buffer: ArrayBuffer) =>
  Array.from(new Uint8Array(buffer), (byte) => byte.toString(16).padStart(2, '0')).join('');

function dependencies(connection: Connection, intents: Map<string, UploadIntent>): PhotoDeps {
  return {
    readBytes: async (uri) => (await fetch(uri)).arrayBuffer(),
    sha256: async (bytes) => toHex(await Crypto.digest(Crypto.CryptoDigestAlgorithm.SHA256, bytes)),
    createUploadIntent: async (input) => {
      const intent = await createUploadIntent(connection, input);
      intents.set(intent.intentId, intent);
      return { mediaId: intent.mediaId, intentId: intent.intentId };
    },
    upload: async (intentId, bytes) => {
      const intent = intents.get(intentId);
      if (!intent) throw new Error('missing intent');
      await uploadWithRefresh(intent, bytes, {
        upload: uploadBytes,
        refresh: async () => {
          const renewed = await refreshUploadIntent(connection, intentId);
          intents.set(intentId, renewed);
          return renewed;
        },
        now: Date.now,
      });
    },
    confirm: (input) => confirmMediaUpload(connection, input),
  };
}

/** Photo picking and upload for the report screen. Targets and headers stay inside this hook's memory. */
export function usePhotoUploads(connection: Connection, newId: () => string) {
  const [photos, setPhotos] = useState<Photo[]>([]);
  const [problem, setProblem] = useState<PhotoFailureReason | null>(null);
  const intents = useRef(new Map<string, UploadIntent>());
  const deps = useMemo(() => dependencies(connection, intents.current), [connection]);

  const replace = useCallback((photo: Photo) => {
    setPhotos((current) => current.map((item) => (item.localId === photo.localId ? photo : item)));
  }, []);

  // Offline design preview: the photo is marked ready locally and nothing is uploaded.
  const preview = isPreviewSession(connection.accessToken);
  const run = useCallback((photo: Photo) => {
    if (preview) return replace({ ...photo, status: 'ready' });
    void uploadPhoto(photo, deps, replace);
  }, [preview, deps, replace]);

  const pick = useCallback(async () => {
    setProblem(null);
    const remaining = MAX_PHOTOS - photos.length;
    if (remaining <= 0) return setProblem('photo_limit');
    let result: ImagePicker.ImagePickerResult;
    try {
      result = await ImagePicker.launchImageLibraryAsync({
        mediaTypes: ImagePicker.MediaTypeOptions.Images,
        allowsMultipleSelection: true,
        selectionLimit: remaining,
        exif: false,
        quality: 0.8,
      });
    } catch {
      log('WARN', { operation: 'photo_pick', error_code: 'photo_read', message: 'Photo picker failed' });
      return setProblem('photo_read');
    }
    if (result.canceled) return;
    const added: Photo[] = [];
    for (const asset of result.assets) {
      const candidate = { uri: asset.uri, contentType: asset.mimeType ?? 'image/jpeg', sizeBytes: asset.fileSize ?? 1 };
      const rejected = validatePhoto(candidate, photos.length + added.length);
      if (rejected) {
        setProblem(rejected);
        continue;
      }
      added.push(addPhoto(candidate, newId));
    }
    if (added.length === 0) return;
    setPhotos((current) => [...current, ...added]);
    added.forEach(run);
  }, [photos.length, newId, run]);

  const retry = useCallback((localId: string) => {
    const photo = photos.find((item) => item.localId === localId);
    if (!photo) return;
    const again = retryPhoto(photo);
    if (again === photo) return;
    replace(again);
    run(again);
  }, [photos, replace, run]);

  const remove = useCallback((localId: string) => {
    setPhotos((current) => current.filter((item) => item.localId !== localId));
  }, []);

  return {
    photos, problem, pick, retry, remove,
    inFlight: hasUploadsInFlight(photos),
    mediaIds: collectMediaIds(photos),
    failedCount: photos.filter((photo) => photo.status === 'failed').length,
  };
}
