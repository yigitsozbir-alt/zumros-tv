import { rateLimited } from "./http";

const MINUTE = 60_000;

/** A fixed-window limit (docs/api.md §6). Keys look like `<name>:<scope>:<subject>`. */
export interface RateRule {
  name: string;
  scope: "ip" | "username" | "device" | "user" | "global";
  limit: number;
  windowMs: number;
}

export const RULES = {
  setup: { name: "setup", scope: "ip", limit: 5, windowMs: 60 * MINUTE },
  prelogin: { name: "prelogin", scope: "ip", limit: 30, windowMs: 15 * MINUTE },
  loginFailIp: { name: "login_fail", scope: "ip", limit: 10, windowMs: 15 * MINUTE },
  loginFailUser: { name: "login_fail", scope: "username", limit: 5, windowMs: 15 * MINUTE },
  codeLogin: { name: "code_login", scope: "ip", limit: 10, windowMs: 15 * MINUTE },
  acceptInvite: { name: "accept_invite", scope: "ip", limit: 10, windowMs: 15 * MINUTE },
  pairingStart: { name: "pairing_start", scope: "ip", limit: 10, windowMs: 15 * MINUTE },
  // A TV checks every 5 s for 15 minutes: 180 checks; a little room for a second TV.
  pairingClaim: { name: "pairing_claim", scope: "ip", limit: 400, windowMs: 15 * MINUTE },
  pairingApprove: { name: "pairing_approve", scope: "user", limit: 20, windowMs: 15 * MINUTE },
  sourceTest: { name: "source_test", scope: "user", limit: 10, windowMs: 10 * MINUTE },
  // Every account can test a source now, so the server's own outgoing requests have a ceiling too.
  sourceTestGlobal: { name: "source_test", scope: "global", limit: 40, windowMs: 10 * MINUTE },
  // Shows a stored address and password; enough to repair a few sources, not to walk through many.
  sourceReveal: { name: "source_reveal", scope: "user", limit: 20, windowMs: 60 * MINUTE },
  friendCode: { name: "friend_code", scope: "user", limit: 10, windowMs: 60 * MINUTE },
  friendTryUser: { name: "friend_try", scope: "user", limit: 10, windowMs: 15 * MINUTE },
  friendTryIp: { name: "friend_try", scope: "ip", limit: 30, windowMs: 15 * MINUTE },
  roomCreate: { name: "room_create", scope: "user", limit: 20, windowMs: 60 * MINUTE },
  roomConnect: { name: "room_connect", scope: "device", limit: 120, windowMs: 10 * MINUTE },
  inboxConnect: { name: "inbox_connect", scope: "device", limit: 60, windowMs: 10 * MINUTE },
  history: { name: "history", scope: "device", limit: 60, windowMs: 10 * MINUTE },
  reports: { name: "reports", scope: "device", limit: 60, windowMs: 10 * MINUTE },
  writes: { name: "writes", scope: "device", limit: 300, windowMs: 10 * MINUTE },
} satisfies Record<string, RateRule>;

// Windows end at most an hour after they start; older rows are dead weight.
const STALE_AFTER_MS = 2 * 60 * MINUTE;

function key(rule: RateRule, subject: string): string {
  return `${rule.name}:${rule.scope}:${subject}`;
}

function windowStart(rule: RateRule, now: number): number {
  return Math.floor(now / rule.windowMs) * rule.windowMs;
}

function retryAfter(rule: RateRule, start: number, now: number): number {
  return Math.max(1, Math.ceil((start + rule.windowMs - now) / 1000));
}

/** Statement that counts one hit in the current window and returns the new count. */
export function hitStatement(db: D1Database, rule: RateRule, subject: string, now: number): D1PreparedStatement {
  return db
    .prepare(
      `INSERT INTO rate_limits (key, window_start, count) VALUES (?1, ?2, 1)
       ON CONFLICT (key) DO UPDATE SET
         count = CASE WHEN rate_limits.window_start = excluded.window_start THEN rate_limits.count + 1 ELSE 1 END,
         window_start = excluded.window_start
       RETURNING count`,
    )
    .bind(key(rule, subject), windowStart(rule, now));
}

/** Counts this request; answers 429 once the window's limit is exceeded. */
export async function consume(db: D1Database, rule: RateRule, subject: string, now: number): Promise<void> {
  const row = await hitStatement(db, rule, subject, now).first<{ count: number }>();
  const count = row?.count ?? 1;
  // Cheap housekeeping on roughly one new window in fifty, never on a timer.
  if (count === 1 && Math.random() < 1 / 50) {
    await db.prepare("DELETE FROM rate_limits WHERE window_start < ?1").bind(now - STALE_AFTER_MS).run();
  }
  if (count > rule.limit) throw rateLimited(retryAfter(rule, windowStart(rule, now), now));
}

/**
 * Answers 429 when any of the counters is already at its limit, without counting this
 * request (for limits that count only failures).
 */
export async function ensureBelow(db: D1Database, checks: [RateRule, string][], now: number): Promise<void> {
  if (checks.length === 0) return;
  const keys = checks.map(([rule, subject]) => key(rule, subject));
  const placeholders = keys.map((_, i) => `?${i + 1}`).join(", ");
  const { results } = await db
    .prepare(`SELECT key, window_start, count FROM rate_limits WHERE key IN (${placeholders})`)
    .bind(...keys)
    .all<{ key: string; window_start: number; count: number }>();
  let wait = 0;
  for (const [rule, subject] of checks) {
    const row = results.find((r) => r.key === key(rule, subject));
    if (row && row.window_start === windowStart(rule, now) && row.count >= rule.limit) {
      wait = Math.max(wait, retryAfter(rule, row.window_start, now));
    }
  }
  if (wait > 0) throw rateLimited(wait);
}

export function clientIp(request: Request): string {
  const ip = request.headers.get("CF-Connecting-IP")?.trim();
  return ip && ip.length <= 64 ? ip : "unknown";
}
