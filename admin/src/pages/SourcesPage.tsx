import { useCallback, useEffect, useRef, useState } from 'react';
import { useSession } from '../auth/AuthContext';
import { Alert, LoadError } from '../components/Alert';
import { Button, ButtonLink } from '../components/Button';
import { Card, EmptyState } from '../components/Card';
import { ConfirmDialog } from '../components/Dialog';
import { Switch } from '../components/Field';
import { Icon } from '../components/Icon';
import { PageHeader } from '../components/PageHeader';
import { RelativeTime } from '../components/RelativeTime';
import { Loading } from '../components/Spinner';
import { useToast } from '../components/Toast';
import {
  EnabledBadge,
  KindBadge,
  LastErrorSummary,
  LastTestSummary,
  TestResultAlert,
  useSourceTests,
} from '../features/sources';
import { SharedSources } from '../features/shared-sources';
import { useArea } from '../lib/area';
import { describeError } from '../lib/errors';
import { formatNumber } from '../lib/format';
import { useResource, type Resource } from '../lib/hooks';
import { Link } from '../lib/router';
import { useSourceScope } from '../lib/source-scope';
import type { SharedRef, Source, SourceTest } from '../lib/types';
import { S } from '../strings';
import './pages.css';
import './SourcesPage.css';

type Busy = 'toggle' | 'refresh';

/** The signed-in account's own sources. */
export function SourcesPage() {
  const { api, base } = useSourceScope();
  const area = useArea();
  const { user } = useSession();
  const [shared, setShared] = useState<SharedRef[]>([]);
  const sources = useResource(async (signal) => {
    const answer = await api.list(signal);
    setShared(answer.shared);
    return answer.sources;
  }, []);
  return (
    <>
      <PageHeader
        title={S.sources.title}
        back={area === 'watch' ? { to: '/watch/account', label: S.watch.account } : undefined}
        description={user.role === 'admin' ? S.sources.leadAdmin : S.sources.lead}
        actions={
          <ButtonLink to={`${base}/new`} variant="primary" icon="plus">
            {S.sources.add}
          </ButtonLink>
        }
      />
      {user.role === 'admin' && area === 'panel' ? <SharedSources onGiven={sources.reload} /> : null}
      {user.role !== 'admin' && shared.length > 0 ? (
        <Alert tone="info">
          {shared.map((source) => (
            <p key={source.id}>{S.sources.sharedNote(source.name)}</p>
          ))}
        </Alert>
      ) : null}
      <SourceList sources={sources} />
    </>
  );
}

