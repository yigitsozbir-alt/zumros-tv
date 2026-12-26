import { createContext, useCallback, useContext, useEffect, useMemo, useRef, type ReactNode } from 'react';
import { LoadError } from '../components/Alert';
import { api } from '../lib/api';
import { useResource, type Resource } from '../lib/hooks';
import type { FriendList, Room, RoomList } from '../lib/types';

/** How often an open, visible page looks for new invitations and requests. */
const LOOK_MS = 20_000;

interface WatchData {
  rooms: Resource<RoomList>;
  friends: Resource<FriendList>;
  reload: () => void;
  /** What a room's own page knows of it, null once it is over or left: the list shows that until it has looked again. */
  setRoom: (room: Room | null) => void;
}

const Data = createContext<WatchData | null>(null);

export function WatchDataProvider({ children }: { children: ReactNode }) {
  const rooms = useResource((signal) => api.rooms(signal), []);
  const friends = useResource((signal) => api.friends(signal), []);
  const { reload: reloadRooms, setData: setRooms } = rooms;
  const { reload: reloadFriends } = friends;
  const reload = useCallback(() => {
    reloadRooms();
    reloadFriends();
  }, [reloadRooms, reloadFriends]);
  const setRoom = useCallback((room: Room | null) => setRooms((data) => data && { ...data, room }), [setRooms]);

  useEffect(() => {
    let at = Date.now();
    const look = () => {
      if (document.visibilityState !== 'visible' || Date.now() - at < LOOK_MS / 2) return;
      at = Date.now();
      reload();
    };
    const timer = setInterval(look, LOOK_MS);
    document.addEventListener('visibilitychange', look);
    return () => {
      clearInterval(timer);
      document.removeEventListener('visibilitychange', look);
    };
  }, [reload]);

  const value = useMemo(() => ({ rooms, friends, reload, setRoom }), [rooms, friends, reload, setRoom]);
  return <Data.Provider value={value}>{children}</Data.Provider>;
}

/** Says that a list is on the page as it was, since the last look failed; it stays while the next one is under way. */
export function NotUpToDate({ of, onRetry }: { of: Omit<Resource<unknown>, 'setData'>; onRetry: () => void }) {
  const failed = useRef<unknown>(undefined);
  if (!of.loading) failed.current = of.error;
  return of.data && failed.current ? <LoadError error={failed.current} onRetry={onRetry} /> : null;
}

export function useWatchData(): WatchData {
  const value = useContext(Data);
  if (!value) throw new Error('useWatchData needs a WatchDataProvider');
  return value;
}
