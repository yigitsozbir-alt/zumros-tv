import { LoadError } from '../components/Alert';
import { Card, EmptyState } from '../components/Card';
import { DataTable, type Column } from '../components/DataTable';
import { PageHeader } from '../components/PageHeader';
import { RelativeTime } from '../components/RelativeTime';
import { Loading } from '../components/Spinner';
import { AccountFilter, useAccountFilter } from '../features/account-filter';
import { LoadMore, usePaged } from '../features/paging';
import { api } from '../lib/api';
import { auditActionLabel } from '../lib/explain';
import type { AuditEntry } from '../lib/types';
import { S } from '../strings';
import './pages.css';

function formatValue(value: unknown): string {
  if (value === null || value === undefined) return S.common.none;
  if (typeof value === 'string') return value;
  if (typeof value === 'number' || typeof value === 'boolean') return String(value);
  const text = JSON.stringify(value);
  return text.length > 120 ? `${text.slice(0, 117)}…` : text;
}

function Target({ entry }: { entry: AuditEntry }) {
  if (!entry.targetType) return <span className="muted">{S.common.none}</span>;
  const type = S.audit.targetTypes[entry.targetType] ?? entry.targetType;
  const name = typeof entry.detail?.name === 'string' ? entry.detail.name : null;
  const username = typeof entry.detail?.username === 'string' ? `@${entry.detail.username}` : null;
  return (
    <span className="cell-title">
      <span>{name ?? username ?? type}</span>
      {name || username ? <span className="cell-title__sub">{type}</span> : null}
    </span>
  );
}

function Detail({ entry }: { entry: AuditEntry }) {
  const pairs = Object.entries(entry.detail ?? {}).filter(([key]) => key !== 'name');
  if (pairs.length === 0) return <span className="muted">{S.common.none}</span>;
  return (
    <span className="kv-inline">
      {pairs.map(([key, value]) => (
        <span key={key}>
          {key} <b>{formatValue(value)}</b>
        </span>
      ))}
    </span>
  );
}

export function AuditPage() {
  const { userId, users } = useAccountFilter();
  const entries = usePaged(
    (before, signal) =>
      api.audit({ userId: userId || undefined, before }, signal).then((r) => ({ items: r.entries, nextBefore: r.nextBefore })),
    [userId],
  );

  const columns: Column<AuditEntry>[] = [
    { key: 'time', header: S.audit.columnTime, className: 'nowrap', render: (e) => <RelativeTime at={e.at} /> },
    {
      key: 'action',
      header: S.audit.columnAction,
      primary: true,
      render: (e) => (
        <span className="cell-title">
          <span className="cell-title__main">{auditActionLabel(e.action)}</span>
          <span className="cell-title__sub code-text">{e.action}</span>
        </span>
      ),
    },
    {
      key: 'actor',
      header: S.audit.columnActor,
      render: (e) => (
        <span className="cell-title">
          {e.actor ? <span>@{e.actor.username}</span> : <span className="muted">{S.audit.anonymous}</span>}
          {e.account ? <span className="cell-title__sub">{S.audit.inAccount(e.account.username ?? e.account.userId)}</span> : null}
        </span>
      ),
    },
    { key: 'target', header: S.audit.columnTarget, className: 'table__cell--wrap', render: (e) => <Target entry={e} /> },
    { key: 'detail', header: S.audit.columnDetail, className: 'table__cell--wrap', render: (e) => <Detail entry={e} /> },
  ];

  return (
    <>
      <PageHeader title={S.audit.title} description={S.audit.lead} />
      <Card flush>
        <div className="filters" role="group" aria-label={S.diagnostics.filters}>
          <AccountFilter label={S.audit.account} all={S.audit.allEntries} userId={userId} users={users} />
        </div>
        {entries.status === 'loading' ? <Loading label={S.app.loading} /> : null}
        {entries.status === 'error' ? (
          <div className="card-padding">
            <LoadError error={entries.error} onRetry={entries.reload} />
          </div>
        ) : null}
        {entries.status === 'ready' && entries.items.length === 0 ? (
          <EmptyState icon="audit" title={S.audit.emptyTitle}>
            {userId ? S.audit.emptyAccount : S.audit.emptyBody}
          </EmptyState>
        ) : null}
        {entries.status === 'ready' && entries.items.length > 0 ? (
          <>
            <DataTable caption={S.audit.title} columns={columns} rows={entries.items} rowKey={(e) => e.id} />
            <LoadMore
              hasMore={entries.nextBefore !== null}
              loading={entries.loadingMore}
              error={entries.moreError}
              onLoadMore={entries.loadMore}
            />
          </>
        ) : null}
      </Card>
    </>
  );
}
