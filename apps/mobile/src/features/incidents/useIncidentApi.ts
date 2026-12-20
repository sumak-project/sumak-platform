import * as Crypto from 'expo-crypto';
import { useEffect, useMemo, useState } from 'react';
import { getBaseUrl } from '../../api/baseUrl';
import { fetchParishes, type Connection, type Parish } from '../../api/incidents';

export const newId = () => Crypto.randomUUID();

export function useConnection(accessToken: string): Connection {
  return useMemo(() => ({ baseUrl: getBaseUrl(), accessToken, newId }), [accessToken]);
}

/** Names are an enrichment: without them the screens still work. The failure is logged by the API. */
export function useParishes(connection: Connection): Parish[] {
  const [parishes, setParishes] = useState<Parish[]>([]);
  useEffect(() => {
    let active = true;
    fetchParishes(connection).then(
      (found) => active && setParishes(found),
      () => undefined,
    );
    return () => {
      active = false;
    };
  }, [connection]);
  return parishes;
}
