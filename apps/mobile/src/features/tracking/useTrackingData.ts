import { useCallback, useEffect, useState } from 'react';
import { IncidentFailure, type IncidentErrorCode } from '../../api/incidents';
import type { Project, TrackingRepository } from './trackingRepository';

export type TrackingState =
  | { status: 'loading' }
  | { status: 'error'; code: IncidentErrorCode }
  | { status: 'ready'; projects: ReadonlyArray<Project> };

/** Loads the published works the first time `active` is true and again on `reload`. */
export function useTrackingData(repository: TrackingRepository, active: boolean): { state: TrackingState; reload: () => void } {
  const [state, setState] = useState<TrackingState>({ status: 'loading' });
  const [attempt, setAttempt] = useState(0);
  const [requested, setRequested] = useState(false);

  useEffect(() => {
    if (active) setRequested(true);
  }, [active]);

  useEffect(() => {
    if (!requested) return;
    let current = true;
    setState({ status: 'loading' });
    repository.loadProjects().then(
      (projects) => current && setState({ status: 'ready', projects }),
      (failure) => current && setState({ status: 'error', code: failure instanceof IncidentFailure ? failure.code : 'error_unexpected' }),
    );
    return () => {
      current = false;
    };
  }, [repository, requested, attempt]);

  const reload = useCallback(() => setAttempt((n) => n + 1), []);
  return { state, reload };
}
