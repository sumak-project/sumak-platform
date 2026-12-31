import { useCallback, useEffect, useMemo, useState } from 'react';
import { isPreviewSession } from '../profile/identity';
import { useConnection } from '../incidents/useIncidentApi';
import { createGraphqlNewsRepository, type NewsArticle, type NewsRepository } from './newsRepository';

export type NewsState =
  | { readonly status: 'loading' }
  | { readonly status: 'ready'; readonly articles: ReadonlyArray<NewsArticle> }
  | { readonly status: 'error' };

/** Loads the published news once per session and again on retry; the offline design preview has no backend, so it is empty. */
export function useNews(accessToken: string, repositoryOverride?: NewsRepository): { state: NewsState; reload: () => void } {
  const connection = useConnection(accessToken);
  const repository = useMemo(() => repositoryOverride ?? createGraphqlNewsRepository(connection), [repositoryOverride, connection]);
  const [state, setState] = useState<NewsState>({ status: 'loading' });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    if (isPreviewSession(accessToken)) {
      setState({ status: 'ready', articles: [] });
      return;
    }
    let active = true;
    setState({ status: 'loading' });
    repository.load().then(
      (articles) => active && setState({ status: 'ready', articles }),
      () => active && setState({ status: 'error' }),
    );
    return () => {
      active = false;
    };
  }, [accessToken, repository, attempt]);

  const reload = useCallback(() => setAttempt((n) => n + 1), []);
  return { state, reload };
}
