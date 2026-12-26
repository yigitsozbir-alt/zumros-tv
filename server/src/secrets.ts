import { fromBase64, hmac, importAesKey, importHmacKey, toBase64, toHex } from "./crypto";
import type { Env } from "./env";
import { internal } from "./http";

// Imported keys are reused for the isolate's lifetime, keyed by the secret's value so a
// rotated secret is picked up without a restart.
const pepperKeys = new Map<string, Promise<CryptoKey>>();
const sourceKeys = new Map<string, Promise<CryptoKey>>();

function decodeSecret(name: string, value: string | undefined): Uint8Array {
  const bytes = value === undefined ? null : fromBase64(value.trim());
  if (bytes === null || bytes.byteLength !== 32) {
    console.error(`The ${name} secret is missing or is not base64 of 32 bytes; requests that need it fail.`);
    throw internal();
  }
  return bytes;
}

function cachedKey(
  cache: Map<string, Promise<CryptoKey>>,
  name: string,
  value: string | undefined,
  importer: (raw: Uint8Array) => Promise<CryptoKey>,
): Promise<CryptoKey> {
  const cached = value === undefined ? undefined : cache.get(value);
  if (cached !== undefined) return cached;
  const key = importer(decodeSecret(name, value));
  cache.set(value as string, key);
  return key;
}

export function pepperKey(env: Env): Promise<CryptoKey> {
  return cachedKey(pepperKeys, "PEPPER", env.PEPPER, importHmacKey);
}

export function sourceKey(env: Env): Promise<CryptoKey> {
  return cachedKey(sourceKeys, "SOURCE_KEY", env.SOURCE_KEY, importAesKey);
}

/** What `users.auth_hash` stores: base64 of HMAC-SHA256(PEPPER, authKey bytes). */
export async function authKeyHash(env: Env, authKey: Uint8Array): Promise<Uint8Array> {
  return hmac(await pepperKey(env), authKey);
}

/** The salt prelogin answers for an unknown user: stable, and indistinguishable from a real one. */
export async function fakeSalt(env: Env, username: string): Promise<string> {
  const digest = await hmac(await pepperKey(env), `salt:${username}`);
  return toBase64(digest.slice(0, 16));
}

/** Stored form of an invite or sign-in code (already normalized). */
export async function codeHash(env: Env, normalizedCode: string): Promise<string> {
  return toHex(await hmac(await pepperKey(env), `code:${normalizedCode}`));
}

/** Stored form of a friend code (already normalized); its own prefix keeps it apart from sign-in codes. */
export async function friendCodeHash(env: Env, normalizedCode: string): Promise<string> {
  return toHex(await hmac(await pepperKey(env), `friend:${normalizedCode}`));
}

/** Compares a bootstrap token without leaking its length or content through timing. */
export async function bootstrapTokenMatches(env: Env, candidate: string): Promise<boolean> {
  const expected = env.BOOTSTRAP_TOKEN ?? "";
  const key = await pepperKey(env);
  const [a, b] = await Promise.all([hmac(key, `bootstrap:${expected}`), hmac(key, `bootstrap:${candidate}`)]);
  return crypto.subtle.timingSafeEqual(a, b);
}
