import { crossedTrimPoint, purgeOldCodes, trimAudit } from "./retention";

export type AuditAction =
  | "setup.complete"
  | "auth.login"
  | "auth.login_failed"
  | "auth.code_login"
  | "auth.pairing_login"
  | "pairing.approve"
  | "auth.logout"
  | "invite.create"
  | "invite.accept"
  | "signin_code.create"
  | "user.create"
  | "user.update"
  | "user.revoke_devices"
  | "device.revoke"
  | "source.view"
  | "source.reveal"
  | "source.create"
  | "source.update"
  | "source.delete"
  | "source.owner"
  | "source.refresh"
  | "source.test"
  | "diagnostics.view"
  | "password.change";

export interface Actor {
  userId: string;
  username: string;
  deviceId: string | null;
}

/** For an entry's `account`: the other account the administrator acts on; null on their own. */
export function otherAccount(actor: Actor, userId: string): string | null {
  return userId === actor.userId ? null : userId;
}

// Entries that hold only if a statement before them in the batch did what they say.
const DONE = {
  always: "1",
  source: "EXISTS (SELECT 1 FROM sources WHERE id = ?7 AND updated_at = ?1)",
  pairing: "EXISTS (SELECT 1 FROM pairings WHERE user_id = ?7 AND approved_by = ?2 AND approved_at = ?1)",
};

/**
 * One audit entry. `detail` must never hold a password, key, token, code, address or
 * credential: callers pass names, ids, enums and counts only.
 */
export interface AuditInput {
  at: number;
  actor: Actor | null;
  action: AuditAction;
  targetType?: "user" | "device" | "source" | null;
  targetId?: string | null;
  detail?: Record<string, string | number | boolean | null | string[]> | null;
  /** The other account this is an access to: these entries are kept apart (retention.ts). */
  account?: string | null;
  /** Written only if a statement before it in the batch wrote the source, or approved the TV. */
  onlyIf?: Exclude<keyof typeof DONE, "always">;
}

export function auditStatement(db: D1Database, entry: AuditInput): D1PreparedStatement {
  return db
    .prepare(
      `INSERT INTO audit (at, actor_user_id, actor_username, actor_device_id, action, target_type, target_id, detail, account_id)
       SELECT ?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9 WHERE ${DONE[entry.onlyIf ?? "always"]}`,
    )
    .bind(
      entry.at,
      entry.actor?.userId ?? null,
      entry.actor?.username ?? null,
      entry.actor?.deviceId ?? null,
      entry.action,
      entry.targetType ?? null,
      entry.targetId ?? null,
      entry.detail ? JSON.stringify(entry.detail) : null,
      entry.account ?? null,
    );
}

/**
 * Runs `statements` and the audit inserts as one batch (one transaction), then trims the
 * audit log when the inserts crossed a trim point. Returns the results of `statements`.
 */
export async function batchWithAudit(
  db: D1Database,
  statements: D1PreparedStatement[],
  entries: AuditInput[],
): Promise<D1Result[]> {
  const audits = entries.map((entry) => auditStatement(db, entry));
  const results = await db.batch([...statements, ...audits]);
  const last = results[results.length - 1];
  if (entries.length > 0 && last && crossedTrimPoint(last.meta.last_row_id, entries.length)) {
    const now = entries[0]?.at ?? Date.now();
    await db.batch([...trimAudit(db), purgeOldCodes(db, now)]);
  }
  return results.slice(0, statements.length);
}

interface AuditRow {
  id: number;
  at: number;
  actor_user_id: string | null;
  actor_username: string | null;
  actor_device_id: string | null;
  action: string;
  target_type: string | null;
  target_id: string | null;
  detail: string | null;
  account_id: string | null;
  account_username: string | null;
}

export const AUDIT_SELECT = `SELECT a.id, a.at, a.actor_user_id, a.actor_username, a.actor_device_id, a.action, a.target_type,
    a.target_id, a.detail, a.account_id, u.username AS account_username
  FROM audit a LEFT JOIN users u ON u.id = a.account_id`;

export function auditJson(row: AuditRow) {
  return {
    id: String(row.id),
    at: row.at,
    actor:
      row.actor_user_id === null
        ? null
        : { userId: row.actor_user_id, username: row.actor_username, deviceId: row.actor_device_id },
    action: row.action,
    targetType: row.target_type,
    targetId: row.target_id,
    account: row.account_id === null ? null : { userId: row.account_id, username: row.account_username },
    detail: row.detail === null ? null : (JSON.parse(row.detail) as unknown),
  };
}

export type { AuditRow };
