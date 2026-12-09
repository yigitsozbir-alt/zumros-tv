import { formatDateTime, formatRelative } from '../lib/format';
import { useNow } from '../lib/hooks';
import { S } from '../strings';

/** "5 minutes ago", with the local date and time as a tooltip. */
export function RelativeTime({ at, fallback = S.common.never }: { at: number | null | undefined; fallback?: string }) {
  const now = useNow();
  if (at === null || at === undefined) return <span className="muted">{fallback}</span>;
  const absolute = formatDateTime(at);
  return (
    <time dateTime={new Date(at).toISOString()} title={absolute}>
      {formatRelative(at, now)}
    </time>
  );
}
