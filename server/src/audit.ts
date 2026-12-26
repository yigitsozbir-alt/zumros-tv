import { AUDIT_KEPT, crossedTrimPoint, purgeOldCodes, trimNewest } from "./retention";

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
  | "source.create"
  | "source.update"
  | "source.delete"
  | "source.owner"
  | "source.refresh"
  | "source.test"
  | "password.change";

export interface Actor {
  userId: string;
  username: string;
  deviceId: string | null;
}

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
  /** Written only if a statement before it in the batch wrote the target source at `at`. */
  ifWritten?: boolean;
}

export function auditStatement(db: D1Database, entry: AuditInput): D1PreparedStatement {
  return db
    .prepare(
      `INSERT INTO audit (at, actor_user_id, actor_username, actor_device_id, action, target_type, target_id, detail)
       SELECT ?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8
       WHERE ?9 = 0 OR EXISTS (SELECT 1 FROM sources WHERE id = ?7 AND updated_at = ?1)`,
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
      entry.ifWritten ? 1 : 0,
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
    await db.batch([trimNewest(db, "audit", AUDIT_KEPT), purgeOldCodes(db, now)]);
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
}

export const AUDIT_COLUMNS =
  "id, at, actor_user_id, actor_username, actor_device_id, action, target_type, target_id, detail";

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
    detail: row.detail === null ? null : (JSON.parse(row.detail) as unknown),
  };
}

export type { AuditRow };
