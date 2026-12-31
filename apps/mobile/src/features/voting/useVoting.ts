import { useCallback, useEffect, useMemo, useState } from 'react';
import { isPreviewSession } from '../profile/identity';
import { useConnection } from '../incidents/useIncidentApi';
import { createGraphqlVotingRepository, EMPTY_SNAPSHOT, type VotingRepository, type VotingSnapshot } from './votingRepository';

export type VotingState =
  | { readonly status: 'loading' }
  | { readonly status: 'ready'; readonly snapshot: VotingSnapshot }
  | { readonly status: 'error' };

/** Loads the vote content once per session and again on retry; the offline design preview has no backend, so it is empty. */
export function useVoting(accessToken: string, repositoryOverride?: VotingRepository): { state: VotingState; reload: () => void } {
  const connection = useConnection(accessToken);
  const repository = useMemo(() => repositoryOverride ?? createGraphqlVotingRepository(connection), [repositoryOverride, connection]);
  const [state, setState] = useState<VotingState>({ status: 'loading' });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    if (isPreviewSession(accessToken)) {
      setState({ status: 'ready', snapshot: EMPTY_SNAPSHOT });
      return;
    }
    let active = true;
    setState({ status: 'loading' });
    repository.load().then(
      (snapshot) => active && setState({ status: 'ready', snapshot }),
      () => active && setState({ status: 'error' }),
    );
    return () => {
      active = false;
    };
  }, [accessToken, repository, attempt]);

  const reload = useCallback(() => setAttempt((n) => n + 1), []);
  return { state, reload };
}
