import { useEffect, useRef, useState, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { useAuth, useSession } from '../auth/AuthContext';
import { initial } from '../lib/format';
import { Link, useLocation } from '../lib/router';
import { S } from '../strings';
import { WatchMark } from '../watch/Seats';
import { useWatchTheme } from '../watch/theme';
import { Button } from './Button';
import { useFocusTrap } from './Dialog';
import { BrandMark, Icon, type IconName } from './Icon';
import './Shell.css';

export type NavKey = 'dashboard' | 'sources' | 'users' | 'devices' | 'diagnostics' | 'audit' | 'settings' | 'watch';

const NAV: { key: NavKey; to: string; label: string; icon: IconName }[] = [
  { key: 'dashboard', to: '/', label: S.nav.dashboard, icon: 'dashboard' },
  { key: 'sources', to: '/sources', label: S.nav.sources, icon: 'sources' },
  { key: 'users', to: '/users', label: S.nav.users, icon: 'users' },
  { key: 'devices', to: '/devices', label: S.nav.devices, icon: 'devices' },
  { key: 'diagnostics', to: '/diagnostics', label: S.nav.diagnostics, icon: 'diagnostics' },
  { key: 'audit', to: '/audit', label: S.nav.audit, icon: 'audit' },
  { key: 'settings', to: '/settings', label: S.nav.settings, icon: 'settings' },
  { key: 'watch', to: '/watch', label: S.nav.watch, icon: 'seat' },
];

export function Brand({ compact = false }: { compact?: boolean }) {
  return (
    <span className={`brand${compact ? ' brand--compact' : ''}`}>
      <BrandMark size={compact ? 28 : 32} />
      <span className="brand__text">
        <span className="brand__name">{S.app.name}</span>
        <span className="brand__tag">{S.app.console}</span>
      </span>
    </span>
  );
}

function NavList({ active, onNavigate }: { active: NavKey | null; onNavigate?: () => void }) {
  return (
    <ul className="nav">
      {NAV.map((item) => (
        <li key={item.key}>
          <Link
            to={item.to}
            className="nav__link"
            aria-current={item.key === active ? 'page' : undefined}
            onClick={onNavigate}
          >
            <Icon name={item.icon} size={20} />
            <span>{item.label}</span>
          </Link>
        </li>
      ))}
    </ul>
  );
}

function Account() {
  const { user } = useSession();
  const { signOut } = useAuth();
  const [busy, setBusy] = useState(false);
  return (
    <div className="account">
      <div className="account__who">
        <span className="account__avatar" aria-hidden="true">
          {initial(user.displayName || user.username)}
        </span>
        <span className="account__text">
          <span className="visually-hidden">{S.nav.signedInAs} </span>
          <span className="account__name">{user.displayName}</span>
          <span className="account__username">@{user.username}</span>
        </span>
      </div>
      <Button
        variant="ghost"
        size="sm"
        icon="logout"
        block
        className="account__signout"
        loading={busy}
        loadingLabel={S.nav.signingOut}
        onClick={async () => {
          setBusy(true);
          await signOut();
        }}
      >
        {S.nav.signOut}
      </Button>
    </div>
  );
}

function Drawer({ active, onClose }: { active: NavKey | null; onClose: () => void }) {
  const ref = useRef<HTMLDivElement>(null);
  useFocusTrap(ref, onClose);
  return createPortal(
    <div className="drawer-layer">
      <div className="drawer-layer__backdrop" aria-hidden="true" onClick={onClose} />
      <div ref={ref} id="nav-drawer" className="drawer" role="dialog" aria-modal="true" aria-label={S.nav.menu} tabIndex={-1}>
        <div className="drawer__header">
          <Brand compact />
          <Button variant="ghost" icon="close" iconOnly onClick={onClose}>
            {S.nav.closeMenu}
          </Button>
        </div>
        <nav aria-label={S.nav.label} className="drawer__nav">
          <NavList active={active} onNavigate={onClose} />
        </nav>
        <div className="drawer__footer">
          <Account />
        </div>
      </div>
    </div>,
    document.body,
  );
}

/** The signed-in layout: navigation rail on desktop, top bar and menu on small screens. */
export function Shell({ active, children }: { active: NavKey | null; children: ReactNode }) {
  const [menuOpen, setMenuOpen] = useState(false);
  const { pathname } = useLocation();
  const firstRender = useRef(true);

  useEffect(() => {
    if (firstRender.current) {
      firstRender.current = false;
      return;
    }
    // After navigation, start reading and tabbing at the new page's title.
    if (document.scrollingElement) document.scrollingElement.scrollTop = 0;
    document.getElementById('page-title')?.focus({ preventScroll: true });
  }, [pathname]);

  return (
    <div className="shell">
      <a href="#main" className="skip-link">
        {S.app.skipToContent}
      </a>
      <header className="topbar">
        <Button
          variant="ghost"
          icon="menu"
          iconOnly
          className="topbar__menu"
          aria-expanded={menuOpen}
          aria-controls="nav-drawer"
          aria-haspopup="dialog"
          onClick={() => setMenuOpen(true)}
        >
          {S.nav.openMenu}
        </Button>
        <Link to="/" className="topbar__brand">
          <Brand compact />
        </Link>
      </header>
      <aside className="rail">
        <Link to="/" className="rail__brand">
          <Brand />
        </Link>
        <nav aria-label={S.nav.label} className="rail__nav">
          <NavList active={active} />
        </nav>
        <div className="rail__footer">
          <Account />
        </div>
      </aside>
      {menuOpen ? <Drawer active={active} onClose={() => setMenuOpen(false)} /> : null}
      <main id="main" className="shell__main" tabIndex={-1}>
        <div className="shell__content">{children}</div>
      </main>
    </div>
  );
}

/** The layout of the pages before sign-in. */
export function AuthLayout({ children }: { children: ReactNode }) {
  const watch = useAuth().forWatch();
  useWatchTheme(watch);
  return (
    <div className="auth">
      <main className="auth__main" id="main">
        <div className="auth__brand">
          {watch ? (
            <span className="watch-brand">
              <WatchMark />
              {S.watch.name}
            </span>
          ) : (
            <Brand />
          )}
        </div>
        <div className="auth__card">{children}</div>
        <p className="auth__footer">{S.app.footerNotice}</p>
      </main>
    </div>
  );
}
