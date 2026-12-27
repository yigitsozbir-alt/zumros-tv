import { type AuditInput, batchWithAudit, otherAccount } from "../audit";
import { actorOf } from "../auth";
import { conflict, json, noContent, notFound, readJsonObject } from "../http";
import { type UserRow, bumpCatalog } from "../model";
import { credentialFingerprint, fillFingerprints, onlyOwnerInAccessList } from "../ownership";
import { RULES, consume } from "../ratelimit";
import type { AuthedContext, RouteOptions, Router } from "../router";
import { testSource } from "../source-test";
import { sourcesJson } from "../source-view";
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
  requireCredentialsForNewServer,
  sameConfig,
  sourceConfigPatch,
} from "../sources";
import { Fields, optionalBoolean, optionalInteger, optionalText, requiredEnum, requiredText } from "../validation";
import { lineupName } from "./documents";

const KINDS = ["m3u", "xtream"] as const;
const MAX_SOURCES = 10;

// True while no other account holds the provider account ?1 (?2 is the caller). A source from
// before ownership counts as another account's: it is given to one account, never entered twice.
const FREE_PROVIDER_ACCOUNT =
  "NOT EXISTS (SELECT 1 FROM sources o WHERE o.cred_fp = ?1 AND (o.owner_id IS NULL OR o.owner_id <> ?2))";

/**
 * A request about one account's sources: the caller's own, or, only on the administrator's routes
 * (admin-sources.ts), any account's.
 */
export interface SourceContext extends AuthedContext {
  owner: Pick<UserRow, "id">;
}

/** The audit entry of an act on `owner`'s source; one on another account's names the source too. */
export function sourceEntry(
  ctx: SourceContext,
  action: AuditInput["action"],
  source: { id: string; name: string } | null,
  detail: NonNullable<AuditInput["detail"]> = {},
): AuditInput {
  const actor = actorOf(ctx.auth);
  const account = otherAccount(actor, ctx.owner.id);
  const named = account !== null && source !== null ? { name: source.name, ...detail } : detail;
  return {
    at: ctx.now,
    actor,
    action,
    targetType: source === null ? "user" : "source",
    targetId: source === null ? ctx.owner.id : source.id,
    detail: Object.keys(named).length === 0 ? null : named,
    account,
  };
}

/** Writes down that the administrator looks at another account's sources, before anything is shown. */
async function recordView(ctx: SourceContext, source: SourceRow | null): Promise<void> {
  const entry = sourceEntry(ctx, "source.view", source);
  if (entry.account !== null) await batchWithAudit(ctx.env.DB, [], [entry]);
}

/** The owner's source. Anyone else's, and an unknown id, answer the same 404. */
export async function ownedSource(ctx: SourceContext, id = ctx.params.id): Promise<SourceRow> {
  const row = await ctx.env.DB.prepare(`SELECT ${SOURCE_COLUMNS} FROM sources WHERE id = ?1 AND owner_id = ?2`)
    .bind(id, ctx.owner.id)
    .first<SourceRow>();
  if (row === null) throw notFound();
  return row;
}

/** Answers with a source the caller has just written, or whose view is recorded. */
async function oneSource(ctx: SourceContext, id: string, status = 200): Promise<Response> {
  const [source] = await sourcesJson(ctx.env.DB, [await ownedSource(ctx, id)]);
  return json({ source }, status);
}

async function listSources(ctx: SourceContext): Promise<Response> {
  const { env, owner } = ctx;
  await recordView(ctx, null);
  const [own, shared] = await env.DB.batch([
    env.DB.prepare(`SELECT ${SOURCE_COLUMNS} FROM sources WHERE owner_id = ?1 ORDER BY position, name, id`).bind(owner.id),
    env.DB.prepare(
      `SELECT s.id, s.name, s.enabled FROM sources s JOIN source_access a ON a.source_id = s.id AND a.user_id = ?1
       WHERE s.owner_id IS NULL ORDER BY s.position, s.name, s.id`,
    ).bind(owner.id),
  ]);
  return json({
    sources: await sourcesJson(env.DB, (own?.results ?? []) as SourceRow[]),
    shared: ((shared?.results ?? []) as Pick<SourceRow, "id" | "name" | "enabled">[]).map((row) => ({
      id: row.id,
      name: row.name,
      enabled: row.enabled === 1,
    })),
  });
}

