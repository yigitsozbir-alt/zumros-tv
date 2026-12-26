import { createContext, useContext, useEffect, useMemo, type ReactNode } from 'react';
import { api } from '../lib/api';
import { useResource, type Resource } from '../lib/hooks';
import type { FriendList, RoomList } from '../lib/types';

/** How often an open, visible page looks for new invitations and requests. */
const LOOK_MS = 20_000;

interface WatchData {
  rooms: Resource<RoomList>;
  friends: Resource<FriendList>;
  reload: () => void;
}

const Data = createContext<WatchData | null>(null);

export function WatchDataProvider({ children }: { children: ReactNode }) {
  const rooms = useResource((signal) => api.rooms(signal), []);
  const friends = useResource((signal) => api.friends(signal), []);
  const { reload: reloadRooms } = rooms;
  const { reload: reloadFriends } = friends;

  useEffect(() => {
    let at = Date.now();
    const look = () => {
      if (document.visibilityState !== 'visible' || Date.now() - at < LOOK_MS / 2) return;
      at = Date.now();
      reloadRooms();
      reloadFriends();
    };
    const timer = setInterval(look, LOOK_MS);
    document.addEventListener('visibilitychange', look);
    return () => {
      clearInterval(timer);
      document.removeEventListener('visibilitychange', look);
    };
  }, [reloadRooms, reloadFriends]);

  const value = useMemo(
    () => ({
      rooms,
      friends,
      reload: () => {
        reloadRooms();
        reloadFriends();
      },
    }),
    [rooms, friends, reloadRooms, reloadFriends],
  );
  return <Data.Provider value={value}>{children}</Data.Provider>;
}

export function useWatchData(): WatchData {
  const value = useContext(Data);
  if (!value) throw new Error('useWatchData needs a WatchDataProvider');
  return value;
}
