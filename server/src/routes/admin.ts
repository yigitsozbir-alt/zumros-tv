import { AUDIT_SELECT, type AuditRow, auditJson, batchWithAudit, otherAccount } from "../audit";
import { actorOf, clearedSessionCookie } from "../auth";
import { json, noContent, notFound } from "../http";
import { ANDROID_IDLE_MS, DEVICE_COLUMNS, type DeviceRow, deviceJson } from "../model";
import { refreshRoomsOf } from "../rooms";
import type { AuthedContext, Router } from "../router";
import { Fields, queryBefore, queryLimit } from "../validation";
import { findUserById } from "./auth";
import { EVENT_KINDS } from "./history";

// ---- Devices ----

async function listDevices(ctx: AuthedContext): Promise<Response> {
  const raw = ctx.url.searchParams.get("includeRevoked");
  const fields = new Fields();
  if (raw !== null && raw !== "true" && raw !== "false") fields.add("includeRevoked", "invalid");
  fields.check();
  const includeRevoked = raw === "true";
  const { results } = await ctx.env.DB.prepare(
    `SELECT ${DEVICE_COLUMNS.split(", ").map((c) => `d.${c}`).join(", ")}, u.username
     FROM devices d JOIN users u ON u.id = d.user_id
     WHERE ?1 = 1 OR d.revoked_at IS NULL
     ORDER BY d.last_seen_at DESC, d.created_at DESC, d.id`,
  )
    .bind(includeRevoked ? 1 : 0)
    .all<DeviceRow & { username: string }>();
  return json({
    devices: results.map((row) => ({ ...deviceJson(row, ctx.auth.device.id), username: row.username })),
  });
}

async function revokeDevice(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const id = ctx.params.id as string;
  const device = await env.DB.prepare("SELECT user_id FROM devices WHERE id = ?1").bind(id).first<{ user_id: string }>();
  if (device === null) throw notFound();
  await batchWithAudit(
    env.DB,
    [env.DB.prepare("UPDATE devices SET revoked_at = ?1 WHERE id = ?2 AND revoked_at IS NULL").bind(now, id)],
    [
      {
        at: now,
        actor: actorOf(auth),
        action: "device.revoke",
        targetType: "device",
        targetId: id,
        account: otherAccount(actorOf(auth), device.user_id),
      },
    ],
  );
  await refreshRoomsOf(env, device.user_id);
  const signedOutHere = id === auth.device.id && auth.method === "cookie";
  return noContent(signedOutHere ? { "Set-Cookie": clearedSessionCookie() } : undefined);
}

// ---- Events (device reports) as the admin sees them ----

interface EventRow {
  id: number;
  at: number;
  kind: string;
  source_id: string | null;
  source_name: string | null;
  channel_key: string | null;
  code: string | null;
  detail: string | null;
  stats: string | null;
  device_id: string;
  device_name: string | null;
  user_id: string;
  username: string | null;
}

/** The pages over every account name only the administrator's (`user`) own sources and unowned ones. */
const VISIBLE_SOURCE = (user: string) =>
  `EXISTS (SELECT 1 FROM sources o WHERE o.id = e.source_id AND (o.owner_id IS NULL OR o.owner_id = ${user}))`;

/** Device reports; what one says about a source only where `visible` holds. */
const eventSelect = (visible: string) => `SELECT e.id, e.at, e.kind, e.code,
    ${["e.source_id", "e.channel_key", "e.detail", "e.stats", "s.name AS source_name"]
      .map((column) => {
        const [value, name] = column.split(" AS ") as [string, string?];
        return `CASE WHEN ${visible} THEN ${value} END AS ${name ?? value.slice(2)}`;
      })
      .join(", ")},
    e.device_id, d.name AS device_name, e.user_id, u.username
  FROM events e LEFT JOIN devices d ON d.id = e.device_id LEFT JOIN users u ON u.id = e.user_id
    LEFT JOIN sources s ON s.id = e.source_id`;

function eventJson(row: EventRow) {
  return {
    id: String(row.id),
    at: row.at,
    kind: row.kind,
    ...(row.source_id === null ? {} : { sourceId: row.source_id }),
    ...(row.source_name === null ? {} : { sourceName: row.source_name }),
    ...(row.channel_key === null ? {} : { channelKey: row.channel_key }),
    ...(row.code === null ? {} : { code: row.code }),
    ...(row.detail === null ? {} : { detail: row.detail }),
    ...(row.stats === null ? {} : { stats: JSON.parse(row.stats) as unknown }),
    deviceId: row.device_id,
    deviceName: row.device_name,
    userId: row.user_id,
    username: row.username,
  };
}

/** The `userId` filter: the account's id, or null for all of them; 404 for an unknown one. */
async function accountFilter(ctx: AuthedContext, fields: Fields): Promise<string | null> {
  const id = ctx.url.searchParams.get("userId") || null;
  if (id !== null && id.length > 64) fields.add("userId", "invalid");
  fields.check();
  if (id !== null && (await findUserById(ctx.env.DB, id)) === null) throw notFound();
  return id;
}

