import { useCallback, useState } from 'react';
import { Alert, ErrorMessage } from '../components/Alert';
import { Badge } from '../components/Badge';
import { Details } from '../components/Card';
import { RelativeTime } from '../components/RelativeTime';
import { explainDeviceCode, outcomeExplanation, outcomeLabel, outcomeTone } from '../lib/explain';
import { formatNumber } from '../lib/format';
import { useSourceScope } from '../lib/source-scope';
import type { Source, SourceKind, SourceTest } from '../lib/types';
import { S } from '../strings';
import './sources.css';

export function KindBadge({ kind }: { kind: SourceKind }) {
  return <Badge tone="accent">{kind === 'xtream' ? S.sources.kindXtream : S.sources.kindM3u}</Badge>;
}

export function EnabledBadge({ enabled }: { enabled: boolean }) {
  return (
    <Badge tone={enabled ? 'success' : 'neutral'} dot>
      {enabled ? S.sources.enabled : S.sources.disabled}
    </Badge>
  );
}

const count = (value: number | null | undefined) =>
  value === null || value === undefined ? S.common.none : formatNumber(value);

export function LastTestSummary({ test }: { test: SourceTest | null }) {
  if (!test) return <span className="muted">{S.sources.notTested}</span>;
  return (
    <span className="test-summary">
      <Badge tone={outcomeTone(test.outcome)}>{outcomeLabel(test.outcome)}</Badge>
      {typeof test.latencyMs === 'number' ? <span>{S.sources.latency(test.latencyMs)}</span> : null}
      <span className="muted">
        <RelativeTime at={test.at} />
      </span>
    </span>
  );
}

export function LastErrorSummary({ source }: { source: Source }) {
  const code = source.health?.lastErrorCode;
  if (!code) return <span className="muted">{S.sources.noErrors}</span>;
  const explanation = explainDeviceCode(code);
  return (
    <span className="error-summary">
      <span className="code-text" title={explanation ?? undefined}>
        {code}
      </span>
      <span className="muted">
        <RelativeTime at={source.health?.lastErrorAt} fallback="" />
      </span>
    </span>
  );
}

/** Everything the devices' reports say about a source. */
export function HealthDetails({ source }: { source: Source }) {
  const health = source.health;
  if (!health) return <p className="muted">{S.sources.noReports}</p>;
  const explanation = explainDeviceCode(health.lastErrorCode);
  return (
    <Details
      items={[
        { label: S.sources.channels, value: count(health.channels) },
        { label: S.sources.categories, value: count(health.categories) },
        { label: S.sources.lastLoaded, value: <RelativeTime at={health.lastLoadedAt} /> },
        { label: S.sources.skipped, value: count(health.skipped) },
        {
          label: S.sources.truncated,
          value: health.truncated ? <span className="warning-text">{S.sources.truncatedYes}</span> : S.common.no,
        },
        { label: S.sources.reports, value: count(health.reports) },
        {
          label: S.sources.lastError,
          value: health.lastErrorCode ? (
            <span className="stack-xs">
              <span>
                <span className="code-text">{health.lastErrorCode}</span>{' '}
                <span className="muted">
                  <RelativeTime at={health.lastErrorAt} fallback="" />
                </span>
              </span>
              {explanation ? <span className="small muted">{explanation}</span> : null}
            </span>
          ) : (
            S.sources.noErrors
          ),
        },
      ]}
    />
  );
}

export type TestState = { result: SourceTest } | { error: unknown; id: number };

export function TestResultAlert({ state, onDismiss }: { state: TestState; onDismiss: () => void }) {
  if ('error' in state) return <ErrorMessage key={state.id} error={state.error} />;
  const result = state.result;
  const ok = result.outcome === 'ok';
  const tone = ok ? 'success' : outcomeTone(result.outcome) === 'warning' ? 'warning' : 'error';
  const facts = [
    typeof result.httpStatus === 'number' ? S.sources.httpStatus(result.httpStatus) : null,
    typeof result.latencyMs === 'number' ? S.sources.latency(result.latencyMs) : null,
  ].filter(Boolean);
  return (
    <Alert
      tone={tone}
      title={ok ? S.sources.testPassed : S.sources.testFailed(outcomeLabel(result.outcome))}
      onDismiss={onDismiss}
    >
      <div className="test-result">
        <p>{outcomeExplanation(result)}</p>
        {facts.length > 0 || result.detail ? (
          <p className="kv-inline">
            {facts.map((fact) => (
              <span key={fact}>{fact}</span>
            ))}
            {result.detail ? <span className="break-anywhere">{result.detail}</span> : null}
          </p>
        ) : null}
        <p className="test-result__caveat">{S.sources.testCaveat}</p>
      </div>
    </Alert>
  );
}

/** Runs connectivity tests and keeps each source's latest outcome for display. */
export function useSourceTests(onTested: (sourceId: string, result: SourceTest) => void) {
  const { api } = useSourceScope();
  const [results, setResults] = useState<Record<string, TestState>>({});
  const [running, setRunning] = useState<Record<string, boolean>>({});

  const run = useCallback(
    async (sourceId: string) => {
      setRunning((r) => ({ ...r, [sourceId]: true }));
      try {
        const { result } = await api.test(sourceId);
        setResults((r) => ({ ...r, [sourceId]: { result } }));
        onTested(sourceId, result);
      } catch (error) {
        setResults((r) => ({ ...r, [sourceId]: { error, id: Date.now() } }));
      } finally {
        setRunning((r) => ({ ...r, [sourceId]: false }));
      }
    },
    [api, onTested],
  );

  const dismiss = useCallback((sourceId: string) => {
    setResults((r) => {
      const next = { ...r };
      delete next[sourceId];
      return next;
    });
  }, []);

  return { results, running, run, dismiss };
}
