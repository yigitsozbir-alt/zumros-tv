import type { Actor } from "./audit";
import { SESSION_TOKEN, newSessionToken, sha256Hex } from "./crypto";
import type { Env } from "./env";
import { forbidden, unauthorized } from "./http";
import {
  DEVICE_COLUMNS,
  type DeviceRow,
  LAST_SEEN_INTERVAL_MS,
  USER_COLUMNS,
  type UserRow,
  WEB_SESSION_MS,
  deviceExpired,
  deviceJson,
  userJson,
} from "./model";
import type { DeviceInfo } from "./validation";

export const SESSION_COOKIE = "__Host-zumros_session";

export function sessionCookie(token: string): string {
  return `${SESSION_COOKIE}=${token}; Path=/; HttpOnly; Secure; SameSite=Strict; Max-Age=43200`;
}

export function clearedSessionCookie(): string {
  return `${SESSION_COOKIE}=; Path=/; HttpOnly; Secure; SameSite=Strict; Max-Age=0`;
}

export interface Auth {
  user: UserRow;
  device: DeviceRow;
  method: "bearer" | "cookie";
}

export function actorOf(auth: Auth): Actor {
  return { userId: auth.user.id, username: auth.user.username, deviceId: auth.device.id };
}

function cookieToken(request: Request): string | null {
  const header = request.headers.get("Cookie");
  if (header === null) return null;
  for (const part of header.split(";")) {
    const index = part.indexOf("=");
    if (index > 0 && part.slice(0, index).trim() === SESSION_COOKIE) return part.slice(index + 1).trim();
  }
  return null;
}

export function isSafeMethod(method: string): boolean {
  return method === "GET" || method === "HEAD";
}

/** A request's `Origin`, when present, must be this deployment's own origin. */
export function originAllowed(request: Request, url: URL): boolean {
  const origin = request.headers.get("Origin");
  return origin === null || origin === url.origin;
}

/**
 * Resolves the calling device. A Bearer token wins over the cookie. Cookie-authenticated
 * writes need `X-Zumros-Csrf: 1` and a same-origin `Origin` (when sent).
 */
export async function authenticate(request: Request, env: Env, url: URL, now: number): Promise<Auth> {
  let token: string | null;
  let method: Auth["method"];
  const authorization = request.headers.get("Authorization");
  if (authorization !== null) {
    const match = /^Bearer\s+(\S+)$/i.exec(authorization.trim());
    token = match?.[1] ?? null;
    method = "bearer";
  } else {
    token = cookieToken(request);
    method = "cookie";
    if (token !== null && !isSafeMethod(request.method)) {
      if (request.headers.get("X-Zumros-Csrf") !== "1" || !originAllowed(request, url)) throw forbidden();
    }
  }
  if (token === null || !SESSION_TOKEN.test(token)) throw unauthorized();
  return session(env, "token_hash", await sha256Hex(token), method, now);
}

/** The session of a page that showed a ticket (live-ticket.ts) in place of its cookie. */
export function pageSession(env: Env, deviceId: string, now: number): Promise<Auth> {
  return session(env, "id", deviceId, "cookie", now);
}

async function session(
  env: Env,
  column: "token_hash" | "id",
  value: string,
  method: Auth["method"],
  now: number,
): Promise<Auth> {
  const row = await env.DB.prepare(
    `SELECT ${DEVICE_COLUMNS.split(", ").map((c) => `d.${c} AS d_${c}`).join(", ")},
            ${USER_COLUMNS.split(", ").map((c) => `u.${c} AS u_${c}`).join(", ")}
     FROM devices d JOIN users u ON u.id = d.user_id
     WHERE d.${column} = ?1`,
  )
    .bind(value)
    .first<Record<string, unknown>>();
  if (row === null) throw unauthorized();
  const device = pick<DeviceRow>(row, "d_");
  const user = pick<UserRow>(row, "u_");

  // A panel token only works as the panel's cookie, an Android token only as a Bearer token.
  const expectedMethod = device.platform === "web" ? "cookie" : "bearer";
  if (device.revoked_at !== null || user.disabled === 1 || deviceExpired(device, now) || method !== expectedMethod) {
    throw unauthorized();
  }

  if (now - device.last_seen_at >= LAST_SEEN_INTERVAL_MS) {
    await env.DB.prepare("UPDATE devices SET last_seen_at = ?1 WHERE id = ?2").bind(now, device.id).run();
    device.last_seen_at = now;
  }
  return { user, device, method };
}

function pick<T>(row: Record<string, unknown>, prefix: string): T {
  const out: Record<string, unknown> = {};
  for (const [key, value] of Object.entries(row)) {
    if (key.startsWith(prefix)) out[key.slice(prefix.length)] = value;
  }
  return out as T;
}

export interface NewDevice {
  token: string;
  device: DeviceRow;
  statement: D1PreparedStatement;
}

/** Prepares a signed-in device; the caller runs `statement` in its batch. */
export async function prepareDevice(env: Env, userId: string, info: DeviceInfo, now: number): Promise<NewDevice> {
  const token = newSessionToken();
  const device: DeviceRow = {
    id: crypto.randomUUID(),
    user_id: userId,
    name: info.name,
    platform: info.platform,
    app_version: info.appVersion,
    token_hash: await sha256Hex(token),
    created_at: now,
    last_seen_at: now,
    expires_at: info.platform === "web" ? now + WEB_SESSION_MS : null,
    revoked_at: null,
  };
  const statement = env.DB.prepare(
    `INSERT INTO devices (${DEVICE_COLUMNS}) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)`,
  ).bind(
    device.id,
    device.user_id,
    device.name,
    device.platform,
    device.app_version,
    device.token_hash,
    device.created_at,
    device.last_seen_at,
    device.expires_at,
    device.revoked_at,
  );
  return { token, device, statement };
}

export function sessionJson(user: UserRow, device: DeviceRow, now: number) {
  return { user: userJson(user), device: deviceJson(device, device.id), serverTime: now };
}
