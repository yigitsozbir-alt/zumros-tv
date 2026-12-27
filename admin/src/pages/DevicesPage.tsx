import { useState } from 'react';
import { LoadError } from '../components/Alert';
import { Card, EmptyState } from '../components/Card';
import { PageHeader } from '../components/PageHeader';
import { Segmented } from '../components/Segmented';
import { Loading } from '../components/Spinner';
import { DeviceTable } from '../features/devices';
import { PairTvCard } from '../features/pairing';
import { api } from '../lib/api';
import { useResource } from '../lib/hooks';
import { S } from '../strings';
import './pages.css';

type Filter = 'active' | 'revoked' | 'all';

export function DevicesPage() {
  const devices = useResource((signal) => api.devices(signal).then((r) => r.devices), []);
  const users = useResource((signal) => api.users(signal).then((r) => r.users), []);
  const [filter, setFilter] = useState<Filter>('active');

  const all = devices.data ?? [];
  const active = all.filter((d) => d.revokedAt === null);
  const revoked = all.filter((d) => d.revokedAt !== null);
  const shown = filter === 'active' ? active : filter === 'revoked' ? revoked : all;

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
              <DeviceTable
                devices={shown}
                onRevoked={(gone) =>
                  devices.setData((list) => list?.map((d) => (d.id === gone.id ? { ...d, revokedAt: Date.now() } : d)))
                }
              />
            )}
          </Card>
        ) : null}
      </div>
    </>
  );
}
