import type { Platform } from "./validation";

export type Role = "admin" | "user";

export interface UserRow {
  id: string;
  username: string;
  display_name: string;
  role: Role;
  disabled: number;
  kdf_salt: string | null;
  kdf_iterations: number | null;
  auth_hash: string | null;
  created_at: number;
}

export interface DeviceRow {
  id: string;
  user_id: string;
  name: string;
  platform: Platform;
  app_version: string | null;
  token_hash: string;
  created_at: number;
  last_seen_at: number;
  expires_at: number | null;
  revoked_at: number | null;
}

export const USER_COLUMNS =
  "id, username, display_name, role, disabled, kdf_salt, kdf_iterations, auth_hash, created_at";
export const DEVICE_COLUMNS =
  "id, user_id, name, platform, app_version, token_hash, created_at, last_seen_at, expires_at, revoked_at";

const DAY = 24 * 60 * 60 * 1000;
/** Panel sessions end 12 hours after sign-in. */
export const WEB_SESSION_MS = 12 * 60 * 60 * 1000;
/** Android devices end after 180 days without use. */
export const ANDROID_IDLE_MS = 180 * DAY;
/** `last_seen_at` is written at most this often per device. */
export const LAST_SEEN_INTERVAL_MS = 5 * 60 * 1000;

/** True when the device can no longer authenticate for age (revocation is checked apart). */
export function deviceExpired(device: DeviceRow, now: number): boolean {
  if (device.platform === "web") return device.expires_at === null || device.expires_at <= now;
  return device.last_seen_at + ANDROID_IDLE_MS <= now;
}

export function userJson(user: UserRow) {
  return {
    id: user.id,
    username: user.username,
    displayName: user.display_name,
    role: user.role,
    disabled: user.disabled === 1,
    hasPassword: user.auth_hash !== null,
    createdAt: user.created_at,
  };
}

export function deviceJson(device: DeviceRow, currentDeviceId: string | null) {
  return {
    id: device.id,
    userId: device.user_id,
    name: device.name,
    platform: device.platform,
    appVersion: device.app_version,
    createdAt: device.created_at,
    lastSeenAt: device.last_seen_at,
    revokedAt: device.revoked_at,
    current: device.id === currentDeviceId,
  };
}

/**
 * Increments the catalog revision (and records when), inside the caller's batch. With
 * `sourceId`, only if a statement before it wrote that source at `now`.
 */
export function bumpCatalog(db: D1Database, now: number, sourceId: string | null = null): D1PreparedStatement {
  return db
    .prepare(
      `UPDATE meta SET value = CASE key WHEN 'catalog_rev' THEN value + 1 ELSE ?1 END
       WHERE key IN ('catalog_rev', 'catalog_changed_at')
         AND (?2 IS NULL OR EXISTS (SELECT 1 FROM sources WHERE id = ?2 AND updated_at = ?1))`,
    )
    .bind(now, sourceId);
}

/** Revokes every active device of a user, inside the caller's batch. */
export function revokeUserDevices(db: D1Database, userId: string, now: number): D1PreparedStatement {
  return db.prepare("UPDATE devices SET revoked_at = ?1 WHERE user_id = ?2 AND revoked_at IS NULL").bind(now, userId);
}

export function maxUsers(raw: string | undefined): number {
  const value = raw === undefined ? NaN : Number(raw.trim());
  return Number.isSafeInteger(value) && value >= 1 ? value : 2;
}
