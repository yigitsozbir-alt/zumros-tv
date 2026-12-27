import { type AuditInput, batchWithAudit } from "../audit";
import { type Auth, type NewDevice, actorOf, clearedSessionCookie, prepareDevice, sessionCookie, sessionJson } from "../auth";
import { normalizeCode } from "../codes";
import { bytesEqual, fromBase64, toBase64 } from "../crypto";
import type { Env } from "../env";
import { ApiError, invalidCredentials, json, noContent, readJsonObject } from "../http";
import { USER_COLUMNS, type UserRow, revokeUserDevices } from "../model";
import { RULES, consume, ensureBelow, hitStatement } from "../ratelimit";
import { refreshRoomsOf } from "../rooms";
import type { AuthedContext, Context, Router } from "../router";
import { authKeyHash, codeHash, fakeSalt } from "../secrets";
import {
  type Client,
  Fields,
  MIN_ITERATIONS,
  checkKeyBytes,
  requiredDeviceInfo,
  requiredEnum,
  requiredPasswordSetup,
  requiredText,
  requiredUsername,
} from "../validation";

const accountDisabled = () => new ApiError(403, "account_disabled");

export async function findUserByName(db: D1Database, username: string): Promise<UserRow | null> {
  return db.prepare(`SELECT ${USER_COLUMNS} FROM users WHERE username = ?1`).bind(username).first<UserRow>();
}

export async function findUserById(db: D1Database, id: string): Promise<UserRow | null> {
  return db.prepare(`SELECT ${USER_COLUMNS} FROM users WHERE id = ?1`).bind(id).first<UserRow>();
}

/** Checks an authKey against the stored hash; does the same work when there is none. */
export async function authKeyMatches(env: Env, user: UserRow | null, authKey: Uint8Array): Promise<boolean> {
  const computed = await authKeyHash(env, authKey);
  const stored = user?.auth_hash ? fromBase64(user.auth_hash) : null;
  return bytesEqual(computed, stored ?? computed) && stored !== null;
}

/** Counts a failed password check against the IP and the username, and audits it. */
export async function recordLoginFailure(
  ctx: Context,
  username: string,
  user: UserRow | null,
  detail: AuditInput["detail"],
  actor: AuditInput["actor"] = null,
): Promise<void> {
  const { env, now } = ctx;
  await batchWithAudit(
    env.DB,
    [hitStatement(env.DB, RULES.loginFailIp, ctx.ip, now), hitStatement(env.DB, RULES.loginFailUser, username, now)],
    [
      {
        at: now,
        actor,
        action: "auth.login_failed",
        // An unknown name is not recorded: people sometimes type their password there.
        targetType: user ? "user" : null,
        targetId: user?.id ?? null,
        detail,
      },
    ],
  );
}

export function loginFailureChecks(ip: string, username: string): Parameters<typeof ensureBelow>[1] {
  return [
    [RULES.loginFailIp, ip],
    [RULES.loginFailUser, username],
  ];
}

async function prelogin(ctx: Context): Promise<Response> {
  const { env, now } = ctx;
  await consume(env.DB, RULES.prelogin, ctx.ip, now);
  const body = await readJsonObject(ctx.request);
  const fields = new Fields();
  const username = requiredUsername(body, fields);
  fields.check();
  if (username === undefined) return fields.unreachable();

  // Computed for every name so known and unknown names cost the same.
  const fake = await fakeSalt(env, username);
  const user = await findUserByName(env.DB, username);
  const known = user !== null && user.auth_hash !== null && user.kdf_salt !== null && user.kdf_iterations !== null;
  return json({
    kdf: {
      algorithm: "PBKDF2-HMAC-SHA256",
      iterations: known ? user.kdf_iterations : MIN_ITERATIONS,
      salt: known ? user.kdf_salt : fake,
    },
  });
}

