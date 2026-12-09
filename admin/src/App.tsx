import { useEffect, type ComponentType, type ReactNode } from 'react';
import { AuthProvider, useAuth } from './auth/AuthContext';
import { LoadError } from './components/Alert';
import { ButtonLink } from './components/Button';
import { Card, EmptyState } from './components/Card';
import { PageHeader } from './components/PageHeader';
import { AuthLayout, Shell, type NavKey } from './components/Shell';
import { Loading } from './components/Spinner';
import { ToastProvider } from './components/Toast';
import { matchPath, navigate, useLocation } from './lib/router';
import { AcceptInvitePage } from './pages/AcceptInvitePage';
import { AuditPage } from './pages/AuditPage';
import { DashboardPage } from './pages/DashboardPage';
import { DevicesPage } from './pages/DevicesPage';
import { DiagnosticsPage } from './pages/DiagnosticsPage';
import { SettingsPage } from './pages/SettingsPage';
import { SetupPage } from './pages/SetupPage';
import { SignInPage } from './pages/SignInPage';
import { SourceCreatePage, SourceEditPage } from './pages/SourceFormPages';
import { SourcesPage } from './pages/SourcesPage';
import { UsersPage } from './pages/UsersPage';
import { S } from './strings';

const PUBLIC_ROUTES: Record<string, ComponentType> = {
  '/sign-in': SignInPage,
  '/setup': SetupPage,
  '/invite': AcceptInvitePage,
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
  { path: '/devices', nav: 'devices', render: () => <DevicesPage /> },
  { path: '/diagnostics', nav: 'diagnostics', render: () => <DiagnosticsPage /> },
  { path: '/audit', nav: 'audit', render: () => <AuditPage /> },
  { path: '/settings', nav: 'settings', render: () => <SettingsPage /> },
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
