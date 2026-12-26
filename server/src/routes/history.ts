import { isObject, json, noContent, readJsonObject } from "../http";
import { usableBy } from "../ownership";
import { RULES } from "../ratelimit";
import { EVENTS_KEPT, crossedTrimPoint, trimHistory, trimNewest } from "../retention";
import type { AuthedContext, Router } from "../router";
import {
  Fields,
  checkInteger,
  optionalBoolean,
  optionalObject,
  optionalText,
  queryLimit,
  replaceControls,
  requiredEnum,
  requiredInteger,
  requiredText,
} from "../validation";

const MAX_BATCH = 50;
const FUTURE_TOLERANCE_MS = 5 * 60 * 1000;
const ID_RULE = { min: 1, max: 64 };
const CHANNEL_KEY_RULE = { min: 1, max: 512 };

/** Reads `body[key]` as an array of 1–50 objects, recording errors with dotted paths. */
function batchOf(body: Record<string, unknown>, key: string, fields: Fields): [number, Record<string, unknown>][] {
  const list = body[key];
  if (list === undefined || list === null) {
    fields.add(key, "required");
    return [];
  }
  if (!Array.isArray(list)) {
    fields.add(key, "invalid");
    return [];
  }
  if (list.length === 0) fields.add(key, "too_short");
  if (list.length > MAX_BATCH) fields.add(key, "too_long");
  if (fields.failed) return [];
  const items: [number, Record<string, unknown>][] = [];
  list.forEach((item, index) => {
    if (isObject(item)) items.push([index, item]);
    else fields.add(`${key}.${index}`, "invalid");
  });
  return items;
}

/**
 * The given source ids the caller may use. An entry about any other source is dropped, not
 * refused: a device may still send what it queued before a source changed hands.
 */
async function usableSources(ctx: AuthedContext, ids: (string | null)[]): Promise<Set<string>> {
  const wanted = [...new Set(ids.filter((id): id is string => id !== null))];
  if (wanted.length === 0) return new Set();
  const list = wanted.map((_, i) => `?${i + 2}`).join(", ");
  const { results } = await ctx.env.DB.prepare(`SELECT s.id FROM sources s WHERE s.id IN (${list}) AND ${usableBy("?1")}`)
    .bind(ctx.auth.user.id, ...wanted)
    .all<{ id: string }>();
  return new Set(results.map((row) => row.id));
}

interface HistoryEntry {
  sourceId: string;
  channelKey: string;
  channelName: string;
  startedAt: number;
  watchedSeconds: number;
}

async function addHistory(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const body = await readJsonObject(ctx.request);
  const fields = new Fields();
  const entries: HistoryEntry[] = [];
  for (const [i, item] of batchOf(body, "entries", fields)) {
    const path = `entries.${i}`;
    const sourceId = requiredText(item, "sourceId", fields, ID_RULE, `${path}.sourceId`);
    const channelKey = requiredText(item, "channelKey", fields, CHANNEL_KEY_RULE, `${path}.channelKey`);
    const channelName = requiredText(item, "channelName", fields, { min: 0, max: 200 }, `${path}.channelName`);
    const startedAt = requiredInteger(item, "startedAt", fields, 0, now + FUTURE_TOLERANCE_MS, `${path}.startedAt`);
    const watchedSeconds = requiredInteger(item, "watchedSeconds", fields, 0, 86_400, `${path}.watchedSeconds`);
    if (
      sourceId !== undefined &&
      channelKey !== undefined &&
      channelName !== undefined &&
      startedAt !== undefined &&
      watchedSeconds !== undefined
    ) {
      entries.push({ sourceId, channelKey, channelName, startedAt, watchedSeconds });
    }
  }
  fields.check();

  const usable = await usableSources(ctx, entries.map((entry) => entry.sourceId));
  const statements = entries.filter((entry) => usable.has(entry.sourceId)).map((entry) =>
    env.DB.prepare(
      `INSERT INTO history (user_id, device_id, source_id, channel_key, channel_name, started_at, watched_seconds)
       VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)`,
    ).bind(auth.user.id, auth.device.id, entry.sourceId, entry.channelKey, entry.channelName, entry.startedAt, entry.watchedSeconds),
  );
  if (statements.length === 0) return noContent();
  const results = await env.DB.batch(statements);
  const lastId = results[results.length - 1]?.meta.last_row_id ?? 0;
  if (crossedTrimPoint(lastId, statements.length)) await trimHistory(env.DB).run();
  return noContent();
}

