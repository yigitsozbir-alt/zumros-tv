import { createContext, useContext, useMemo, type ReactNode } from 'react';
import { S } from '../strings';
import { sourcesOf, type SourceApi } from './api';
import { useArea } from './area';
import type { User } from './types';

/** Whose sources the source pages show, where those pages are, and the routes that reach them. */
export interface SourceScope {
  /** The page with the list, to go back to. */
  list: string;
  listTitle: string;
  /** What a source's own page, and the add page, start with. */
  base: string;
  /** The account the administrator opened; null on the signed-in account's own sources. */
  account: User | null;
  api: SourceApi;
}

const Opened = createContext<User | null>(null);

/** The pages inside show `account`'s sources instead of the signed-in account's. */
export function OpenedAccount({ account, children }: { account: User; children: ReactNode }) {
  return <Opened.Provider value={account}>{children}</Opened.Provider>;
}

export function useSourceScope(): SourceScope {
  const account = useContext(Opened);
  const area = useArea();
  return useMemo(() => {
    if (account !== null) {
      const page = `/users/${encodeURIComponent(account.id)}`;
      return { list: page, listTitle: account.displayName, base: `${page}/sources`, account, api: sourcesOf(account.id) };
    }
    const own = area === 'watch' ? '/watch/sources' : '/sources';
    return { list: own, listTitle: S.sources.title, base: own, account: null, api: sourcesOf(null) };
  }, [account, area]);
}