/** The sources of the account in scope, with their order, state, tests and actions. */
export function SourceList({ sources }: { sources: Pick<Resource<Source[]>, 'data' | 'error' | 'reload' | 'setData'> }) {
  const { api, base, account } = useSourceScope();
  const toast = useToast();
  const [busy, setBusy] = useState<Record<string, Busy | undefined>>({});
  const [moving, setMoving] = useState(false);
  const [deleting, setDeleting] = useState<Source | null>(null);
  const refocus = useRef<{ id: string; direction: 'up' | 'down' } | null>(null);
  const listRef = useRef<HTMLUListElement>(null);

  const replace = useCallback(
    (source: Source) => sources.setData((list) => list?.map((s) => (s.id === source.id ? source : s))),
    [sources],
  );

  const onTested = useCallback(
    (sourceId: string, result: SourceTest) =>
      sources.setData((list) => list?.map((s) => (s.id === sourceId ? { ...s, lastTest: result } : s))),
    [sources],
  );
  const tests = useSourceTests(onTested);

  const withBusy = async (source: Source, kind: Busy, action: () => Promise<void>) => {
    setBusy((b) => ({ ...b, [source.id]: kind }));
    try {
      await action();
    } catch (error) {
      toast.error(describeError(error));
    } finally {
      setBusy((b) => ({ ...b, [source.id]: undefined }));
    }
  };

  const toggle = (source: Source) =>
    withBusy(source, 'toggle', async () => {
      const { source: updated } = await api.update(source.id, { enabled: !source.enabled });
      replace(updated);
      toast.success(updated.enabled ? S.sources.nowEnabled(updated.name) : S.sources.nowDisabled(updated.name));
    });

  const refresh = (source: Source) =>
    withBusy(source, 'refresh', async () => {
      const { source: updated } = await api.refresh(source.id);
      replace(updated);
      toast.success(S.sources.reloadRequested(updated.name));
    });

  /** Moves a source one place and writes the positions that changed, so the order is 0, 1, 2… */
  const move = async (index: number, direction: 'up' | 'down') => {
    const list = sources.data;
    if (!list) return;
    const target = direction === 'up' ? index - 1 : index + 1;
    if (target < 0 || target >= list.length) return;
    const order = [...list];
    const [moved] = order.splice(index, 1) as [Source];
    order.splice(target, 0, moved);
    setMoving(true);
    try {
      const updated = new Map<string, Source>();
      for (const [position, source] of order.entries()) {
        if (source.position !== position) {
          const { source: saved } = await api.update(source.id, { position });
          updated.set(saved.id, saved);
        }
      }
      sources.setData(() => order.map((s) => updated.get(s.id) ?? s));
      refocus.current = { id: moved.id, direction };
      toast.success(S.sources.moved(moved.name));
    } catch (error) {
      toast.error(describeError(error));
      sources.reload();
    } finally {
      setMoving(false);
    }
  };

  useEffect(() => {
    // Moving a focused button in the DOM can drop focus; put it back on the moved source.
    const pending = refocus.current;
    if (!pending || moving) return;
    refocus.current = null;
    const buttons = listRef.current?.querySelectorAll<HTMLButtonElement>(`[data-source="${pending.id}"] [data-move]`);
    if (!buttons) return;
    const [up, down] = [...buttons];
    const preferred = pending.direction === 'up' ? up : down;
    (preferred && !preferred.disabled ? preferred : pending.direction === 'up' ? down : up)?.focus();
  }, [sources.data, moving]);

  const list = sources.data;
  return (
    <>
      {sources.error && !list ? <LoadError error={sources.error} onRetry={sources.reload} /> : null}
      {!list && !sources.error ? <Loading label={S.app.loading} /> : null}
      {list && list.length === 0 ? (
        <Card>
          <EmptyState
            icon="sources"
            title={S.sources.emptyTitle}
            action={
              <ButtonLink to={`${base}/new`} variant="primary" icon="plus">
                {S.sources.add}
              </ButtonLink>
            }
          >
            {account ? S.account.noSources(account.displayName) : S.sources.emptyBody}
          </EmptyState>
        </Card>
      ) : null}
      {list && list.length > 0 ? (
        <ul className="sources" ref={listRef}>
          {list.map((source, index) => (
            <li key={source.id} className="source" data-source={source.id}>
              <div className="source__order">
                <Button
                  size="sm"
                  variant="ghost"
                  icon="arrowUp"
                  iconOnly
                  data-move="up"
                  disabled={index === 0 || moving}
                  onClick={() => move(index, 'up')}
                >
                  {S.sources.moveUp(source.name)}
                </Button>
                <span className="source__index" aria-hidden="true">
                  {index + 1}
                </span>
                <Button
                  size="sm"
                  variant="ghost"
                  icon="arrowDown"
                  iconOnly
                  data-move="down"
                  disabled={index === list.length - 1 || moving}
                  onClick={() => move(index, 'down')}
                >
                  {S.sources.moveDown(source.name)}
                </Button>
              </div>
              <div className="source__body">
                <div className="source__head">
                  <h2 className="source__name">
                    <Link to={`${base}/${encodeURIComponent(source.id)}`}>{source.name}</Link>
                  </h2>
                  <KindBadge kind={source.kind} />
                  <EnabledBadge enabled={source.enabled} />
                </div>
                <p className="source__meta">
                  <span className="source__host">
                    <Icon name="server" size={14} />
                    {source.display.host}
                  </span>
                  {source.display.username ? <span>{source.display.username}</span> : null}
                  <span>{S.sources.version(source.version)}</span>
                  <span>
                    {S.sources.updated} <RelativeTime at={source.updatedAt} />
                  </span>
                </p>
                <dl className="source__health">
                  <div>
                    <dt>{S.sources.channels}</dt>
                    <dd>
                      {typeof source.health?.channels === 'number' ? formatNumber(source.health.channels) : S.common.none}
                    </dd>
                  </div>
                  <div>
                    <dt>{S.sources.lastLoaded}</dt>
                    <dd>
                      <RelativeTime at={source.health?.lastLoadedAt} />
                    </dd>
                  </div>
                  <div>
                    <dt>{S.sources.lastError}</dt>
                    <dd>
                      <LastErrorSummary source={source} />
                    </dd>
                  </div>
                  <div>
                    <dt>{S.sources.lastTest}</dt>
                    <dd>
                      <LastTestSummary test={source.lastTest} />
                    </dd>
                  </div>
                </dl>
                {tests.results[source.id] ? (
                  <TestResultAlert state={tests.results[source.id]!} onDismiss={() => tests.dismiss(source.id)} />
                ) : null}
              </div>
              <div className="source__actions">
                <Switch
                  checked={source.enabled}
                  onChange={() => toggle(source)}
                  label={S.sources.enabledToggle(source.name)}
                  text={S.sources.enabled}
                  busy={busy[source.id] === 'toggle'}
                />
                <div className="source__buttons">
                  <Button
                    size="sm"
                    icon="zap"
                    onClick={() => tests.run(source.id)}
                    loading={tests.running[source.id]}
                    loadingLabel={S.sources.testing}
                    aria-label={`${S.sources.testConnectivity}: ${source.name}`}
                  >
                    {S.sources.test}
                  </Button>
                  <Button
                    size="sm"
                    icon="refresh"
                    onClick={() => refresh(source)}
                    loading={busy[source.id] === 'refresh'}
                    loadingLabel={S.sources.reloading}
                    aria-label={`${S.sources.reload}: ${source.name}`}
                  >
                    {S.sources.reload}
                  </Button>
                  <ButtonLink
                    size="sm"
                    variant="ghost"
                    icon="edit"
                    to={`${base}/${encodeURIComponent(source.id)}`}
                    aria-label={`${S.sources.edit}: ${source.name}`}
                  >
                    {S.sources.edit}
                  </ButtonLink>
                  <Button
                    size="sm"
                    variant="danger-ghost"
                    icon="trash"
                    onClick={() => setDeleting(source)}
                    aria-label={`${S.sources.delete}: ${source.name}`}
                  >
                    {S.sources.delete}
                  </Button>
                </div>
              </div>
            </li>
          ))}
        </ul>
      ) : null}
      <ConfirmDialog
        open={deleting !== null}
        title={deleting ? S.sources.deleteTitle(deleting.name) : ''}
        body={S.sources.deleteBody}
        confirmLabel={S.sources.deleteConfirm}
        onClose={() => setDeleting(null)}
        onConfirm={async () => {
          if (!deleting) return;
          await api.remove(deleting.id);
          sources.setData((list) => list?.filter((s) => s.id !== deleting.id));
          toast.success(S.sources.deleted(deleting.name));
          setDeleting(null);
        }}
      />
    </>
  );
}