async function createSource(ctx: SourceContext): Promise<Response> {
  const { env, now, owner } = ctx;
  const body = await readJsonObject(ctx.request);
  const fields = new Fields();
  const name = requiredText(body, "name", fields, SOURCE_NAME);
  const kind = requiredEnum<SourceKind>(body, "kind", KINDS, fields);
  const config = kind === undefined ? undefined : newSourceConfig(body, kind, fields);
  const enabled = optionalBoolean(body, "enabled", fields) ?? true;
  // The owner comes from the session or the path. A body that names one is refused, not ignored.
  for (const key of ["ownerId", "accessUserIds"]) if (body[key] !== undefined) fields.add(key, "not_allowed");
  fields.check();
  if (name === undefined || kind === undefined || config === undefined) return fields.unreachable();

  await fillFingerprints(env);
  const fingerprint = await credentialFingerprint(env, config);
  const id = crypto.randomUUID();
  const display = displayOf(config);
  // The guards are part of the insert, so two requests at the same time cannot both pass.
  const insert = env.DB.prepare(
    `INSERT INTO sources (cred_fp, owner_id, id, name, kind, enabled, position, version, config, display_host, display_username, created_at, updated_at)
     SELECT ?1, ?2, ?3, ?4, ?5, ?6, (SELECT MIN(COALESCE(MAX(position) + 1, 0), ?7) FROM sources WHERE owner_id = ?2),
            1, ?8, ?9, ?10, ?11, ?11
     WHERE ${FREE_PROVIDER_ACCOUNT} AND (SELECT COUNT(*) FROM sources WHERE owner_id = ?2) < ?12`,
  )
    .bind(
      fingerprint,
      owner.id,
      id,
      name,
      kind,
      enabled ? 1 : 0,
      MAX_POSITION,
      await encryptConfig(env, id, config),
      display.host,
      display.username,
      now,
      MAX_SOURCES,
    );
  const [inserted] = await batchWithAudit(
    env.DB,
    [insert, ...onlyOwnerInAccessList(env.DB, fingerprint, owner.id), bumpCatalog(env.DB, now, id)],
    [{ ...sourceEntry(ctx, "source.create", { id, name }, { kind }), onlyIf: "source" }],
  );
  if (inserted?.meta.changes !== 1) {
    const free = await env.DB.prepare(`SELECT ${FREE_PROVIDER_ACCOUNT} AS free`).bind(fingerprint, owner.id).first<{ free: number }>();
    throw conflict(free?.free === 1 ? "source_limit_reached" : "source_in_use");
  }
  return oneSource(ctx, id, 201);
}

async function getSource(ctx: SourceContext): Promise<Response> {
  const row = await ownedSource(ctx);
  await recordView(ctx, row);
  return oneSource(ctx, row.id);
}

async function updateSource(ctx: SourceContext): Promise<Response> {
  const { env, now, owner } = ctx;
  const row = await ownedSource(ctx);
  const body = await readJsonObject(ctx.request);
  const fields = new Fields();
  const name = optionalText(body, "name", fields, SOURCE_NAME);
  const enabled = optionalBoolean(body, "enabled", fields);
  const position = optionalInteger(body, "position", fields, 0, MAX_POSITION);
  if (body.kind !== undefined && body.kind !== row.kind) fields.add("kind", "not_allowed");
  for (const key of ["ownerId", "accessUserIds"]) if (body[key] !== undefined) fields.add(key, "not_allowed");
  const patch = sourceConfigPatch(body, row.kind, fields);
  fields.check();

  const changed: string[] = [];
  if (name !== undefined && name !== row.name) changed.push("name");
  if (enabled !== undefined && enabled !== (row.enabled === 1)) changed.push("enabled");
  if (position !== undefined && position !== row.position) changed.push("position");
  let next: { config: string; host: string; username: string | null; fingerprint: string } | null = null;
  if (patch !== undefined) {
    const current = await decryptConfig(env, row);
    requireCredentialsForNewServer(current, patch, fields);
    fields.check();
    const config = applyConfigPatch(current, patch);
    if (!sameConfig(current, config)) {
      changed.push("config");
      await fillFingerprints(env);
      next = {
        config: await encryptConfig(env, row.id, config),
        ...displayOf(config),
        fingerprint: await credentialFingerprint(env, config),
      };
    }
  }
  if (changed.length === 0) {
    await recordView(ctx, row);
    return oneSource(ctx, row.id);
  }

  // Each request writes only what it changes, and a new address or credential only over the one
  // it started from, so edits that arrive together cannot bring an old address back. A new
  // address or credential also makes every device download the playlist again (`version`).
  const update = env.DB.prepare(
    `UPDATE sources SET name = COALESCE(?3, name), enabled = COALESCE(?4, enabled), position = COALESCE(?5, position),
       config = COALESCE(?6, config), cred_fp = COALESCE(?1, cred_fp), version = version + (?6 IS NOT NULL),
       display_host = CASE WHEN ?6 IS NULL THEN display_host ELSE ?7 END,
       display_username = CASE WHEN ?6 IS NULL THEN display_username ELSE ?8 END, updated_at = ?9
     WHERE id = ?10 AND owner_id = ?2 AND (?6 IS NULL OR (config = ?11 AND ${FREE_PROVIDER_ACCOUNT}))`,
  ).bind(
    next?.fingerprint ?? null,
    owner.id,
    name ?? null,
    enabled === undefined ? null : enabled ? 1 : 0,
    position ?? null,
    next?.config ?? null,
    next?.host ?? null,
    next?.username ?? null,
    now,
    row.id,
    row.config,
  );
  const [updated] = await batchWithAudit(
    env.DB,
    [update, bumpCatalog(env.DB, now, row.id)],
    [{ ...sourceEntry(ctx, "source.update", row, { changed }), onlyIf: "source" }],
  );
  if (updated?.meta.changes !== 1) {
    const current = await ownedSource(ctx); // Deleted meanwhile: 404.
    throw conflict(current.config === row.config ? "source_in_use" : "conflict");
  }
  return oneSource(ctx, row.id);
}

