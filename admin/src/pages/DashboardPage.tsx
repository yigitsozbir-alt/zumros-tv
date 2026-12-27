import { useState, type ReactNode } from 'react';
import { LoadError } from '../components/Alert';
import { Badge } from '../components/Badge';
import { Button, ButtonLink } from '../components/Button';
import { Card, EmptyState } from '../components/Card';
import { Icon, type IconName } from '../components/Icon';
import { PageHeader } from '../components/PageHeader';
import { RelativeTime } from '../components/RelativeTime';
import { Loading } from '../components/Spinner';
import { SigninCodeDialog } from '../features/codes';
import { api, sourcesOf } from '../lib/api';
import { auditActionLabel, eventKindLabel, eventKindTone, explainDeviceCode } from '../lib/explain';
import { formatNumber } from '../lib/format';
import { useResource } from '../lib/hooks';
import { Link } from '../lib/router';
import type { AdminUser, AuditEntry, AdminEvent } from '../lib/types';
import { S } from '../strings';
import './DashboardPage.css';
import './pages.css';

function Stat({
  icon,
  label,
  value,
  unit,
  detail,
  to,
}: {
  icon: IconName;
  label: string;
  value: string;
  unit: string;
  detail: ReactNode;
  to: string;
}) {
  return (
    <Link to={to} className="stat">
      <span className="stat__head">
        <span className="stat__icon">
          <Icon name={icon} size={18} />
        </span>
        <span className="stat__label">{label}</span>
      </span>
      <span className="stat__value">
        {value} <span className="stat__unit">{unit}</span>
      </span>
      <span className="stat__detail">{detail}</span>
    </Link>
  );
}

export function DashboardPage() {
  const dashboard = useResource((signal) => api.dashboard(signal), []);
  // Names for the source ids in error reports; the dashboard works without them.
  const sources = useResource((signal) => sourcesOf(null).list(signal).catch(() => ({ sources: [] })), []);
  const [codeFor, setCodeFor] = useState<AdminUser[] | null>(null);
  const [loadingUsers, setLoadingUsers] = useState(false);
  const sourceNames = new Map((sources.data?.sources ?? []).map((s) => [s.id, s.name]));

  const openSigninCode = async () => {
    setLoadingUsers(true);
    try {
      const { users } = await api.users();
      setCodeFor(users);
    } catch {
      setCodeFor([]);
    } finally {
      setLoadingUsers(false);
    }
  };

  const data = dashboard.data;
  return (
    <>
      <PageHeader
        title={S.dashboard.title}
        description={S.dashboard.lead}
        actions={
          <>
            <Button variant="secondary" icon="key" onClick={openSigninCode} loading={loadingUsers}>
              {S.dashboard.createSigninCode}
            </Button>
            <ButtonLink to="/sources/new" variant="primary" icon="plus">
              {S.dashboard.addSource}
            </ButtonLink>
          </>
        }
      />
      {dashboard.error && !data ? <LoadError error={dashboard.error} onRetry={dashboard.reload} /> : null}
      {!data && !dashboard.error ? <Loading label={S.app.loading} /> : null}
      {data ? (
        <div className="page-stack">
          <section className="stats" aria-label={S.dashboard.title}>
            <Stat
              icon="users"
              label={S.dashboard.users}
              value={formatNumber(data.users.total)}
              unit={S.dashboard.totalLabel}
              detail={S.dashboard.usersDisabled(data.users.disabled)}
              to="/users"
            />
            <Stat
              icon="devices"
              label={S.dashboard.devices}
              value={formatNumber(data.devices.active)}
              unit={S.dashboard.activeLabel}
              detail={S.dashboard.devicesRevoked(data.devices.revoked)}
              to="/devices"
            />
            <Stat
              icon="sources"
              label={S.dashboard.sources}
              value={formatNumber(data.sources.enabled)}
              unit={S.dashboard.enabledLabel}
              detail={S.dashboard.sourcesDisabled(data.sources.disabled)}
              to="/sources"
            />
            <div className="stat stat--static">
              <span className="stat__head">
                <span className="stat__icon">
                  <Icon name="clock" size={18} />
                </span>
                <span className="stat__label">{S.dashboard.activity}</span>
              </span>
              <dl className="stat__list">
                <div>
                  <dt>{S.dashboard.lastCatalogChange}</dt>
                  <dd>
                    <RelativeTime at={data.lastCatalogChangeAt} />
                  </dd>
                </div>
                <div>
                  <dt>{S.dashboard.lastDeviceSeen}</dt>
                  <dd>
                    <RelativeTime at={data.lastDeviceSeenAt} />
                  </dd>
                </div>
              </dl>
            </div>
          </section>
          <div className="two-column">
            <Card
              flush
              title={S.dashboard.recentErrors}
              titleId="recent-errors"
              actions={
                <ButtonLink to="/diagnostics" size="sm" variant="ghost" trailingIcon="chevronRight">
                  {S.common.viewAll}
                </ButtonLink>
              }
            >
              {data.recentErrors.length === 0 ? (
                <EmptyState icon="checkCircle" title={S.dashboard.recentErrorsEmpty} />
              ) : (
                <ul className="feed">
                  {data.recentErrors.map((event) => (
                    <ErrorItem key={event.id} event={event} sourceName={event.sourceId ? sourceNames.get(event.sourceId) : undefined} />
                  ))}
                </ul>
              )}
            </Card>
            <Card
              flush
              title={S.dashboard.recentAudit}
              titleId="recent-audit"
              actions={
                <ButtonLink to="/audit" size="sm" variant="ghost" trailingIcon="chevronRight">
                  {S.common.viewAll}
                </ButtonLink>
              }
            >
              {data.recentAudit.length === 0 ? (
                <EmptyState icon="audit" title={S.dashboard.recentAuditEmpty} />
              ) : (
                <ul className="feed">
                  {data.recentAudit.map((entry) => (
                    <AuditItem key={entry.id} entry={entry} />
                  ))}
                </ul>
              )}
            </Card>
          </div>
        </div>
      ) : null}
      {codeFor ? <SigninCodeDialog target={{ kind: 'pick', users: codeFor }} onClose={() => setCodeFor(null)} /> : null}
    </>
  );
}

function ErrorItem({ event, sourceName }: { event: AdminEvent; sourceName?: string }) {
  const explanation = explainDeviceCode(event.code);
  return (
    <li className="feed__item">
      <div className="feed__main">
        <div className="feed__title">
          <Badge tone={eventKindTone(event.kind)}>{eventKindLabel(event.kind)}</Badge>
          {event.code ? <span className="code-text">{event.code}</span> : null}
        </div>
        {explanation ? <p className="feed__text">{explanation}</p> : null}
        <p className="feed__meta">
          {[sourceName, event.username, event.deviceName].filter(Boolean).join(' · ')}
        </p>
      </div>
      <span className="feed__time">
        <RelativeTime at={event.at} />
      </span>
    </li>
  );
}

function AuditItem({ entry }: { entry: AuditEntry }) {
  const name = typeof entry.detail?.name === 'string' ? entry.detail.name : null;
  return (
    <li className="feed__item">
      <div className="feed__main">
        <p className="feed__title">{auditActionLabel(entry.action)}</p>
        <p className="feed__meta">
          {[entry.actor ? `@${entry.actor.username}` : S.audit.anonymous, name].filter(Boolean).join(' · ')}
        </p>
      </div>
      <span className="feed__time">
        <RelativeTime at={entry.at} />
      </span>
    </li>
  );
}