async function login(ctx: Context): Promise<Response> {
  const { env, now } = ctx;
  const body = await readJsonObject(ctx.request);
  const fields = new Fields();
  const username = requiredUsername(body, fields);
  const authKey = checkKeyBytes(body.authKey, "authKey", fields, 32);
  const client = requiredEnum<Client>(body, "client", ["android", "web"], fields);
  const info = requiredDeviceInfo(body, fields, client);
  fields.check();
  if (username === undefined || authKey === undefined || client === undefined || info === undefined) {
    return fields.unreachable();
  }

  await ensureBelow(env.DB, loginFailureChecks(ctx.ip, username), now);
  const user = await findUserByName(env.DB, username);
  if (user === null || !(await authKeyMatches(env, user, authKey))) {
    await recordLoginFailure(ctx, username, user, { client, reason: "invalid_credentials" });
    throw invalidCredentials();
  }
  if (user.disabled === 1) {
    await batchWithAudit(env.DB, [], [
      { at: now, actor: null, action: "auth.login_failed", targetType: "user", targetId: user.id, detail: { client, reason: "account_disabled" } },
    ]);
    throw accountDisabled();
  }

  const created = await prepareDevice(env, user.id, info, now);
  await batchWithAudit(env.DB, [created.statement], [
    {
      at: now,
      actor: { userId: user.id, username: user.username, deviceId: created.device.id },
      action: "auth.login",
      targetType: "device",
      targetId: created.device.id,
      detail: { client, platform: created.device.platform },
    },
  ]);
  return signedIn(user, created, client, now);
}

/** A browser gets its token only as a cookie its pages cannot read. */
function signedIn(user: UserRow, created: NewDevice, client: Client, now: number): Response {
  const session = sessionJson(user, created.device, now);
  if (client === "web") return json({ session }, 200, { "Set-Cookie": sessionCookie(created.token) });
  return json({ token: created.token, session });
}

const CODE_INPUT = { min: 1, max: 32, noControl: true };

async function codeLogin(ctx: Context): Promise<Response> {
  const { env, now } = ctx;
  await consume(env.DB, RULES.codeLogin, ctx.ip, now);
  const body = await readJsonObject(ctx.request);
  const fields = new Fields();
  const code = requiredText(body, "code", fields, CODE_INPUT);
  const client = requiredEnum<Client>(body, "client", ["android", "web"], fields);
  const info = requiredDeviceInfo(body, fields, client);
  fields.check();
  if (code === undefined || client === undefined || info === undefined) return fields.unreachable();

  const normalized = normalizeCode(code);
  const row = normalized === null
    ? null
    : await env.DB.prepare(
        `UPDATE codes SET used_at = ?1
         WHERE hash = ?2 AND kind = 'signin' AND used_at IS NULL AND expires_at > ?1
         RETURNING user_id, created_by`,
      )
        .bind(now, await codeHash(env, normalized))
        .first<{ user_id: string; created_by: string | null }>();
  const user = row === null ? null : await findUserById(env.DB, row.user_id);
  if (row === null || user === null) {
    await batchWithAudit(env.DB, [], [
      { at: now, actor: null, action: "auth.login_failed", detail: { client, method: "code", reason: "invalid_credentials" } },
    ]);
    throw invalidCredentials();
  }
  if (user.disabled === 1) throw accountDisabled();
  // Whoever made the code may be the one who uses it, so the entry names them.
  const maker = row.created_by === null || row.created_by === user.id ? null : await findUserById(env.DB, row.created_by);

  const created = await prepareDevice(env, user.id, info, now);
  await batchWithAudit(env.DB, [created.statement], [
    {
      at: now,
      actor: { userId: user.id, username: user.username, deviceId: created.device.id },
      action: "auth.code_login",
      targetType: "device",
      targetId: created.device.id,
      detail: { platform: created.device.platform, ...(maker === null ? {} : { codeBy: maker.username }) },
      account: maker === null ? null : user.id,
    },
  ]);
  return signedIn(user, created, client, now);
}

