import { useState } from 'react';
import { LoadError } from '../components/Alert';
import { Badge } from '../components/Badge';
import { Card, EmptyState } from '../components/Card';
import { DataTable, type Column } from '../components/DataTable';
import { SelectField } from '../components/Field';
import { PageHeader } from '../components/PageHeader';
import { RelativeTime } from '../components/RelativeTime';
import { Loading } from '../components/Spinner';
import { RecordedNote } from '../features/account';
import { AccountFilter, useAccountFilter } from '../features/account-filter';
import { LoadMore, usePaged } from '../features/paging';
import { api, sourcesOf } from '../lib/api';
import { eventKindLabel, eventKindTone, explainDeviceCode } from '../lib/explain';
import { formatNumber } from '../lib/format';
import { useResource } from '../lib/hooks';
import type { AdminEvent } from '../lib/types';
import { S } from '../strings';
import './pages.css';

const KINDS = ['playback_error', 'playlist_error', 'playlist_loaded'];

function EventDetail({ event }: { event: AdminEvent }) {
  const explanation = explainDeviceCode(event.code);
  const stats = event.stats;
  return (
    <span className="stack-xs">
      {event.code ? (
        <span>
          <span className="code-text">{event.code}</span>
          {explanation ? <span className="muted"> · {explanation}</span> : null}
        </span>
      ) : null}
      {stats && typeof stats.channels === 'number' ? (
        <span>
          {S.diagnostics.stats(formatNumber(stats.channels), formatNumber(stats.categories ?? 0))}
          {stats.skipped ? <span className="muted"> · {S.diagnostics.skipped(formatNumber(stats.skipped))}</span> : null}
          {stats.truncated ? <span className="warning-text"> · {S.diagnostics.truncated}</span> : null}
        </span>
      ) : null}
      {event.channelKey ? (
        <span className="muted break-anywhere">
          {S.diagnostics.channel}: <span className="code-text">{event.channelKey}</span>
        </span>
      ) : null}
      {event.detail ? <span className="muted break-anywhere">{event.detail}</span> : null}
    </span>
  );
}

export function DiagnosticsPage() {
  const [kind, setKind] = useState('');
  const [sourceId, setSourceId] = useState('');
  const { userId, account, users } = useAccountFilter();
  const sources = useResource((signal) => sourcesOf(null).list(signal).then((r) => r.sources), []);
  const events = usePaged(
    (before, signal) =>
      api
        .diagnostics({ kind: kind || undefined, sourceId: (!userId && sourceId) || undefined, userId: userId || undefined, before }, signal)
        .then((r) => ({ items: r.events, nextBefore: r.nextBefore })),
    [kind, sourceId, userId],
  );
  const names = new Map((sources.data ?? []).map((s) => [s.id, s.name]));

  const columns: Column<AdminEvent>[] = [
    {
      key: 'time',
      header: S.diagnostics.columnTime,
      className: 'nowrap',
      render: (event) => <RelativeTime at={event.at} />,
    },
    {
      key: 'kind',
      header: S.diagnostics.columnKind,
      primary: true,
      render: (event) => <Badge tone={eventKindTone(event.kind)}>{eventKindLabel(event.kind)}</Badge>,
    },
    {
      key: 'source',
      header: S.diagnostics.columnSource,
      render: (event) =>
        event.sourceId
          ? (event.sourceName ?? names.get(event.sourceId) ?? <span className="muted">{S.diagnostics.unknownSource}</span>)
          : S.common.none,
    },
    {
      key: 'device',
      header: S.diagnostics.columnDevice,
      render: (event) => (
        <span className="cell-title">
          <span>{event.deviceName}</span>
          <span className="cell-title__sub">@{event.username}</span>
        </span>
      ),
    },
    { key: 'detail', header: S.diagnostics.columnDetail, className: 'table__cell--wrap', render: (event) => <EventDetail event={event} /> },
  ];

  const filtered = kind !== '' || sourceId !== '' || userId !== '';
  return (
    <>
      <PageHeader title={S.diagnostics.title} description={S.diagnostics.lead} />
      {account ? (
        <div className="page-note">
          <RecordedNote name={account.displayName} />
        </div>
      ) : null}
      <Card flush>
        <div className="filters" role="group" aria-label={S.diagnostics.filters}>
          <SelectField
            label={S.diagnostics.kind}
            value={kind}
            onChange={setKind}
            options={[{ value: '', label: S.diagnostics.allKinds }, ...KINDS.map((k) => ({ value: k, label: eventKindLabel(k) }))]}
          />
          <AccountFilter label={S.diagnostics.account} all={S.diagnostics.allAccounts} userId={userId} users={users} />
          {userId ? null : (
            <SelectField
              label={S.diagnostics.source}
              value={sourceId}
              onChange={setSourceId}
              options={[
                { value: '', label: S.diagnostics.allSources },
                ...(sources.data ?? []).map((s) => ({ value: s.id, label: s.name })),
              ]}
            />
          )}
        </div>
        {events.status === 'loading' ? <Loading label={S.app.loading} /> : null}
        {events.status === 'error' ? (
          <div className="card-padding">
            <LoadError error={events.error} onRetry={events.reload} />
          </div>
        ) : null}
        {events.status === 'ready' && events.items.length === 0 ? (
          <EmptyState icon="diagnostics" title={S.diagnostics.emptyTitle}>
            {filtered ? S.diagnostics.emptyFiltered : S.diagnostics.emptyBody}
          </EmptyState>
        ) : null}
        {events.status === 'ready' && events.items.length > 0 ? (
          <>
            <DataTable caption={S.diagnostics.title} columns={columns} rows={events.items} rowKey={(e) => e.id} />
            <LoadMore
              hasMore={events.nextBefore !== null}
              loading={events.loadingMore}
              error={events.moreError}
              onLoadMore={events.loadMore}
            />
          </>
        ) : null}
      </Card>
    </>
  );
}
