import { batchWithAudit, otherAccount } from "../audit";
import { actorOf } from "../auth";
import { ApiError, conflict, json, notFound, readJsonObject } from "../http";
import { bumpCatalog } from "../model";
import { fillFingerprints, onlyOwnerInAccessList } from "../ownership";
import { RULES } from "../ratelimit";
import type { AuthedContext, Router } from "../router";
import { sourcesJson } from "../source-view";
import { SOURCE_COLUMNS, type SourceRow, decryptConfig } from "../sources";
import { Fields, requiredText } from "../validation";
import { findUserById } from "./auth";
import { type SourceContext, ownedSource, registerSourceRoutes, sourceEntry } from "./my-sources";

// Two things only the administrator can do. Open another account's sources, one account at a time
// and always with an audit entry (the owner's decision of 2026-12-27). And give a source from before
// ownership to its owner: until then it can be neither edited, disabled, deleted nor shared with
// anyone new, because each of those could leave an account that depends on it without its channels.

/** `/admin/users/:userId/…`: the same handlers as for the caller's own sources, for that account. */
const ofAccount = (handler: (ctx: SourceContext) => Promise<Response>) => async (ctx: AuthedContext) => {
  const owner = await findUserById(ctx.env.DB, ctx.params.userId as string);
  if (owner === null) throw notFound();
  return handler({ ...ctx, owner });
};

/** The stored address and credentials: the only answer to a browser that holds them. */
async function revealSource(ctx: SourceContext): Promise<Response> {
  const row = await ownedSource(ctx);
  // Written first, so nothing is shown without its entry.
  await batchWithAudit(ctx.env.DB, [], [sourceEntry(ctx, "source.reveal", row)]);
  return json({ [row.kind]: await decryptConfig(ctx.env, row) });
}

/** Sources without an owner yet, who may still use them, and how many own sources each account has. */
async function listSharedSources(ctx: AuthedContext): Promise<Response> {
  const { DB } = ctx.env;
  const [sources, access, owned] = await DB.batch([
    DB.prepare(`SELECT ${SOURCE_COLUMNS} FROM sources WHERE owner_id IS NULL ORDER BY position, name, id`),
    DB.prepare(
      `SELECT a.source_id, a.user_id FROM source_access a JOIN sources s ON s.id = a.source_id
       WHERE s.owner_id IS NULL ORDER BY a.user_id`,
    ),
    DB.prepare(
      `SELECT u.id AS user_id, COUNT(s.id) AS total, COALESCE(SUM(s.enabled), 0) AS enabled
       FROM users u LEFT JOIN sources s ON s.owner_id = u.id GROUP BY u.id ORDER BY u.created_at, u.id`,
    ),
  ]);
  const accessRows = (access?.results ?? []) as { source_id: string; user_id: string }[];
  const rows = (sources?.results ?? []) as SourceRow[];
  return json({
    sources: (await sourcesJson(DB, rows)).map((source) => ({
      ...source,
      accessUserIds: accessRows.filter((a) => a.source_id === source.id).map((a) => a.user_id),
    })),
    owned: ((owned?.results ?? []) as { user_id: string; total: number; enabled: number }[]).map((row) => ({
      userId: row.user_id,
      total: row.total,
      enabled: row.enabled,
    })),
  });
}

/**
 * Gives a source from before ownership to one of the accounts that use it, and ends everyone
 * else's access; one that no account uses goes only to the administrator who asks, who once
 * entered it. Nothing is copied. Refused while another enabled account that uses it has no
 * enabled source of its own, so nobody loses their channels. Sources of the same provider
 * account move together.
 */
async function assignOwner(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const body = await readJsonObject(ctx.request);
  const fields = new Fields();
  const ownerId = requiredText(body, "ownerId", fields, { min: 1, max: 64 });
  fields.check();
  if (ownerId === undefined) return fields.unreachable();

  await fillFingerprints(env);
  const row = await env.DB.prepare("SELECT id, cred_fp FROM sources WHERE id = ?1 AND owner_id IS NULL")
    .bind(ctx.params.id)
    .first<{ id: string; cred_fp: string | null }>();
  if (row === null) throw notFound();
  if (row.cred_fp === null) throw new ApiError(500, "internal"); // The stored source cannot be read.
  const unit = "(SELECT id FROM sources WHERE owner_id IS NULL AND cred_fp = ?1)";
  const candidate = await env.DB.prepare(
    `SELECT COUNT(*) AS sources FROM sources s WHERE s.id IN ${unit}
       AND EXISTS (SELECT 1 FROM users u WHERE u.id = ?2 AND u.disabled = 0)
       AND (EXISTS (SELECT 1 FROM source_access a WHERE a.source_id IN ${unit} AND a.user_id = ?2)
         OR (?2 = ?3 AND NOT EXISTS (SELECT 1 FROM source_access a WHERE a.source_id IN ${unit})))`,
  )
    .bind(row.cred_fp, ownerId, auth.user.id)
    .first<{ sources: number }>();
  if (!candidate?.sources) {
    fields.add("ownerId", "invalid");
    fields.check();
  }

  // Everything the decision depends on is asked again inside the update itself.
  const waiting = `SELECT DISTINCT a.user_id FROM source_access a JOIN users u ON u.id = a.user_id
     WHERE a.source_id IN ${unit} AND a.user_id <> ?2 AND u.disabled = 0
       AND NOT EXISTS (SELECT 1 FROM sources o WHERE o.owner_id = a.user_id AND o.enabled = 1 AND o.cred_fp <> ?1)`;
  const move = env.DB.prepare(
    `UPDATE sources SET owner_id = ?2, updated_at = ?3
     WHERE owner_id IS NULL AND cred_fp = ?1
       AND NOT EXISTS (${waiting})
       AND NOT EXISTS (SELECT 1 FROM sources o WHERE o.cred_fp = ?1 AND o.owner_id IS NOT NULL AND o.owner_id <> ?2)
       AND EXISTS (SELECT 1 FROM users u WHERE u.id = ?2 AND u.disabled = 0)`,
  ).bind(row.cred_fp, ownerId, now);
  const [moved] = await batchWithAudit(
    env.DB,
    [move, ...onlyOwnerInAccessList(env.DB, row.cred_fp, ownerId), bumpCatalog(env.DB, now, row.id)],
    [
      {
        at: now,
        actor: actorOf(auth),
        action: "source.owner",
        targetType: "source",
        targetId: row.id,
        detail: { ownerId, sources: candidate?.sources ?? 0 },
        account: otherAccount(actorOf(auth), ownerId),
        onlyIf: "source",
      },
    ],
  );
  if (!moved?.meta.changes) {
    const { results } = await env.DB.prepare(waiting).bind(row.cred_fp, ownerId).all<{ user_id: string }>();
    if (results.length > 0) {
      throw new ApiError(409, "own_source_missing", undefined, undefined, { userIds: results.map((r) => r.user_id) });
    }
    throw conflict("source_in_use");
  }
  return json({ moved: moved.meta.changes });
}

export function registerAdminSourceRoutes(router: Router): void {
  router.admin("GET", "/admin/sources", listSharedSources);
  router.admin("POST", "/admin/sources/:id/owner", assignOwner);
  registerSourceRoutes(router.admin.bind(router), "/admin/users/:userId/sources", ofAccount);
  router.admin("POST", "/admin/users/:userId/sources/:id/reveal", ofAccount(revealSource), { limit: RULES.sourceReveal });
}
