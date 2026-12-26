import { createContext, useContext, type ReactNode } from 'react';

/** Where the pages both areas share are shown: the administrator's panel, or Watch Party. */
export type AreaName = 'panel' | 'watch';

const Area = createContext<AreaName>('panel');

export function AreaProvider({ value, children }: { value: AreaName; children: ReactNode }) {
  return <Area.Provider value={value}>{children}</Area.Provider>;
}

export const useArea = (): AreaName => useContext(Area);

/** The address of the signed-in account's own sources in this area. */
export const useSourcesPath = (): string => (useArea() === 'watch' ? '/watch/sources' : '/sources');
