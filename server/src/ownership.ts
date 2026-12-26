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

/** The provider account behind a source, whichever way its address is written. */
function providerAccount(config: SourceConfig): string {
  const xtream = (url: URL, path: string, username: string, password: string) =>
    JSON.stringify(["xtream", url.host, path.replace(/\/+$/, ""), username, password]);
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
  return JSON.stringify(["m3u", url.host, url.pathname, url.username, url.password, query]);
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
