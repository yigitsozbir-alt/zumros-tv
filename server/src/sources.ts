import { decryptText, encryptText } from "./crypto";
import type { Env } from "./env";
import { type JsonObject, internal } from "./http";
import { sourceKey } from "./secrets";
import { Fields, type TextRule, checkText, optionalObject, requiredObject } from "./validation";

export type SourceKind = "m3u" | "xtream";

export interface M3uConfig {
  url: string;
}

export interface XtreamConfig {
  server: string;
  username: string;
  password: string;
}

export type SourceConfig = M3uConfig | XtreamConfig;

export interface SourceRow {
  id: string;
  name: string;
  kind: SourceKind;
  enabled: number;
  position: number;
  version: number;
  config: string;
  display_host: string;
  display_username: string | null;
  created_at: number;
  updated_at: number;
  refresh_requested_at: number | null;
  test_at: number | null;
  test_outcome: string | null;
  test_http_status: number | null;
  test_latency_ms: number | null;
  /** NULL only for a source from before ownership (migration 0003). */
  owner_id: string | null;
}

export const SOURCE_COLUMNS =
  "id, name, kind, enabled, position, version, config, display_host, display_username, created_at, updated_at, " +
  "refresh_requested_at, test_at, test_outcome, test_http_status, test_latency_ms, owner_id";

export const SOURCE_NAME: TextRule = { min: 1, max: 80 };
export const MAX_POSITION = 9999;
const CREDENTIAL: TextRule = { min: 1, max: 128, pattern: /^[^/]*$/ };
// Whitespace inside an address is never valid; the URL parser would silently re-encode it.
const NO_SPACE = /^\S+$/;

function parseHttpUrl(value: string): URL | null {
  let url: URL;
  try {
    url = new URL(value);
  } catch {
    return null;
  }
  if ((url.protocol !== "http:" && url.protocol !== "https:") || url.hostname === "") return null;
  return url;
}

/** `m3u.url`: an absolute http(s) URL with a host, ≤ 2 048 characters; stored as given. */
export function checkM3uUrl(value: unknown, path: string, fields: Fields): string | undefined {
  const text = checkText(value, path, fields, { min: 1, max: 2048, pattern: NO_SPACE });
  if (text === undefined) return undefined;
  if (parseHttpUrl(text) === null) {
    fields.add(path, "invalid");
    return undefined;
  }
  return text;
}

/**
 * `xtream.server`: http(s), host, optional port and path; no query, fragment or user info;
 * ≤ 512 characters. Returned normalized, without a trailing slash.
 */
export function checkXtreamServer(value: unknown, path: string, fields: Fields): string | undefined {
  const text = checkText(value, path, fields, { min: 1, max: 512, pattern: NO_SPACE });
  if (text === undefined) return undefined;
  const url = parseHttpUrl(text);
  if (url === null || text.includes("?") || text.includes("#") || url.username !== "" || url.password !== "") {
    fields.add(path, "invalid");
    return undefined;
  }
  return url.origin + url.pathname.replace(/\/+$/, "");
}

export function checkCredential(value: unknown, path: string, fields: Fields): string | undefined {
  return checkText(value, path, fields, CREDENTIAL);
}

function absent(value: unknown): boolean {
  return value === undefined || value === null;
}

/** Validates the kind-specific object of a create request; exactly that object may be present. */
export function newSourceConfig(body: JsonObject, kind: SourceKind, fields: Fields): SourceConfig | undefined {
  if (body[kind === "m3u" ? "xtream" : "m3u"] !== undefined) fields.add(kind === "m3u" ? "xtream" : "m3u", "not_allowed");
  const object = requiredObject(body, kind, fields);
  if (object === undefined) return undefined;
  if (kind === "m3u") {
    if (absent(object.url)) fields.add("m3u.url", "required");
    const url = absent(object.url) ? undefined : checkM3uUrl(object.url, "m3u.url", fields);
    return url === undefined ? undefined : { url };
  }
  for (const key of ["server", "username", "password"]) {
    if (absent(object[key])) fields.add(`xtream.${key}`, "required");
  }
  const patch = xtreamPatch(object, fields);
  if (patch.server === undefined || patch.username === undefined || patch.password === undefined) return undefined;
  return { server: patch.server, username: patch.username, password: patch.password };
}

