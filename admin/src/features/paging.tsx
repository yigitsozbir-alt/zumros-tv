import { useCallback, useEffect, useRef, useState, type DependencyList } from 'react';
import { ErrorMessage } from '../components/Alert';
import { Button } from '../components/Button';
import type { Page } from '../lib/types';
import { S } from '../strings';

interface PagedState<T> {
  items: T[];
  nextBefore: string | null;
  status: 'loading' | 'ready' | 'error';
  error: unknown;
  loadingMore: boolean;
  moreError: { value: unknown; id: number } | null;
}

const initial = <T,>(): PagedState<T> => ({
  items: [],
  nextBefore: null,
  status: 'loading',
  error: null,
  loadingMore: false,
  moreError: null,
});

/** A newest-first list read in pages with the API's `before` cursor. */
export function usePaged<T>(load: (before: string | null, signal?: AbortSignal) => Promise<Page<T>>, deps: DependencyList) {
  const [state, setState] = useState<PagedState<T>>(initial);
  const [nonce, setNonce] = useState(0);
  const generation = useRef(0);
  const loadRef = useRef(load);
  loadRef.current = load;

  useEffect(() => {
    const current = ++generation.current;
    const controller = new AbortController();
    setState(initial);
    loadRef.current(null, controller.signal).then(
      (page) => {
        if (current === generation.current) {
          setState({ ...initial<T>(), items: page.items, nextBefore: page.nextBefore, status: 'ready' });
        }
      },
      (error: unknown) => {
        if (current === generation.current && !controller.signal.aborted) {
          setState({ ...initial<T>(), status: 'error', error });
        }
      },
    );
    return () => controller.abort();
  }, [...deps, nonce]);

  const loadMore = useCallback(async () => {
    const current = generation.current;
    const before = state.nextBefore;
    if (before === null || state.loadingMore) return;
    setState((s) => ({ ...s, loadingMore: true, moreError: null }));
    try {
      const page = await loadRef.current(before);
      if (current !== generation.current) return;
      setState((s) => ({ ...s, items: [...s.items, ...page.items], nextBefore: page.nextBefore, loadingMore: false }));
    } catch (error) {
      if (current !== generation.current) return;
      setState((s) => ({ ...s, loadingMore: false, moreError: { value: error, id: Date.now() } }));
    }
  }, [state.nextBefore, state.loadingMore]);

  const reload = useCallback(() => setNonce((n) => n + 1), []);
  return { ...state, loadMore, reload };
}

/** "Load more" at the end of a paged list; says so when everything is shown. */
export function LoadMore({
  hasMore,
  loading,
  error,
  onLoadMore,
}: {
  hasMore: boolean;
  loading: boolean;
  error: { value: unknown; id: number } | null;
  onLoadMore: () => void;
}) {
  const endRef = useRef<HTMLParagraphElement>(null);
  const requested = useRef(false);

  useEffect(() => {
    // The button the user pressed is gone once the last page arrives: keep their place.
    if (requested.current && !loading && !hasMore) endRef.current?.focus();
    if (!loading) requested.current = false;
  }, [loading, hasMore]);

  if (!hasMore) {
    return (
      <p className="list-footer list-footer--end" ref={endRef} tabIndex={-1}>
        {S.common.endOfList}
      </p>
    );
  }
  return (
    <div className="list-footer">
      <div className="stack">
        {error ? <ErrorMessage key={error.id} error={error.value} /> : null}
        <Button
          onClick={() => {
            requested.current = true;
            onLoadMore();
          }}
          loading={loading}
          loadingLabel={S.common.loadingMore}
        >
          {S.common.loadMore}
        </Button>
      </div>
    </div>
  );
}
