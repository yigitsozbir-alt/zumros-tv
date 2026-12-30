import { batchWithAudit } from "../audit";
import { actorOf, clearedSessionCookie, sessionJson } from "../auth";
import { prepareCode } from "../codes";
import { toBase64 } from "../crypto";
import { ApiError, forbidden, invalidCredentials, json, noContent, notFound, readJsonObject } from "../http";
import { inboxStub } from "../inbox";
import { requireWebSocket } from "../live";
import { DEVICE_COLUMNS, type DeviceRow, deviceJson } from "../model";
import { RULES, ensureBelow } from "../ratelimit";
import type { AuthedContext, Router } from "../router";
import { authKeyHash } from "../secrets";
import { Fields, checkKeyBytes, requiredPasswordSetup } from "../validation";
import { authKeyMatches, loginFailureChecks, recordLoginFailure, revokeOwnDevice } from "./auth";

async function me(ctx: AuthedContext): Promise<Response> {
  return json(sessionJson(ctx.auth.user, ctx.auth.device, ctx.now));
}

async function changePassword(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const body = await readJsonObject(ctx.request);
  const fields = new Fields();
  const currentAuthKey = checkKeyBytes(body.currentAuthKey, "currentAuthKey", fields, 32);
  const password = requiredPasswordSetup(body, "password", fields);
  fields.check();
  if (currentAuthKey === undefined || password === undefined) return fields.unreachable();

  await ensureBelow(env.DB, loginFailureChecks(ctx.ip, auth.user.username), now);
  if (!(await authKeyMatches(env, auth.user, currentAuthKey))) {
    await recordLoginFailure(ctx, auth.user.username, auth.user, { reason: "password_change" }, actorOf(auth));
    throw invalidCredentials();
  }
  await batchWithAudit(
    env.DB,
    [
      env.DB.prepare("UPDATE users SET kdf_salt = ?1, kdf_iterations = ?2, auth_hash = ?3 WHERE id = ?4").bind(
        password.salt,
        password.iterations,
        toBase64(await authKeyHash(env, password.authKey)),
        auth.user.id,
      ),
    ],
    [{ at: now, actor: actorOf(auth), action: "password.change", targetType: "user", targetId: auth.user.id }],
  );
  return noContent();
}

async function createSigninCode(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  // A code opens a long Android session that may read the catalog; a browser session may do neither.
  if (auth.device.platform === "web") throw new ApiError(403, "android_only");
  const created = await prepareCode(env, "signin", auth.user.id, auth.user.id, now);
  await batchWithAudit(env.DB, created.statements, [
    { at: now, actor: actorOf(auth), action: "signin_code.create", targetType: "user", targetId: auth.user.id },
  ]);
  return json({ code: created.code, expiresAt: created.expiresAt }, 201);
}

async function listDevices(ctx: AuthedContext): Promise<Response> {
  const { results } = await ctx.env.DB.prepare(
    `SELECT ${DEVICE_COLUMNS} FROM devices WHERE user_id = ?1 ORDER BY created_at DESC, id`,
  )
    .bind(ctx.auth.user.id)
    .all<DeviceRow>();
  return json({ devices: results.map((device) => deviceJson(device, ctx.auth.device.id)) });
}

async function revokeDevice(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const id = ctx.params.id as string;
  const owned = await env.DB.prepare("SELECT id FROM devices WHERE id = ?1 AND user_id = ?2")
    .bind(id, auth.user.id)
    .first();
  if (owned === null) throw notFound();
  await revokeOwnDevice(env, auth, id, now, "device.revoke");
  const signedOutHere = id === auth.device.id && auth.method === "cookie";
  return noContent(signedOutHere ? { "Set-Cookie": clearedSessionCookie() } : undefined);
}

/** The app's connection for news while it is on screen: `hello`, then `changed` (docs/api.md §4.6). */
async function live(ctx: AuthedContext): Promise<Response> {
  const { env, auth, request } = ctx;
  // A browser sends the cookie along with any site's WebSocket request, so it opens nothing.
  if (auth.method === "cookie") throw forbidden();
  requireWebSocket(request);
  // A new request: nothing the client sent, its token least of all, reaches the inbox.
  return inboxStub(env, auth.user.id).fetch("https://inbox/live", {
    headers: { Upgrade: "websocket", "X-Inbox-Device": auth.device.id },
  });
}

export function registerMeRoutes(router: Router): void {
  router.user("GET", "/me", me);
  router.user("GET", "/me/live", live, { limit: RULES.inboxConnect });
  router.user("POST", "/me/password", changePassword);
  router.user("POST", "/me/signin-codes", createSigninCode);
  router.user("GET", "/me/devices", listDevices);
  router.user("POST", "/me/devices/:id/revoke", revokeDevice);
}
