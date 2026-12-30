import { useEffect, useRef, type ReactNode } from 'react';
import { Icon, type IconName } from '../components/Icon';
import { AreaProvider } from '../lib/area';
import { useDocumentTitle } from '../lib/hooks';
import { Link, useLocation } from '../lib/router';
import { S } from '../strings';
import { WatchDataProvider, useWatchData } from './data';
import { useWatchTheme } from './theme';
import './watch.css';

export type WatchTab = 'rooms' | 'friends' | 'account';

const TABS: { key: WatchTab; to: string; label: string; icon: IconName }[] = [
  { key: 'rooms', to: '/watch', label: S.watch.rooms, icon: 'seat' },
  { key: 'friends', to: '/watch/friends', label: S.watch.friends, icon: 'users' },
  { key: 'account', to: '/watch/account', label: S.watch.account, icon: 'person' },
];

/** Watch Party's frame. Inside a room (`tab` null) the room has the whole screen. */
export function WatchShell({ tab, children }: { tab: WatchTab | null; children: ReactNode }) {
  useWatchTheme();
  const { pathname } = useLocation();
  const firstRender = useRef(true);
  useEffect(() => {
    if (firstRender.current) {
      firstRender.current = false;
      return;
    }
    if (document.scrollingElement) document.scrollingElement.scrollTop = 0;
    document.getElementById('page-title')?.focus({ preventScroll: true });
  }, [pathname]);

  return (
    <AreaProvider value="watch">
      <WatchDataProvider>
        <div className={`watch${tab ? ' watch--tabs' : ''}`}>
          <a href="#main" className="skip-link">
            {S.app.skipToContent}
          </a>
          <main id="main" className="watch__main" tabIndex={-1}>
            {children}
          </main>
          {tab ? <Tabs active={tab} /> : null}
        </div>
      </WatchDataProvider>
    </AreaProvider>
  );
}

function Tabs({ active }: { active: WatchTab }) {
  const { rooms, friends } = useWatchData();
  const waiting: Record<WatchTab, number> = {
    rooms: rooms.data?.invites.length ?? 0,
    friends: friends.data?.incoming.length ?? 0,
    account: 0,
  };
  return (
    <nav className="watch-tabs" aria-label={S.watch.nav}>
      <ul className="watch-tabs__list">
        {TABS.map(({ key, to, label, icon }) => (
          <li key={key}>
            <Link to={to} className="watch-tabs__tab" aria-current={key === active ? 'page' : undefined}>
              <span className="watch-tabs__icon">
                <Icon name={icon} size={24} />
                {waiting[key] > 0 ? (
                  <span className="watch-tabs__count">
                    <span aria-hidden="true">{waiting[key]}</span>
                    <span className="visually-hidden">{S.watch.waiting(waiting[key])}</span>
                  </span>
                ) : null}
              </span>
              <span>{label}</span>
            </Link>
          </li>
        ))}
      </ul>
    </nav>
  );
}

export function WatchTitle({ title, action, back }: { title: string; action?: ReactNode; back?: string }) {
  useDocumentTitle(S.watch.documentTitle(title));
  return (
    <header className="watch-title">
      {back ? (
        <Link to={back} className="watch-icon-button" aria-label={S.common.back}>
          <Icon name="chevronLeft" size={24} />
        </Link>
      ) : null}
      <h1 id="page-title" tabIndex={-1}>
        {title}
      </h1>
      {action}
    </header>
  );
}
