import { ApiError, json } from "../http";
import { usableBy } from "../ownership";
import type { AuthedContext, Router } from "../router";
import { SOURCE_COLUMNS, type SourceRow, decryptConfig } from "../sources";

/** True when an If-None-Match header lists `etag` (weak comparison) or is `*`. */
export function ifNoneMatchHits(header: string | null, etag: string): boolean {
  if (header === null) return false;
  const opaque = (tag: string) => tag.trim().replace(/^W\//, "");
  return header.split(",").some((tag) => tag.trim() === "*" || opaque(tag) === opaque(etag));
}

async function catalog(ctx: AuthedContext): Promise<Response> {
  const { env, auth, now } = ctx;
  // The only route that answers a source's address and credentials: only the app needs them.
  if (auth.device.platform === "web") throw new ApiError(403, "android_only");
  // One batch is one transaction: the revision and the list always belong together.
  const [revResult, sourcesResult] = await env.DB.batch([
    env.DB.prepare("SELECT value FROM meta WHERE key = 'catalog_rev'"),
    env.DB.prepare(
      `SELECT ${SOURCE_COLUMNS.split(", ").map((c) => `s.${c}`).join(", ")}
       FROM sources s WHERE s.enabled = 1 AND ${usableBy("?1")}
       ORDER BY s.position, s.name, s.id`,
    ).bind(auth.user.id),
  ]);
  const revision = `c${(revResult?.results[0] as { value: number } | undefined)?.value ?? 0}`;
  const etag = `W/"${revision}"`;
  if (ifNoneMatchHits(ctx.request.headers.get("If-None-Match"), etag)) {
    return new Response(null, { status: 304, headers: { ETag: etag } });
  }
  const rows = (sourcesResult?.results ?? []) as SourceRow[];
  const sources = [];
  for (const row of rows) {
    const config = await decryptConfig(env, row);
    sources.push({
      id: row.id,
      name: row.name,
      kind: row.kind,
      position: row.position,
      version: row.version,
      updatedAt: row.updated_at,
      ...("url" in config
        ? { m3u: { url: config.url } }
        : { xtream: { server: config.server, username: config.username, password: config.password } }),
    });
  }
  return json({ revision, serverTime: now, sources }, 200, { ETag: etag });
}

export function registerCatalogRoutes(router: Router): void {
  router.user("GET", "/catalog", catalog);
}
