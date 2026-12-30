import { Alert, LoadError } from '../components/Alert';
import { Badge } from '../components/Badge';
import { ButtonLink } from '../components/Button';
import { Card, EmptyState } from '../components/Card';
import { PageHeader } from '../components/PageHeader';
import { Loading } from '../components/Spinner';
import { OpenAccount, RecordedNote } from '../features/account';
import { DeviceTable } from '../features/devices';
import { StateBadge, UserActions } from '../features/users';
import { api } from '../lib/api';
import { useResource } from '../lib/hooks';
import { useSourceScope } from '../lib/source-scope';
import type { AdminUser } from '../lib/types';
import { S } from '../strings';
import { SourceList } from './SourcesPage';
import './pages.css';

/** An account opened by the administrator: its sources, its devices and what can be done with it. */
export function UserPage({ id }: { id: string }) {
  return <OpenAccount id={id}>{(user, change) => <Opened user={user} onChange={change} />}</OpenAccount>;
}

function Opened({ user, onChange }: { user: AdminUser; onChange: (part: Partial<AdminUser>) => void }) {
  const scope = useSourceScope();
  const answer = useResource((signal) => scope.api.list(signal), [user.id]);
  const devices = useResource(
    (signal) => api.devices(signal).then((r) => r.devices.filter((d) => d.userId === user.id && d.revokedAt === null)),
    [user.id, user.activeDevices === 0],
  );
  const query = `?userId=${encodeURIComponent(user.id)}`;
  return (
    <>
      <PageHeader
        title={user.displayName}
        back={{ to: '/users', label: S.users.title }}
        meta={
          <>
            <Badge tone="accent">{user.role === 'admin' ? S.users.roleAdmin : S.users.roleUser}</Badge>
            <StateBadge user={user} />
            <Badge>@{user.username}</Badge>
          </>
        }
        actions={
          <ButtonLink to={`${scope.base}/new`} variant="primary" icon="plus">
            {S.sources.add}
          </ButtonLink>
        }
      />
      <div className="page-stack">
        <RecordedNote name={user.displayName} />
        <Card title={S.account.actions}>
          <div className="row-actions row-actions--start">
            <UserActions user={user} onChange={onChange} />
            <ButtonLink to={`/diagnostics${query}`} size="sm" variant="ghost" icon="diagnostics">
              {S.account.reports}
            </ButtonLink>
            <ButtonLink to={`/audit${query}`} size="sm" variant="ghost" icon="audit">
              {S.account.accesses}
            </ButtonLink>
          </div>
        </Card>
        {answer.data && answer.data.shared.length > 0 ? (
          <Alert tone="info">
            {answer.data.shared.map((source) => (
              <p key={source.id}>{S.account.sharedNote(source.name)}</p>
            ))}
          </Alert>
        ) : null}
        <SourceList
          sources={{
            data: answer.data?.sources,
            error: answer.error,
            reload: answer.reload,
            setData: (update) => answer.setData((a) => (a ? { ...a, sources: update(a.sources) ?? [] } : a)),
          }}
        />
        <Card flush title={S.devices.title}>
          {devices.error && !devices.data ? <LoadError error={devices.error} onRetry={devices.reload} /> : null}
          {!devices.data && !devices.error ? <Loading label={S.app.loading} /> : null}
          {devices.data?.length === 0 ? <EmptyState icon="devices" title={S.devices.emptyActive} /> : null}
          {devices.data && devices.data.length > 0 ? (
            <DeviceTable
              ofOne
              devices={devices.data}
              onRevoked={(gone) => {
                devices.setData((list) => list?.filter((d) => d.id !== gone.id));
                onChange({ activeDevices: Math.max(0, user.activeDevices - 1) });
              }}
            />
          ) : null}
        </Card>
      </div>
    </>
  );
}
