import { useCallback, useEffect, useState } from 'react';
import { errorMessage } from '../api/client';

/** Minimal data-fetching hook with loading/error/reload. */
export function useApi<T>(fetcher: () => Promise<T>, deps: unknown[]) {
  const [data, setData] = useState<T | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  // eslint-disable-next-line react-hooks/exhaustive-deps
  const load = useCallback(fetcher, deps);
  const reload = useCallback(() => {
    setLoading(true);
    setError(null);
    load().then(setData).catch((e) => setError(errorMessage(e))).finally(() => setLoading(false));
  }, [load]);
  useEffect(reload, [reload]);
  return { data, error, loading, reload, setData };
}