/** With `userId`, one account's reports in full: an access to that account, so it is written down. */
async function diagnostics(ctx: AuthedContext): Promise<Response> {
  const { url } = ctx;
  const fields = new Fields();
  const kind = url.searchParams.get("kind") || null;
  if (kind !== null && !(EVENT_KINDS as readonly string[]).includes(kind)) fields.add("kind", "invalid");
  const sourceId = url.searchParams.get("sourceId") || null;
  if (sourceId !== null && sourceId.length > 64) fields.add("sourceId", "invalid");
  const before = queryBefore(url, fields);
  const limit = queryLimit(url, fields, 50, 200);
  const userId = await accountFilter(ctx, fields);
  const actor = actorOf(ctx.auth);
  const account = userId === null ? null : otherAccount(actor, userId);
  if (account !== null) {
    await batchWithAudit(ctx.env.DB, [], [
      { at: ctx.now, actor, action: "diagnostics.view", targetType: "user", targetId: userId, account },
    ]);
  }
  const visible = userId === null ? VISIBLE_SOURCE("?5") : "e.user_id = ?6";
  const { results } = await ctx.env.DB.prepare(
    `${eventSelect(visible)}
     WHERE (?1 IS NULL OR e.kind = ?1) AND (?2 IS NULL OR (e.source_id = ?2 AND ${visible}))
       AND (?3 IS NULL OR e.id < ?3) AND (?6 IS NULL OR e.user_id = ?6) AND ?5 IS NOT NULL
     ORDER BY e.id DESC LIMIT ?4`,
  )
    .bind(kind, sourceId, before ?? null, limit + 1, ctx.auth.user.id, userId)
    .all<EventRow>();
  const page = results.slice(0, limit);
  const more = results.length > limit;
  return json({ events: page.map(eventJson), nextBefore: more ? String(page[page.length - 1]?.id) : null });
}

async function auditLog(ctx: AuthedContext): Promise<Response> {
  const fields = new Fields();
  const before = queryBefore(ctx.url, fields);
  const limit = queryLimit(ctx.url, fields, 50, 200);
  const userId = await accountFilter(ctx, fields);
  const { results } = await ctx.env.DB.prepare(
    `${AUDIT_SELECT} WHERE (?1 IS NULL OR a.id < ?1) AND (?3 IS NULL OR a.account_id = ?3) ORDER BY a.id DESC LIMIT ?2`,
  )
    .bind(before ?? null, limit + 1, userId)
    .all<AuditRow>();
  const page = results.slice(0, limit);
  const more = results.length > limit;
  return json({ entries: page.map(auditJson), nextBefore: more ? String(page[page.length - 1]?.id) : null });
}

// ---- Dashboard ----

async function dashboard(ctx: AuthedContext): Promise<Response> {
  const { env, now } = ctx;
  const [users, devices, sources, meta, recentErrors, recentAudit] = await env.DB.batch([
    env.DB.prepare("SELECT COUNT(*) AS total, COALESCE(SUM(disabled), 0) AS disabled FROM users"),
    env.DB.prepare(
      `SELECT
         COALESCE(SUM(CASE WHEN revoked_at IS NULL
           AND ((platform = 'web' AND expires_at > ?1) OR (platform <> 'web' AND last_seen_at > ?2)) THEN 1 ELSE 0 END), 0) AS active,
         COALESCE(SUM(CASE WHEN revoked_at IS NOT NULL THEN 1 ELSE 0 END), 0) AS revoked,
         MAX(last_seen_at) AS last_seen
       FROM devices`,
    ).bind(now, now - ANDROID_IDLE_MS),
    env.DB.prepare(
      `SELECT COALESCE(SUM(enabled), 0) AS enabled, COALESCE(SUM(1 - enabled), 0) AS disabled FROM sources`,
    ),
    env.DB.prepare("SELECT value FROM meta WHERE key = 'catalog_changed_at'"),
    env.DB.prepare(
      `${eventSelect(VISIBLE_SOURCE("?1"))} WHERE e.kind IN ('playback_error', 'playlist_error') ORDER BY e.id DESC LIMIT 10`,
    ).bind(ctx.auth.user.id),
    env.DB.prepare(`${AUDIT_SELECT} ORDER BY a.id DESC LIMIT 10`),
  ]);
  const first = <T>(result: D1Result | undefined) => result?.results[0] as T;
  const u = first<{ total: number; disabled: number }>(users);
  const d = first<{ active: number; revoked: number; last_seen: number | null }>(devices);
  const s = first<{ enabled: number; disabled: number }>(sources);
  const changedAt = first<{ value: number } | undefined>(meta)?.value ?? 0;
  return json({
    users: { total: u.total, disabled: u.disabled },
    devices: { active: d.active, revoked: d.revoked },
    sources: { enabled: s.enabled, disabled: s.disabled },
    lastCatalogChangeAt: changedAt > 0 ? changedAt : null,
    lastDeviceSeenAt: d.last_seen,
    recentErrors: ((recentErrors?.results ?? []) as EventRow[]).map(eventJson),
    recentAudit: ((recentAudit?.results ?? []) as AuditRow[]).map(auditJson),
    serverTime: now,
  });
}

export function registerAdminRoutes(router: Router): void {
  router.admin("GET", "/admin/dashboard", dashboard);
  router.admin("GET", "/admin/devices", listDevices);
  router.admin("POST", "/admin/devices/:id/revoke", revokeDevice);
  router.admin("GET", "/admin/diagnostics", diagnostics);
  router.admin("GET", "/admin/audit", auditLog);
}
