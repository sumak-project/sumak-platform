import * as Location from 'expo-location';
import type { GeoInput } from '../../api/incidents';
import { log } from '../../api/log';

const TIMEOUT_MS = 20000;

export type LocationError = 'error_location_denied' | 'error_location_unavailable';

export class LocationFailure extends Error {
  constructor(readonly code: LocationError) {
    super(code);
  }
}

/** One foreground reading. The point is restricted personal data: it is never logged. */
export async function currentLocation(): Promise<GeoInput> {
  let timer: ReturnType<typeof setTimeout> | undefined;
  try {
    const { granted } = await Location.requestForegroundPermissionsAsync();
    if (!granted) throw new LocationFailure('error_location_denied');
    const { coords } = await Promise.race([
      Location.getCurrentPositionAsync({ accuracy: Location.Accuracy.High }),
      new Promise<never>((_resolve, reject) => {
        timer = setTimeout(() => reject(new LocationFailure('error_location_unavailable')), TIMEOUT_MS);
      }),
    ]);
    if (coords.accuracy === null) throw new LocationFailure('error_location_unavailable');
    return { latitude: coords.latitude, longitude: coords.longitude, accuracyMeters: coords.accuracy };
  } catch (failure) {
    const code = failure instanceof LocationFailure ? failure.code : 'error_location_unavailable';
    log('WARN', { operation: 'read_location', error_code: code, message: 'Location not obtained' });
    throw new LocationFailure(code);
  } finally {
    clearTimeout(timer);
  }
}