async function listHistory(ctx: AuthedContext): Promise<Response> {
  const fields = new Fields();
  const limit = queryLimit(ctx.url, fields, 50, 200);
  fields.check();
  const { results } = await ctx.env.DB.prepare(
    `SELECT source_id, channel_key, channel_name, started_at, watched_seconds, device_id
     FROM history WHERE user_id = ?1 ORDER BY started_at DESC, id DESC LIMIT ?2`,
  )
    .bind(ctx.auth.user.id, limit)
    .all<{
      source_id: string;
      channel_key: string;
      channel_name: string;
      started_at: number;
      watched_seconds: number;
      device_id: string;
    }>();
  return json({
    entries: results.map((row) => ({
      sourceId: row.source_id,
      channelKey: row.channel_key,
      channelName: row.channel_name,
      startedAt: row.started_at,
      watchedSeconds: row.watched_seconds,
      deviceId: row.device_id,
    })),
  });
}

export const EVENT_KINDS = ["playback_error", "playlist_error", "playlist_loaded"] as const;
export type EventKind = (typeof EVENT_KINDS)[number];

const URL_LIKE = /\b[a-z][a-z0-9+.-]*:\/\/\S+/gi;

/** Replaces anything that looks like a URL with `<url>` (docs/api.md §4.3). */
export function scrubUrls(text: string): string {
  return text.replace(URL_LIKE, "<url>");
}

interface DeviceEvent {
  at: number;
  kind: EventKind;
  sourceId: string | null;
  channelKey: string | null;
  code: string | null;
  detail: string | null;
  stats: string | null;
}

function checkStats(item: Record<string, unknown>, path: string, fields: Fields): string | undefined {
  const stats = optionalObject(item, "stats", fields, path);
  if (stats === undefined) return undefined;
  const count = (key: string) => {
    const value = stats[key];
    if (value === undefined || value === null) {
      fields.add(`${path}.${key}`, "required");
      return undefined;
    }
    return checkInteger(value, `${path}.${key}`, fields, 0, 10_000_000);
  };
  const channels = count("channels");
  const categories = count("categories");
  const skipped = count("skipped");
  if (stats.truncated === undefined || stats.truncated === null) fields.add(`${path}.truncated`, "required");
  const truncated = optionalBoolean(stats, "truncated", fields, `${path}.truncated`);
  if (channels === undefined || categories === undefined || skipped === undefined || truncated === undefined) {
    return undefined;
  }
  return JSON.stringify({ channels, categories, skipped, truncated });
}

async function addReports(ctx: AuthedContext): Promise<Response> {
  const { env, auth } = ctx;
  const body = await readJsonObject(ctx.request);
  const fields = new Fields();
  const events: DeviceEvent[] = [];
  for (const [i, item] of batchOf(body, "events", fields)) {
    const path = `events.${i}`;
    const at = requiredInteger(item, "at", fields, 0, Number.MAX_SAFE_INTEGER, `${path}.at`);
    const kind = requiredEnum(item, "kind", EVENT_KINDS, fields, `${path}.kind`);
    const sourceId = optionalText(item, "sourceId", fields, ID_RULE, `${path}.sourceId`);
    const channelKey = optionalText(item, "channelKey", fields, CHANNEL_KEY_RULE, `${path}.channelKey`);
    const code = optionalText(item, "code", fields, { min: 1, max: 64, pattern: /^[a-z0-9_.-]+$/ }, `${path}.code`);
    const detail = optionalText(item, "detail", fields, { min: 0, max: 200, noControl: false }, `${path}.detail`);
    let stats: string | undefined;
    if (item.stats !== undefined && kind !== undefined && kind !== "playlist_loaded") {
      fields.add(`${path}.stats`, "not_allowed");
    } else {
      stats = checkStats(item, `${path}.stats`, fields);
    }
    if (at !== undefined && kind !== undefined) {
      events.push({
        at,
        kind,
        sourceId: sourceId ?? null,
        channelKey: channelKey ?? null,
        code: code ?? null,
        detail: detail === undefined ? null : scrubUrls(replaceControls(detail)),
        stats: stats ?? null,
      });
    }
  }
  fields.check();

  const usable = await usableSources(ctx, events.map((event) => event.sourceId));
  const kept = events.filter((event) => event.sourceId === null || usable.has(event.sourceId));
  const statements = kept.map((event) =>
    env.DB.prepare(
      `INSERT INTO events (at, user_id, device_id, kind, source_id, channel_key, code, detail, stats)
       VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)`,
    ).bind(event.at, auth.user.id, auth.device.id, event.kind, event.sourceId, event.channelKey, event.code, event.detail, event.stats),
  );
  if (statements.length === 0) return noContent();
  const results = await env.DB.batch(statements);
  const lastId = results[results.length - 1]?.meta.last_row_id ?? 0;
  if (crossedTrimPoint(lastId, statements.length)) await trimNewest(env.DB, "events", EVENTS_KEPT).run();
  return noContent();
}

export function registerHistoryRoutes(router: Router): void {
  router.user("POST", "/me/history", addHistory, { limit: RULES.history, ownWriteLimit: true });
  router.user("GET", "/me/history", listHistory);
  router.user("POST", "/me/reports", addReports, { limit: RULES.reports, ownWriteLimit: true });
}