async function acceptInvite(ctx: Context): Promise<Response> {
  const { env, now } = ctx;
  await consume(env.DB, RULES.acceptInvite, ctx.ip, now);
  const body = await readJsonObject(ctx.request);
  const fields = new Fields();
  const code = requiredText(body, "code", fields, CODE_INPUT);
  const password = requiredPasswordSetup(body, "password", fields);
  fields.check();
  if (code === undefined || password === undefined) return fields.unreachable();

  const normalized = normalizeCode(code);
  const hash = normalized === null ? null : await codeHash(env, normalized);
  const user =
    hash === null
      ? null
      : await env.DB.prepare(
          `SELECT ${USER_COLUMNS.split(", ").map((c) => `u.${c}`).join(", ")}, c.created_by
           FROM codes c JOIN users u ON u.id = c.user_id
           WHERE c.hash = ?1 AND c.kind = 'invite' AND c.used_at IS NULL AND c.expires_at > ?2`,
        )
          .bind(hash, now)
          .first<UserRow & { created_by: string | null }>();
  if (user === null || hash === null) throw invalidCredentials();
  // Checked before the code is used, so re-enabling the account lets the same invite work.
  if (user.disabled === 1) throw accountDisabled();

  const consumed = await env.DB.prepare(
    `UPDATE codes SET used_at = ?1 WHERE hash = ?2 AND kind = 'invite' AND used_at IS NULL AND expires_at > ?1`,
  )
    .bind(now, hash)
    .run();
  if (consumed.meta.changes !== 1) throw invalidCredentials();

  const isReset = user.auth_hash !== null;
  const statements = [
    env.DB.prepare("UPDATE users SET kdf_salt = ?1, kdf_iterations = ?2, auth_hash = ?3 WHERE id = ?4").bind(
      password.salt,
      password.iterations,
      toBase64(await authKeyHash(env, password.authKey)),
      user.id,
    ),
  ];
  if (isReset) {
    statements.push(revokeUserDevices(env.DB, user.id, now));
    // Outstanding sign-in codes were made under the old password; they go too.
    statements.push(
      env.DB.prepare("UPDATE codes SET used_at = ?1 WHERE user_id = ?2 AND kind = 'signin' AND used_at IS NULL").bind(now, user.id),
    );
  }
  await batchWithAudit(env.DB, statements, [
    {
      at: now,
      actor: null,
      action: "invite.accept",
      targetType: "user",
      targetId: user.id,
      detail: { username: user.username, reset: isReset },
      account: user.created_by === null || user.created_by === user.id ? null : user.id,
    },
  ]);
  if (isReset) await refreshRoomsOf(env, user.id);
  return json({ username: user.username });
}

async function logout(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  await revokeOwnDevice(env, auth, auth.device.id, now, "auth.logout");
  return noContent(auth.method === "cookie" ? { "Set-Cookie": clearedSessionCookie() } : undefined);
}

/** Revokes one of the caller's devices (keeping an earlier revocation time) and audits it. */
export async function revokeOwnDevice(
  env: Env,
  auth: Auth,
  deviceId: string,
  now: number,
  action: "auth.logout" | "device.revoke",
): Promise<void> {
  await batchWithAudit(
    env.DB,
    [env.DB.prepare("UPDATE devices SET revoked_at = ?1 WHERE id = ?2 AND revoked_at IS NULL").bind(now, deviceId)],
    [{ at: now, actor: actorOf(auth), action, targetType: "device", targetId: deviceId }],
  );
  await refreshRoomsOf(env, auth.user.id);
}

export function registerAuthRoutes(router: Router): void {
  router.public("POST", "/auth/prelogin", prelogin);
  router.public("POST", "/auth/login", login);
  router.public("POST", "/auth/code-login", codeLogin);
  router.public("POST", "/auth/accept-invite", acceptInvite);
  router.user("POST", "/auth/logout", logout);
}
