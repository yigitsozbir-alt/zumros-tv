import { useState } from 'react';
import { useAuth } from '../auth/AuthContext';
import { LoadError } from '../components/Alert';
import { Badge } from '../components/Badge';
import { Button } from '../components/Button';
import { Card, EmptyState } from '../components/Card';
import { DataTable, type Column } from '../components/DataTable';
import { ConfirmDialog } from '../components/Dialog';
import { Icon, type IconName } from '../components/Icon';
import { PageHeader } from '../components/PageHeader';
import { RelativeTime } from '../components/RelativeTime';
import { Segmented } from '../components/Segmented';
import { Loading } from '../components/Spinner';
import { useToast } from '../components/Toast';
import { PairTvCard } from '../features/pairing';
import { api } from '../lib/api';
import { platformLabel } from '../lib/explain';
import { formatDateTime } from '../lib/format';
import { useResource } from '../lib/hooks';
import type { AdminDevice } from '../lib/types';
import { S } from '../strings';
import './pages.css';

type Filter = 'active' | 'revoked' | 'all';

const PLATFORM_ICONS: Record<string, IconName> = { 'android-tv': 'tv', 'android-phone': 'phone', web: 'globe' };

export function DevicesPage() {
  const auth = useAuth();
  const toast = useToast();
  const devices = useResource((signal) => api.devices(signal).then((r) => r.devices), []);
  const users = useResource((signal) => api.users(signal).then((r) => r.users), []);
  const [filter, setFilter] = useState<Filter>('active');
  const [revoking, setRevoking] = useState<AdminDevice | null>(null);

  const all = devices.data ?? [];
  const active = all.filter((d) => d.revokedAt === null);
  const revoked = all.filter((d) => d.revokedAt !== null);
  const shown = filter === 'active' ? active : filter === 'revoked' ? revoked : all;

  const columns: Column<AdminDevice>[] = [
    {
      key: 'device',
      header: S.devices.columnDevice,
      primary: true,
      render: (device) => (
        <span className="cell-with-icon">
          <span className="cell-icon">
            <Icon name={PLATFORM_ICONS[device.platform] ?? 'devices'} size={18} />
          </span>
          <span className="cell-title">
            <span className="cell-title__main">
              {device.name}
              {device.current ? <Badge tone="accent">{S.devices.thisBrowser}</Badge> : null}
            </span>
            <span className="cell-title__sub">{platformLabel(device.platform)}</span>
          </span>
        </span>
      ),
    },
    { key: 'user', header: S.devices.columnUser, render: (device) => `@${device.username}` },
    {
      key: 'version',
      header: S.devices.columnVersion,
      render: (device) => <span className="code-text">{device.appVersion}</span>,
    },
    { key: 'created', header: S.devices.columnCreated, render: (device) => <RelativeTime at={device.createdAt} /> },
    { key: 'seen', header: S.devices.columnLastSeen, render: (device) => <RelativeTime at={device.lastSeenAt} /> },
    {
      key: 'state',
      header: S.devices.columnState,
      render: (device) =>
        device.revokedAt === null ? (
          <Badge tone="success" dot>
            {S.devices.stateActive}
          </Badge>
        ) : (
          <span title={formatDateTime(device.revokedAt)}>
            <Badge>{S.devices.stateRevoked}</Badge>
          </span>
        ),
    },
    {
      key: 'actions',
      header: S.devices.columnActions,
      bareInCards: true,
      align: 'end',
      render: (device) =>
        device.revokedAt === null ? (
          <div className="row-actions">
            <Button
              size="sm"
              variant="danger-ghost"
              icon="ban"
              onClick={() => setRevoking(device)}
              aria-label={`${S.devices.revoke}: ${device.name}`}
            >
              {S.devices.revoke}
            </Button>
          </div>
        ) : null,
    },
  ];

  const emptyText = filter === 'active' ? S.devices.emptyActive : filter === 'revoked' ? S.devices.emptyRevoked : S.devices.emptyAll;

  return (
    <>
      <PageHeader title={S.devices.title} description={S.devices.lead} />
      <div className="page-stack">
        {users.data ? <PairTvCard users={users.data} onPaired={devices.reload} /> : null}
        {devices.error && !devices.data ? <LoadError error={devices.error} onRetry={devices.reload} /> : null}
        {!devices.data && !devices.error ? <Loading label={S.app.loading} /> : null}
        {devices.data ? (
          <Card flush>
            <div className="filters">
              <Segmented
                label={S.devices.filter}
                value={filter}
                onChange={setFilter}
                options={[
                  { value: 'active', label: S.devices.filterActive, count: active.length },
                  { value: 'revoked', label: S.devices.filterRevoked, count: revoked.length },
                  { value: 'all', label: S.devices.filterAll, count: all.length },
                ]}
              />
            </div>
            {shown.length === 0 ? (
              <EmptyState icon="devices" title={S.devices.emptyTitle}>
                {emptyText}
              </EmptyState>
            ) : (
              <DataTable
                caption={S.devices.title}
                columns={columns}
                rows={shown}
                rowKey={(d) => d.id}
                rowClassName={(d) => (d.revokedAt !== null ? 'row--muted' : undefined)}
              />
            )}
          </Card>
        ) : null}
      </div>
      <ConfirmDialog
        open={revoking !== null}
        title={revoking ? S.devices.revokeTitle(revoking.name) : ''}
        body={revoking?.current ? S.devices.revokeCurrentBody : S.devices.revokeBody}
        confirmLabel={S.devices.revokeConfirm}
        onClose={() => setRevoking(null)}
        onConfirm={async () => {
          if (!revoking) return;
          await api.revokeDevice(revoking.id);
          toast.success(S.devices.revokedToast(revoking.name));
          if (revoking.current) {
            auth.sessionEnded();
            return;
          }
          const now = Date.now();
          devices.setData((list) => list?.map((d) => (d.id === revoking.id ? { ...d, revokedAt: now } : d)));
          setRevoking(null);
        }}
      />
    </>
  );
}