export type ConfigPatch = Partial<M3uConfig> & Partial<XtreamConfig>;

function xtreamPatch(object: JsonObject, fields: Fields): ConfigPatch {
  return {
    server: absent(object.server) ? undefined : checkXtreamServer(object.server, "xtream.server", fields),
    username: absent(object.username) ? undefined : checkCredential(object.username, "xtream.username", fields),
    password: absent(object.password) ? undefined : checkCredential(object.password, "xtream.password", fields),
  };
}

/**
 * Validates the kind-specific object of an update. `undefined` means no change requested;
 * the other kind's object is refused because a source's kind never changes.
 */
export function sourceConfigPatch(body: JsonObject, kind: SourceKind, fields: Fields): ConfigPatch | undefined {
  if (body[kind === "m3u" ? "xtream" : "m3u"] !== undefined) fields.add(kind === "m3u" ? "xtream" : "m3u", "not_allowed");
  const object = optionalObject(body, kind, fields);
  if (object === undefined) return undefined;
  if (kind === "m3u") {
    if (absent(object.url)) fields.add("m3u.url", "required");
    return { url: absent(object.url) ? undefined : checkM3uUrl(object.url, "m3u.url", fields) };
  }
  // An explicit null cannot clear a credential.
  for (const key of ["server", "username", "password"]) {
    if (object[key] === null) fields.add(`xtream.${key}`, "invalid");
  }
  return xtreamPatch(object, fields);
}

/**
 * A stored username or password never goes to another server just because the address was
 * changed: a new server address needs both typed again.
 */
export function requireCredentialsForNewServer(current: SourceConfig, patch: ConfigPatch, fields: Fields): void {
  if (!("server" in current) || patch.server === undefined || patch.server === current.server) return;
  if (patch.username === undefined) fields.add("xtream.username", "required");
  if (patch.password === undefined) fields.add("xtream.password", "required");
}

/** Omitted fields keep their stored values. */
export function applyConfigPatch(current: SourceConfig, patch: ConfigPatch): SourceConfig {
  if ("url" in current) return { url: patch.url ?? current.url };
  return {
    server: patch.server ?? current.server,
    username: patch.username ?? current.username,
    password: patch.password ?? current.password,
  };
}

export function sameConfig(a: SourceConfig, b: SourceConfig): boolean {
  if ("url" in a && "url" in b) return a.url === b.url;
  if ("server" in a && "server" in b) return a.server === b.server && a.username === b.username && a.password === b.password;
  return false;
}

/** Keeps the first characters and masks the rest; short names keep fewer, so none is shown whole. */
export function maskUsername(username: string): string {
  const chars = [...username];
  const keep = Math.min(2, Math.floor(chars.length / 2));
  return chars.slice(0, keep).join("") + "\u2022\u2022\u2022";
}

export function displayOf(config: SourceConfig): { host: string; username: string | null } {
  if ("url" in config) return { host: new URL(config.url).host, username: null };
  return { host: new URL(config.server).host, username: maskUsername(config.username) };
}

export async function encryptConfig(env: Env, sourceId: string, config: SourceConfig): Promise<string> {
  const plain = "url" in config ? { url: config.url } : { server: config.server, username: config.username, password: config.password };
  return encryptText(await sourceKey(env), JSON.stringify(plain), `source:${sourceId}`);
}

export async function decryptConfig(env: Env, row: Pick<SourceRow, "id" | "config">): Promise<SourceConfig> {
  const key = await sourceKey(env);
  try {
    return JSON.parse(await decryptText(key, row.config, `source:${row.id}`)) as SourceConfig;
  } catch {
    console.error(`Source ${row.id} could not be decrypted with the current SOURCE_KEY.`);
    throw internal();
  }
}
