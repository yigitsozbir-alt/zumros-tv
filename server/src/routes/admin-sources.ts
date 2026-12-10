import { batchWithAudit } from "../audit";
import { actorOf } from "../auth";
import { type JsonObject, json, noContent, notFound, readJsonObject } from "../http";
import { bumpCatalog } from "../model";
import { RULES } from "../ratelimit";
import type { AuthedContext, Router } from "../router";
import { testSource } from "../source-test";
import {
  MAX_POSITION,
  SOURCE_COLUMNS,
  SOURCE_NAME,
  type SourceKind,
  type SourceRow,
  applyConfigPatch,
  decryptConfig,
  displayOf,
  encryptConfig,
  newSourceConfig,
  sameConfig,
  sourceConfigPatch,
} from "../sources";
import {
  Fields,
  optionalBoolean,
  optionalInteger,
  optionalText,
  requiredEnum,
  requiredText,
} from "../validation";

const KINDS = ["m3u", "xtream"] as const;

interface Health {
  source_id: string;
  reports: number;
  loaded_at: number | null;
  loaded_stats: string | null;
  error_at: number | null;
  error_code: string | null;
}

/** AdminSource objects (docs/api.md §5.4) for `rows`, in the given order. */
async function adminSources(db: D1Database, rows: SourceRow[]) {
  if (rows.length === 0) return [];
  const only = rows.length === 1 ? (rows[0] as SourceRow).id : null;
  const [access, health] = await db.batch([
    db.prepare("SELECT source_id, user_id FROM source_access WHERE ?1 IS NULL OR source_id = ?1 ORDER BY user_id").bind(only),
    db.prepare(
      `SELECT s.id AS source_id,
         (SELECT COUNT(*) FROM events e WHERE e.source_id = s.id) AS reports,
         (SELECT e.at FROM events e WHERE e.source_id = s.id AND e.kind = 'playlist_loaded' ORDER BY e.id DESC LIMIT 1) AS loaded_at,
         (SELECT e.stats FROM events e WHERE e.source_id = s.id AND e.kind = 'playlist_loaded' ORDER BY e.id DESC LIMIT 1) AS loaded_stats,
         (SELECT e.at FROM events e WHERE e.source_id = s.id AND e.kind IN ('playback_error', 'playlist_error') ORDER BY e.id DESC LIMIT 1) AS error_at,
         (SELECT e.code FROM events e WHERE e.source_id = s.id AND e.kind IN ('playback_error', 'playlist_error') ORDER BY e.id DESC LIMIT 1) AS error_code
       FROM sources s WHERE ?1 IS NULL OR s.id = ?1`,
    ).bind(only),
  ]);
  const accessRows = (access?.results ?? []) as { source_id: string; user_id: string }[];
  const healthRows = (health?.results ?? []) as Health[];
  return rows.map((row) => {
    const h = healthRows.find((candidate) => candidate.source_id === row.id);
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
      accessUserIds: accessRows.filter((a) => a.source_id === row.id).map((a) => a.user_id),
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

async function loadSource(db: D1Database, id: string): Promise<SourceRow | null> {
  return db.prepare(`SELECT ${SOURCE_COLUMNS} FROM sources WHERE id = ?1`).bind(id).first<SourceRow>();
}

async function targetSource(ctx: AuthedContext): Promise<SourceRow> {
  const row = await loadSource(ctx.env.DB, ctx.params.id as string);
  if (row === null) throw notFound();
  return row;
}

async function oneSource(ctx: AuthedContext, id: string): Promise<Response> {
  const row = await loadSource(ctx.env.DB, id);
  if (row === null) throw notFound();
  const [source] = await adminSources(ctx.env.DB, [row]);
  return json({ source });
}

/** A list of existing user ids; unknown ids, duplicates aside, are `invalid`. */
async function userIdList(db: D1Database, body: JsonObject, key: string, fields: Fields, required: boolean) {
  const value = body[key];
  if (value === undefined || value === null) {
    if (required) fields.add(key, "required");
    return undefined;
  }
  if (!Array.isArray(value) || value.length > 100 || !value.every((id) => typeof id === "string" && id.length <= 64)) {
    fields.add(key, "invalid");
    return undefined;
  }
  const ids = [...new Set(value as string[])];
  if (ids.length > 0) {
    const placeholders = ids.map((_, i) => `?${i + 1}`).join(", ");
    const known = await db.prepare(`SELECT COUNT(*) AS n FROM users WHERE id IN (${placeholders})`).bind(...ids).first<{ n: number }>();
    if ((known?.n ?? 0) !== ids.length) {
      fields.add(key, "invalid");
      return undefined;
    }
  }
  return ids;
}

function grantStatements(db: D1Database, sourceId: string, userIds: string[]): D1PreparedStatement[] {
  return userIds.map((userId) =>
    db.prepare("INSERT INTO source_access (source_id, user_id) VALUES (?1, ?2)").bind(sourceId, userId),
  );
}

async function listSources(ctx: AuthedContext): Promise<Response> {
  const { results } = await ctx.env.DB.prepare(
    `SELECT ${SOURCE_COLUMNS} FROM sources ORDER BY position, name, id`,
  ).all<SourceRow>();
  return json({ sources: await adminSources(ctx.env.DB, results) });
}

async function createSource(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const body = await readJsonObject(ctx.request);
  const fields = new Fields();
  const name = requiredText(body, "name", fields, SOURCE_NAME);
  const kind = requiredEnum<SourceKind>(body, "kind", KINDS, fields);
  const config = kind === undefined ? undefined : newSourceConfig(body, kind, fields);
  const enabled = optionalBoolean(body, "enabled", fields) ?? true;
  const accessUserIds = await userIdList(env.DB, body, "accessUserIds", fields, false);
  fields.check();
  if (name === undefined || kind === undefined || config === undefined) return fields.unreachable();

  const id = crypto.randomUUID();
  const display = displayOf(config);
  const statements = [
    env.DB.prepare(
      `INSERT INTO sources (id, name, kind, enabled, position, version, config, display_host, display_username, created_at, updated_at)
       VALUES (?1, ?2, ?3, ?4, (SELECT MIN(COALESCE(MAX(position) + 1, 0), ?5) FROM sources), 1, ?6, ?7, ?8, ?9, ?9)`,
    ).bind(id, name, kind, enabled ? 1 : 0, MAX_POSITION, await encryptConfig(env, id, config), display.host, display.username, now),
    ...(accessUserIds === undefined
      ? [env.DB.prepare("INSERT INTO source_access (source_id, user_id) SELECT ?1, id FROM users WHERE disabled = 0").bind(id)]
      : grantStatements(env.DB, id, accessUserIds)),
    bumpCatalog(env.DB, now),
  ];
  await batchWithAudit(env.DB, statements, [
    { at: now, actor: actorOf(auth), action: "source.create", targetType: "source", targetId: id, detail: { name, kind } },
  ]);
  const response = await oneSource(ctx, id);
  return new Response(response.body, { status: 201, headers: response.headers });
}

async function getSource(ctx: AuthedContext): Promise<Response> {
  return oneSource(ctx, ctx.params.id as string);
}

async function updateSource(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const row = await targetSource(ctx);
  const body = await readJsonObject(ctx.request);
  const fields = new Fields();
  const name = optionalText(body, "name", fields, SOURCE_NAME);
  const enabled = optionalBoolean(body, "enabled", fields);
  const position = optionalInteger(body, "position", fields, 0, MAX_POSITION);
  if (body.kind !== undefined && body.kind !== row.kind) fields.add("kind", "not_allowed");
  const patch = sourceConfigPatch(body, row.kind, fields);
  fields.check();

  const changed: string[] = [];
  if (name !== undefined && name !== row.name) changed.push("name");
  if (enabled !== undefined && enabled !== (row.enabled === 1)) changed.push("enabled");
  if (position !== undefined && position !== row.position) changed.push("position");
  let config = row.config;
  let display = { host: row.display_host, username: row.display_username };
  let version = row.version;
  if (patch !== undefined) {
    const current = await decryptConfig(env, row);
    const next = applyConfigPatch(current, patch);
    if (!sameConfig(current, next)) {
      // A new address or credential makes every device download the playlist again.
      changed.push("config");
      config = await encryptConfig(env, row.id, next);
      display = displayOf(next);
      version += 1;
    }
  }
  if (changed.length === 0) return oneSource(ctx, row.id);

  await batchWithAudit(
    env.DB,
    [
      env.DB.prepare(
        `UPDATE sources SET name = ?1, enabled = ?2, position = ?3, config = ?4, display_host = ?5,
           display_username = ?6, version = ?7, updated_at = ?8
         WHERE id = ?9`,
      ).bind(
        name ?? row.name,
        enabled === undefined ? row.enabled : enabled ? 1 : 0,
        position ?? row.position,
        config,
        display.host,
        display.username,
        version,
        now,
        row.id,
      ),
      bumpCatalog(env.DB, now),
    ],
    [
      {
        at: now,
        actor: actorOf(auth),
        action: "source.update",
        targetType: "source",
        targetId: row.id,
        detail: { name: name ?? row.name, changed },
      },
    ],
  );
  return oneSource(ctx, row.id);
}

async function deleteSource(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const row = await targetSource(ctx);
  // Lineup documents of the source stay; they are simply unreachable (docs/api.md §4.1).
  await batchWithAudit(
    env.DB,
    [
      env.DB.prepare("DELETE FROM source_access WHERE source_id = ?1").bind(row.id),
      env.DB.prepare("DELETE FROM sources WHERE id = ?1").bind(row.id),
      bumpCatalog(env.DB, now),
    ],
    [{ at: now, actor: actorOf(auth), action: "source.delete", targetType: "source", targetId: row.id, detail: { name: row.name } }],
  );
  return noContent();
}

async function setAccess(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const row = await targetSource(ctx);
  const body = await readJsonObject(ctx.request);
  const fields = new Fields();
  const userIds = await userIdList(env.DB, body, "userIds", fields, true);
  fields.check();
  if (userIds === undefined) return fields.unreachable();
  await batchWithAudit(
    env.DB,
    [
      env.DB.prepare("DELETE FROM source_access WHERE source_id = ?1").bind(row.id),
      ...grantStatements(env.DB, row.id, userIds),
      bumpCatalog(env.DB, now),
    ],
    [
      {
        at: now,
        actor: actorOf(auth),
        action: "source.access",
        targetType: "source",
        targetId: row.id,
        detail: { name: row.name, userIds },
      },
    ],
  );
  return oneSource(ctx, row.id);
}

async function refreshSource(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const row = await targetSource(ctx);
  await batchWithAudit(
    env.DB,
    [
      env.DB.prepare(
        "UPDATE sources SET version = version + 1, refresh_requested_at = ?1, updated_at = ?1 WHERE id = ?2",
      ).bind(now, row.id),
      bumpCatalog(env.DB, now),
    ],
    [{ at: now, actor: actorOf(auth), action: "source.refresh", targetType: "source", targetId: row.id, detail: { name: row.name } }],
  );
  return oneSource(ctx, row.id);
}

async function testSourceRoute(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const row = await targetSource(ctx);
  const result = await testSource(await decryptConfig(env, row), now);
  await batchWithAudit(
    env.DB,
    [
      env.DB.prepare(
        "UPDATE sources SET test_at = ?1, test_outcome = ?2, test_http_status = ?3, test_latency_ms = ?4 WHERE id = ?5",
      ).bind(result.at, result.outcome, result.httpStatus ?? null, result.latencyMs, row.id),
    ],
    [
      {
        at: now,
        actor: actorOf(auth),
        action: "source.test",
        targetType: "source",
        targetId: row.id,
        detail: { name: row.name, outcome: result.outcome },
      },
    ],
  );
  return json({ result });
}

export function registerAdminSourceRoutes(router: Router): void {
  router.admin("GET", "/admin/sources", listSources);
  router.admin("POST", "/admin/sources", createSource);
  router.admin("GET", "/admin/sources/:id", getSource);
  router.admin("PATCH", "/admin/sources/:id", updateSource);
  router.admin("DELETE", "/admin/sources/:id", deleteSource);
  router.admin("PUT", "/admin/sources/:id/access", setAccess);
  router.admin("POST", "/admin/sources/:id/refresh", refreshSource);
  router.admin("POST", "/admin/sources/:id/test", testSourceRoute, { limit: RULES.sourceTest });
}
