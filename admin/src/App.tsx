import { useEffect, type ComponentType, type ReactNode } from 'react';
import { AuthProvider, useAuth, useSession } from './auth/AuthContext';
import { LoadError } from './components/Alert';
import { ButtonLink } from './components/Button';
import { Card, EmptyState } from './components/Card';
import { PageHeader } from './components/PageHeader';
import { AuthLayout, Shell, type NavKey } from './components/Shell';
import { Loading } from './components/Spinner';
import { ToastProvider } from './components/Toast';
import { OpenAccount } from './features/account';
import { matchPath, navigate, Redirect, useLocation } from './lib/router';
import { AcceptInvitePage } from './pages/AcceptInvitePage';
import { AuditPage } from './pages/AuditPage';
import { CodeSignInPage } from './pages/CodeSignInPage';
import { DashboardPage } from './pages/DashboardPage';
import { DevicesPage } from './pages/DevicesPage';
import { DiagnosticsPage } from './pages/DiagnosticsPage';
import { SettingsPage } from './pages/SettingsPage';
import { SetupPage } from './pages/SetupPage';
import { SignInPage } from './pages/SignInPage';
import { SourceCreatePage, SourceEditPage } from './pages/SourceFormPages';
import { SourcesPage } from './pages/SourcesPage';
import { UserPage } from './pages/UserPage';
import { UsersPage } from './pages/UsersPage';
import { S } from './strings';
import { AccountPage, PasswordPage } from './watch/AccountPage';
import { FriendsPage } from './watch/FriendsPage';
import { NewRoomPage } from './watch/NewRoomPage';
import { RoomPage } from './watch/RoomPage';
import { RoomsPage } from './watch/RoomsPage';
import { WatchShell, type WatchTab } from './watch/WatchShell';

const PUBLIC_ROUTES: Record<string, ComponentType> = {
  '/sign-in': SignInPage,
  '/setup': SetupPage,
  '/invite': AcceptInvitePage,
  '/code': CodeSignInPage,
};

interface PrivateRoute {
  path: string;
  nav: NavKey | null;
  render: (params: Record<string, string>) => ReactNode;
}

// Order matters: "/sources/new" before "/sources/:id".
const PRIVATE_ROUTES: PrivateRoute[] = [
  { path: '/', nav: 'dashboard', render: () => <DashboardPage /> },
  { path: '/sources', nav: 'sources', render: () => <SourcesPage /> },
  { path: '/sources/new', nav: 'sources', render: () => <SourceCreatePage /> },
  { path: '/sources/:id', nav: 'sources', render: (p) => <SourceEditPage key={p.id} id={p.id as string} /> },
  { path: '/users', nav: 'users', render: () => <UsersPage /> },
  { path: '/users/:id', nav: 'users', render: (p) => <UserPage key={p.id} id={p.id as string} /> },
  {
    path: '/users/:id/sources/new',
    nav: 'users',
    render: (p) => <OpenAccount id={p.id as string}>{() => <SourceCreatePage />}</OpenAccount>,
  },
  {
    path: '/users/:id/sources/:sourceId',
    nav: 'users',
    render: (p) => (
      <OpenAccount key={p.sourceId} id={p.id as string}>
        {() => <SourceEditPage id={p.sourceId as string} />}
      </OpenAccount>
    ),
  },
  { path: '/devices', nav: 'devices', render: () => <DevicesPage /> },
  { path: '/diagnostics', nav: 'diagnostics', render: () => <DiagnosticsPage /> },
  { path: '/audit', nav: 'audit', render: () => <AuditPage /> },
  { path: '/settings', nav: 'settings', render: () => <SettingsPage /> },
];

// Watch Party, for every account; a room (`tab` null) takes the whole screen.
const WATCH_ROUTES: { path: string; tab: WatchTab | null; render: (params: Record<string, string>) => ReactNode }[] = [
  { path: '/watch', tab: 'rooms', render: () => <RoomsPage /> },
  { path: '/watch/new', tab: 'rooms', render: () => <NewRoomPage /> },
  { path: '/watch/room/:id', tab: null, render: (p) => <RoomPage key={p.id} id={p.id as string} /> },
  { path: '/watch/friends', tab: 'friends', render: () => <FriendsPage /> },
  { path: '/watch/account', tab: 'account', render: () => <AccountPage /> },
  { path: '/watch/password', tab: 'account', render: () => <PasswordPage /> },
  { path: '/watch/sources', tab: 'account', render: () => <SourcesPage /> },
  { path: '/watch/sources/new', tab: 'account', render: () => <SourceCreatePage /> },
  { path: '/watch/sources/:id', tab: 'account', render: (p) => <SourceEditPage key={p.id} id={p.id as string} /> },
];

function NotFoundPage() {
  return (
    <>
      <PageHeader title={S.errors.pageNotFoundTitle} />
      <Card>
        <EmptyState
          icon="alertCircle"
          title={S.errors.pageNotFoundTitle}
          action={
            <ButtonLink to="/" variant="primary">
              {S.errors.goToDashboard}
            </ButtonLink>
          }
        >
          {S.errors.pageNotFoundBody}
        </EmptyState>
      </Card>
    </>
  );
}

function RedirectToSignIn({ from }: { from: string }) {
  const { rememberReturnTo } = useAuth();
  useEffect(() => {
    rememberReturnTo(from);
    navigate('/sign-in', { replace: true });
  }, [from, rememberReturnTo]);
  return null;
}

function Routes() {
  const { pathname, search } = useLocation();
  const auth = useAuth();

  const Public = PUBLIC_ROUTES[pathname];
  if (Public) return <Public />;

  if (auth.state.status === 'checking') {
    return (
      <AuthLayout>
        <Loading label={S.app.loading} />
      </AuthLayout>
    );
  }
  if (auth.state.status === 'error') {
    return (
      <AuthLayout>
        <div className="auth-heading">
          <h1>{S.errors.startupTitle}</h1>
        </div>
        <LoadError error={auth.state.error} onRetry={auth.retry} />
      </AuthLayout>
    );
  }
  if (auth.state.status === 'signed-out') return <RedirectToSignIn from={pathname + search} />;

  return <SignedIn pathname={pathname} />;
}

function SignedIn({ pathname }: { pathname: string }) {
  const { user } = useSession();
  if (pathname === '/watch' || pathname.startsWith('/watch/')) {
    for (const route of WATCH_ROUTES) {
      const params = matchPath(route.path, pathname);
      if (params) return <WatchShell tab={route.tab}>{route.render(params)}</WatchShell>;
    }
    return <Redirect to="/watch" />;
  }
  // The panel is the administrator's; the server refuses everyone else there in any case.
  if (user.role !== 'admin') return <Redirect to={pathname.startsWith('/sources') ? `/watch${pathname}` : '/watch'} />;
  for (const route of PRIVATE_ROUTES) {
    const params = matchPath(route.path, pathname);
    if (params) return <Shell active={route.nav}>{route.render(params)}</Shell>;
  }
  return (
    <Shell active={null}>
      <NotFoundPage />
    </Shell>
  );
}

export function App() {
  return (
    <ToastProvider>
      <AuthProvider>
        <Routes />
      </AuthProvider>
    </ToastProvider>
  );
}
