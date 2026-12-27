/** Trimming runs inside inserting requests, about once per this many inserted rows. */
export const TRIM_EVERY = 50;

export const HISTORY_PER_USER = 500;
export const EVENTS_KEPT = 2000;
export const AUDIT_KEPT = 5000;

/** True when the ids `lastId - count + 1 … lastId` include a multiple of TRIM_EVERY. */
export function crossedTrimPoint(lastId: number, count: number): boolean {
  return count > 0 && lastId % TRIM_EVERY < count;
}

export function trimHistory(db: D1Database): D1PreparedStatement {
  return db
    .prepare(
      `DELETE FROM history WHERE id IN (
         SELECT id FROM (
           SELECT id, ROW_NUMBER() OVER (PARTITION BY user_id ORDER BY started_at DESC, id DESC) AS rank
           FROM history
         ) WHERE rank > ?1
       )`,
    )
    .bind(HISTORY_PER_USER);
}

export function trimEvents(db: D1Database): D1PreparedStatement {
  return db
    .prepare("DELETE FROM events WHERE id <= (SELECT id FROM events ORDER BY id DESC LIMIT 1 OFFSET ?1)")
    .bind(EVENTS_KEPT);
}

/** The newest entries of each kind: the administrator's accesses never make room for the others. */
export function trimAudit(db: D1Database): D1PreparedStatement[] {
  return ["account_id IS NULL", "account_id IS NOT NULL"].map((kind) =>
    db
      .prepare(`DELETE FROM audit WHERE ${kind} AND id <= (SELECT id FROM audit WHERE ${kind} ORDER BY id DESC LIMIT 1 OFFSET ?1)`)
      .bind(AUDIT_KEPT),
  );
}

/** Used and expired codes stop mattering a day after expiry. */
export function purgeOldCodes(db: D1Database, now: number): D1PreparedStatement {
  return db.prepare("DELETE FROM codes WHERE expires_at < ?1").bind(now - 24 * 60 * 60 * 1000);
}