async function deleteSource(ctx: SourceContext): Promise<Response> {
  const { env, now, owner } = ctx;
  const row = await ownedSource(ctx);
  // Nobody could reach the source's lineups any more, so they go with it (docs/api.md §4.1).
  await batchWithAudit(
    env.DB,
    [
      env.DB.prepare("DELETE FROM source_access WHERE source_id = ?1").bind(row.id),
      env.DB.prepare("DELETE FROM documents WHERE name = ?1").bind(lineupName(row.id)),
      env.DB.prepare("DELETE FROM sources WHERE id = ?1 AND owner_id = ?2").bind(row.id, owner.id),
      bumpCatalog(env.DB, now),
    ],
    [sourceEntry(ctx, "source.delete", row)],
  );
  return noContent();
}

async function refreshSource(ctx: SourceContext): Promise<Response> {
  const { env, now, owner } = ctx;
  const row = await ownedSource(ctx);
  await batchWithAudit(
    env.DB,
    [
      env.DB.prepare(
        "UPDATE sources SET version = version + 1, refresh_requested_at = ?1, updated_at = ?1 WHERE id = ?2 AND owner_id = ?3",
      ).bind(now, row.id, owner.id),
      bumpCatalog(env.DB, now),
    ],
    [sourceEntry(ctx, "source.refresh", row)],
  );
  return oneSource(ctx, row.id);
}

async function testSourceRoute(ctx: SourceContext): Promise<Response> {
  const { env, now } = ctx;
  const row = await ownedSource(ctx);
  await consume(env.DB, RULES.sourceTestGlobal, "all", now);
  const result = await testSource(await decryptConfig(env, row), now);
  await batchWithAudit(
    env.DB,
    [
      env.DB.prepare(
        "UPDATE sources SET test_at = ?1, test_outcome = ?2, test_http_status = ?3, test_latency_ms = ?4 WHERE id = ?5",
      ).bind(result.at, result.outcome, result.httpStatus ?? null, result.latencyMs, row.id),
    ],
    [sourceEntry(ctx, "source.test", row, { outcome: result.outcome })],
  );
  return json({ result });
}

type Handler<C> = (ctx: C) => Promise<Response>;

/** The source routes under `base`, for the account `scoped` names. */
export function registerSourceRoutes(
  add: (method: string, path: string, handler: Handler<AuthedContext>, options?: RouteOptions) => void,
  base: string,
  scoped: (handler: Handler<SourceContext>) => Handler<AuthedContext>,
): void {
  add("GET", base, scoped(listSources));
  add("POST", base, scoped(createSource));
  add("GET", `${base}/:id`, scoped(getSource));
  add("PATCH", `${base}/:id`, scoped(updateSource));
  add("DELETE", `${base}/:id`, scoped(deleteSource));
  add("POST", `${base}/:id/refresh`, scoped(refreshSource));
  add("POST", `${base}/:id/test`, scoped(testSourceRoute), { limit: RULES.sourceTest });
}

export function registerMySourceRoutes(router: Router): void {
  registerSourceRoutes(router.user.bind(router), "/me/sources", (handler) => (ctx) => handler({ ...ctx, owner: ctx.auth.user }));
}
