import { useState } from 'react';
import { useAuth } from '../auth/AuthContext';
import { Badge } from '../components/Badge';
import { Button } from '../components/Button';
import { DataTable, type Column } from '../components/DataTable';
import { ConfirmDialog } from '../components/Dialog';
import { Icon, type IconName } from '../components/Icon';
import { RelativeTime } from '../components/RelativeTime';
import { useToast } from '../components/Toast';
import { api } from '../lib/api';
import { platformLabel } from '../lib/explain';
import { formatDateTime } from '../lib/format';
import type { AdminDevice } from '../lib/types';
import { S } from '../strings';

const PLATFORM_ICONS: Record<string, IconName> = { 'android-tv': 'tv', 'android-phone': 'phone', web: 'globe' };

/** Devices with their state, and signing one out. `ofOne` leaves out whose they are. */
export function DeviceTable({
  devices,
  onRevoked,
  ofOne = false,
}: {
  devices: AdminDevice[];
  onRevoked: (device: AdminDevice) => void;
  ofOne?: boolean;
}) {
  const auth = useAuth();
  const toast = useToast();
  const [revoking, setRevoking] = useState<AdminDevice | null>(null);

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
    ...(ofOne ? [] : [{ key: 'user', header: S.devices.columnUser, render: (device: AdminDevice) => `@${device.username}` }]),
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

  return (
    <>
      <DataTable
        caption={S.devices.title}
        columns={columns}
        rows={devices}
        rowKey={(d) => d.id}
        rowClassName={(d) => (d.revokedAt !== null ? 'row--muted' : undefined)}
      />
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
          onRevoked(revoking);
          setRevoking(null);
        }}
      />
    </>
  );
}
