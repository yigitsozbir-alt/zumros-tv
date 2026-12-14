/** Bindings, variables and secrets of the Worker (docs/backend.md §3). */
export interface Env {
  DB: D1Database;
  ASSETS: Fetcher;
  /** Base64 of 32 random bytes: HMAC key for password keys, codes and fake salts. */
  PEPPER?: string;
  /** Base64 of 32 random bytes: AES-256-GCM key for source addresses and credentials. */
  SOURCE_KEY?: string;
  /** At least 32 characters; allows POST /setup while set. */
  BOOTSTRAP_TOKEN?: string;
  MAX_USERS?: string;
  /** Owner-configured authorized HTTPS HLS URL for the ATV M3U endpoint. */
  ATV_STREAM_URL?: string;
}
