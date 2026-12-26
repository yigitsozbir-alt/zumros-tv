import { ApiError, DEFAULT_BODY_LIMIT, badRequest, isObject, json, notFound, rawJson, readJsonObject } from "../http";
import { usableBy } from "../ownership";
import type { AuthedContext, Router } from "../router";
import { Fields } from "../validation";
import { ifNoneMatchHits } from "./catalog";

const LINEUP_LIMIT = 1_000_000;

interface DocumentRow {
  rev: number;
  updated_at: number;
  body: string;
}

/** The stored document as response JSON text, without parsing and re-encoding the body. */
function documentJson(row: DocumentRow): string {
  return `{"rev":${row.rev},"updatedAt":${row.updated_at},"doc":${row.body}}`;
}

function etagOf(rev: number): string {
  return `"${rev}"`;
}

export const lineupName = (sourceId: string) => `lineup:${sourceId}`;

/** Resolves the document name for the route, answering 404 for a source the caller may not use. */
async function documentName(ctx: AuthedContext): Promise<string> {
  const sourceId = ctx.params.sourceId;
  if (sourceId === undefined) return "settings";
  const access = await ctx.env.DB.prepare(`SELECT 1 AS one FROM sources s WHERE s.id = ?1 AND ${usableBy("?2")}`)
    .bind(sourceId, ctx.auth.user.id)
    .first();
  if (access === null) throw notFound();
  return lineupName(sourceId);
}

async function readStored(db: D1Database, userId: string, name: string): Promise<DocumentRow | null> {
  return db
    .prepare("SELECT rev, updated_at, body FROM documents WHERE user_id = ?1 AND name = ?2")
    .bind(userId, name)
    .first<DocumentRow>();
}

async function getDocument(ctx: AuthedContext): Promise<Response> {
  const name = await documentName(ctx);
  const row = await readStored(ctx.env.DB, ctx.auth.user.id, name);
  if (row === null) throw notFound();
  const etag = etagOf(row.rev);
  if (ifNoneMatchHits(ctx.request.headers.get("If-None-Match"), etag)) {
    return new Response(null, { status: 304, headers: { ETag: etag } });
  }
  return rawJson(documentJson(row), 200, { ETag: etag });
}

type Precondition = { kind: "create" } | { kind: "replace"; rev: number };

/** Exactly one of `If-None-Match: *` and `If-Match: "<rev>"`. */
function precondition(request: Request): Precondition {
  const ifMatch = request.headers.get("If-Match");
  const ifNoneMatch = request.headers.get("If-None-Match");
  if (ifMatch === null && ifNoneMatch === null) throw new ApiError(428, "precondition_required");
  if (ifMatch !== null && ifNoneMatch !== null) throw badRequest("Send only one of If-Match and If-None-Match.");
  if (ifNoneMatch !== null) {
    if (ifNoneMatch.trim() !== "*") throw badRequest("If-None-Match must be * when creating a document.");
    return { kind: "create" };
  }
  const match = /^"([1-9]\d{0,15})"$/.exec((ifMatch as string).trim());
  if (match === null) throw badRequest('If-Match must be one revision, such as "7".');
  return { kind: "replace", rev: Number(match[1]) };
}

async function preconditionFailed(db: D1Database, userId: string, name: string): Promise<Response> {
  const current = await readStored(db, userId, name);
  const error = new ApiError(412, "precondition_failed");
  const body = `{"error":${JSON.stringify({ code: error.code, message: error.message })},"current":${
    current === null ? "null" : documentJson(current)
  }}`;
  return rawJson(body, 412);
}

async function putDocument(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const name = await documentName(ctx);
  const condition = precondition(ctx.request);
  const body = await readJsonObject(ctx.request, name === "settings" ? DEFAULT_BODY_LIMIT : LINEUP_LIMIT);
  const fields = new Fields();
  const doc = body.doc;
  if (doc === undefined || doc === null) fields.add("doc", "required");
  else if (!isObject(doc)) fields.add("doc", "invalid");
  else if (doc.schema === undefined || doc.schema === null) fields.add("doc.schema", "required");
  else if (typeof doc.schema !== "number" || !Number.isSafeInteger(doc.schema) || doc.schema < 1) {
    fields.add("doc.schema", "invalid");
  }
  fields.check();
  const text = JSON.stringify(doc);

  const statement =
    condition.kind === "create"
      ? env.DB.prepare(
          `INSERT INTO documents (user_id, name, rev, updated_at, body) VALUES (?1, ?2, 1, ?3, ?4)
           ON CONFLICT (user_id, name) DO NOTHING
           RETURNING rev, updated_at`,
        ).bind(auth.user.id, name, now, text)
      : env.DB.prepare(
          `UPDATE documents SET rev = rev + 1, updated_at = ?3, body = ?4
           WHERE user_id = ?1 AND name = ?2 AND rev = ?5
           RETURNING rev, updated_at`,
        ).bind(auth.user.id, name, now, text, condition.rev);
  const stored = await statement.first<{ rev: number; updated_at: number }>();
  if (stored === null) return preconditionFailed(env.DB, auth.user.id, name);
  return json({ rev: stored.rev, updatedAt: stored.updated_at }, 200, { ETag: etagOf(stored.rev) });
}

export function registerDocumentRoutes(router: Router): void {
  router.user("GET", "/me/settings", getDocument);
  router.user("PUT", "/me/settings", putDocument);
  router.user("GET", "/me/lineups/:sourceId", getDocument);
  router.user("PUT", "/me/lineups/:sourceId", putDocument);
}
