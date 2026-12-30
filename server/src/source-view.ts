import type { SourceRow } from "./sources";

interface Health {
  source_id: string;
  reports: number;
  loaded_at: number | null;
  loaded_stats: string | null;
  error_at: number | null;
  error_code: string | null;
}

/**
 * Sources as their owner (or, before they have one, the administrator) sees them, in the given
 * order: never an address, a full username or a password. An owned source's health comes only
 * from its owner's own devices.
 */
export async function sourcesJson(db: D1Database, rows: SourceRow[]) {
  if (rows.length === 0) return [];
  const ids = rows.map((row) => row.id);
  const list = ids.map((_, i) => `?${i + 1}`).join(", ");
  const own = "e.source_id = s.id AND (s.owner_id IS NULL OR e.user_id = s.owner_id)";
  const latest = (column: string, kinds: string) =>
    `(SELECT e.${column} FROM events e WHERE ${own} AND e.kind IN (${kinds}) ORDER BY e.id DESC LIMIT 1)`;
  const errors = "'playback_error', 'playlist_error'";
  const { results } = await db
    .prepare(
      `SELECT s.id AS source_id, (SELECT COUNT(*) FROM events e WHERE ${own}) AS reports,
         ${latest("at", "'playlist_loaded'")} AS loaded_at, ${latest("stats", "'playlist_loaded'")} AS loaded_stats,
         ${latest("at", errors)} AS error_at, ${latest("code", errors)} AS error_code
       FROM sources s WHERE s.id IN (${list})`,
    )
    .bind(...ids)
    .all<Health>();
  return rows.map((row) => {
    const h = results.find((candidate) => candidate.source_id === row.id);
    const stats = h?.loaded_stats
      ? (JSON.parse(h.loaded_stats) as { channels: number; categories: number; skipped: number; truncated: boolean })
      : null;
    return {
      id: row.id,
      name: row.name,
      kind: row.kind,
      enabled: row.enabled === 1,
      position: row.position,
      version: row.version,
      createdAt: row.created_at,
      updatedAt: row.updated_at,
      refreshRequestedAt: row.refresh_requested_at,
      display:
        row.kind === "m3u" ? { host: row.display_host } : { host: row.display_host, username: row.display_username },
      health:
        !h || h.reports === 0
          ? null
          : {
              lastLoadedAt: h.loaded_at,
              channels: stats?.channels ?? null,
              categories: stats?.categories ?? null,
              skipped: stats?.skipped ?? null,
              truncated: stats?.truncated ?? null,
              lastErrorAt: h.error_at,
              lastErrorCode: h.error_code,
              reports: h.reports,
            },
      lastTest:
        row.test_at === null
          ? null
          : {
              at: row.test_at,
              outcome: row.test_outcome,
              ...(row.test_http_status === null ? {} : { httpStatus: row.test_http_status }),
              latencyMs: row.test_latency_ms,
            },
    };
  });
}
