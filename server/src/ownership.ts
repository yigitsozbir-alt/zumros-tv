import { hmac, toHex } from "./crypto";
import type { Env } from "./env";
import { pepperKey } from "./secrets";
import { type SourceConfig, type SourceRow, decryptConfig } from "./sources";

/**
 * SQL condition: the account bound to `user` may use source `s`. It owns the source, or the
 * source is from before ownership (no owner yet) and was shared with this account then.
 */
export function usableBy(user: string): string {
  return `(s.owner_id = ${user} OR (s.owner_id IS NULL AND EXISTS (
    SELECT 1 FROM source_access a WHERE a.source_id = s.id AND a.user_id = ${user})))`;
}

/**
 * Leaves the owner alone in the access list of its sources of this provider account. This version
 * reads that list only for sources without an owner; the one before ownership reads nothing else,
 * so if it ever has to run again, nobody loses a source and nobody gets another's.
 */
export function onlyOwnerInAccessList(db: D1Database, fingerprint: string, ownerId: string): D1PreparedStatement[] {
  const owned = "(SELECT id FROM sources WHERE cred_fp = ?1 AND owner_id = ?2)";
  return [
    db.prepare(`DELETE FROM source_access WHERE source_id IN ${owned} AND user_id <> ?2`).bind(fingerprint, ownerId),
    db
      .prepare(`INSERT OR IGNORE INTO source_access (source_id, user_id) SELECT id, owner_id FROM sources WHERE id IN ${owned}`)
      .bind(fingerprint, ownerId),
  ];
}

/** Host and port; "example.com." is the same host as "example.com". */
const hostOf = (url: URL) => url.host.replace(/\.(?=:|$)/, "");

/** The provider account behind a source, whichever way its address is written. */
function providerAccount(config: SourceConfig): string {
  const xtream = (url: URL, path: string, username: string, password: string) =>
    JSON.stringify(["xtream", hostOf(url), path.replace(/\/+$/, ""), username, password]);
  if ("server" in config) {
    const url = new URL(config.server);
    return xtream(url, url.pathname, config.username, config.password);
  }
  const url = new URL(config.url);
  const username = url.searchParams.get("username");
  const password = url.searchParams.get("password");
  // An Xtream panel's own playlist address is the same account as its host and credentials.
  if (/\/get\.php$/i.test(url.pathname) && username && password) {
    return xtream(url, url.pathname.replace(/\/get\.php$/i, ""), username, password);
  }
  const query = [...url.searchParams].map(([name, value]) => JSON.stringify([name, value])).sort();
  return JSON.stringify(["m3u", hostOf(url), url.pathname, url.username, url.password, query]);
}

export async function credentialFingerprint(env: Env, config: SourceConfig): Promise<string> {
  return toHex(await hmac(await pepperKey(env), `credfp:${providerAccount(config)}`));
}

/** Gives sources from before ownership their fingerprint, so a copy of one can be refused. */
export async function fillFingerprints(env: Env): Promise<void> {
  const { results } = await env.DB.prepare("SELECT id, config FROM sources WHERE cred_fp IS NULL").all<
    Pick<SourceRow, "id" | "config">
  >();
  for (const row of results) {
    let config: SourceConfig;
    try {
      config = await decryptConfig(env, row);
    } catch {
      continue; // Unreadable with the current key: nobody can enter a copy of it either.
    }
    await env.DB.prepare("UPDATE sources SET cred_fp = ?1 WHERE id = ?2 AND config = ?3 AND cred_fp IS NULL")
      .bind(await credentialFingerprint(env, config), row.id, row.config)
      .run();
  }
}
