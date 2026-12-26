import { type AuditInput, batchWithAudit } from "../audit";
import { actorOf } from "../auth";
import { prepareCode } from "../codes";
import { conflict, json, notFound, readJsonObject } from "../http";
import {
  ANDROID_IDLE_MS,
  type Role,
  USER_COLUMNS,
  type UserRow,
  bumpCatalog,
  maxUsers,
  revokeUserDevices,
  userJson,
} from "../model";
import { refreshRoom, refreshRoomsOf } from "../rooms";
import type { AuthedContext, Router } from "../router";
import {
  DISPLAY_NAME,
  Fields,
  optionalBoolean,
  optionalEnum,
  optionalText,
  requiredEnum,
  requiredText,
  requiredUsername,
} from "../validation";
import { findUserById, findUserByName } from "./auth";

const ROLES = ["admin", "user"] as const;

async function targetUser(ctx: AuthedContext): Promise<UserRow> {
  const user = await findUserById(ctx.env.DB, ctx.params.id as string);
  if (user === null) throw notFound();
  return user;
}

async function listUsers(ctx: AuthedContext): Promise<Response> {
  const { results } = await ctx.env.DB.prepare(
    `SELECT ${USER_COLUMNS},
       (SELECT COUNT(*) FROM devices d
        WHERE d.user_id = users.id AND d.revoked_at IS NULL
          AND ((d.platform = 'web' AND d.expires_at > ?1) OR (d.platform <> 'web' AND d.last_seen_at > ?2))
       ) AS active_devices
     FROM users ORDER BY created_at, id`,
  )
    .bind(ctx.now, ctx.now - ANDROID_IDLE_MS)
    .all<UserRow & { active_devices: number }>();
  return json({ users: results.map((row) => ({ ...userJson(row), activeDevices: row.active_devices })) });
}

async function createUser(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const body = await readJsonObject(ctx.request);
  const fields = new Fields();
  const username = requiredUsername(body, fields);
  const displayName = requiredText(body, "displayName", fields, DISPLAY_NAME);
  const role = requiredEnum<Role>(body, "role", ROLES, fields);
  fields.check();
  if (username === undefined || displayName === undefined || role === undefined) return fields.unreachable();

  const limit = maxUsers(env.MAX_USERS);
  const count = await env.DB.prepare("SELECT COUNT(*) AS n FROM users").first<{ n: number }>();
  if ((count?.n ?? 0) >= limit) throw conflict("user_limit_reached");
  if ((await findUserByName(env.DB, username)) !== null) throw conflict("username_taken");

  const user: UserRow = {
    id: crypto.randomUUID(),
    username,
    display_name: displayName,
    role,
    disabled: 0,
    kdf_salt: null,
    kdf_iterations: null,
    auth_hash: null,
    created_at: now,
  };
  let inserted: D1Result;
  try {
    // The count condition makes the cap hold even for concurrent requests.
    inserted = await env.DB.prepare(
      `INSERT INTO users (id, username, display_name, role, disabled, created_at)
       SELECT ?1, ?2, ?3, ?4, 0, ?5 WHERE (SELECT COUNT(*) FROM users) < ?6`,
    )
      .bind(user.id, user.username, user.display_name, user.role, now, limit)
      .run();
  } catch (error) {
    if (error instanceof Error && /UNIQUE/i.test(error.message)) throw conflict("username_taken");
    throw error;
  }
  if (inserted.meta.changes !== 1) throw conflict("user_limit_reached");

  const invite = await prepareCode(env, "invite", user.id, auth.user.id, now);
  // A new account gets no source: everyone adds their own (docs/api.md §4.4).
  await batchWithAudit(
    env.DB,
    invite.statements,
    [
      {
        at: now,
        actor: actorOf(auth),
        action: "user.create",
        targetType: "user",
        targetId: user.id,
        detail: { username: user.username, role: user.role },
      },
      { at: now, actor: actorOf(auth), action: "invite.create", targetType: "user", targetId: user.id },
    ],
  );
  return json({ user: userJson(user), invite: { code: invite.code, expiresAt: invite.expiresAt } }, 201);
}

async function updateUser(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const user = await targetUser(ctx);
  const body = await readJsonObject(ctx.request);
  const fields = new Fields();
  const displayName = optionalText(body, "displayName", fields, DISPLAY_NAME);
  const role = optionalEnum<Role>(body, "role", ROLES, fields);
  const disabled = optionalBoolean(body, "disabled", fields);
  fields.check();
  if (user.id === auth.user.id && (disabled === true || role === "user")) throw conflict("cannot_modify_self");

  const changes: Record<string, string | boolean> = {};
  if (displayName !== undefined && displayName !== user.display_name) changes.displayName = displayName;
  if (role !== undefined && role !== user.role) changes.role = role;
  if (disabled !== undefined && disabled !== (user.disabled === 1)) changes.disabled = disabled;
  if (Object.keys(changes).length === 0) return json({ user: userJson(user) });

  const updated: UserRow = {
    ...user,
    display_name: displayName ?? user.display_name,
    role: role ?? user.role,
    disabled: disabled === undefined ? user.disabled : disabled ? 1 : 0,
  };
  const statements = [
    env.DB.prepare("UPDATE users SET display_name = ?1, role = ?2, disabled = ?3 WHERE id = ?4").bind(
      updated.display_name,
      updated.role,
      updated.disabled,
      user.id,
    ),
  ];
  let ended: { room_id: string }[] = [];
  if (changes.disabled === true) {
    statements.push(revokeUserDevices(env.DB, user.id, now));
    // A disabled account's rooms end with it, and it leaves the others.
    ({ results: ended } = await env.DB.prepare(
      "SELECT m.room_id FROM room_members m JOIN rooms r ON r.id = m.room_id WHERE m.user_id = ?1 AND r.status = 'open'",
    )
      .bind(user.id)
      .all<{ room_id: string }>());
    statements.push(
      env.DB.prepare("UPDATE rooms SET status = 'closed', closed_at = ?1 WHERE owner_id = ?2 AND status = 'open'").bind(now, user.id),
      env.DB.prepare("DELETE FROM room_members WHERE user_id = ?1 AND role = 'member'").bind(user.id),
      env.DB.prepare("DELETE FROM room_invites WHERE invitee_id = ?1 OR inviter_id = ?1").bind(user.id),
    );
  }
  if (changes.role === "user") {
    // Browser sessions opened as an administrator end with the role.
    statements.push(
      env.DB.prepare(
        "UPDATE devices SET revoked_at = ?1 WHERE user_id = ?2 AND platform = 'web' AND revoked_at IS NULL",
      ).bind(now, user.id),
    );
  }
  if (changes.role !== undefined || changes.disabled !== undefined) statements.push(bumpCatalog(env.DB, now));
  await batchWithAudit(env.DB, statements, [
    { at: now, actor: actorOf(auth), action: "user.update", targetType: "user", targetId: user.id, detail: changes },
  ]);
  if (changes.disabled === true) await Promise.all(ended.map((row) => refreshRoom(env, row.room_id)));
  else await refreshRoomsOf(env, user.id);
  return json({ user: userJson(updated) });
}

async function createInvite(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const user = await targetUser(ctx);
  const invite = await prepareCode(env, "invite", user.id, auth.user.id, now);
  await batchWithAudit(env.DB, invite.statements, [
    { at: now, actor: actorOf(auth), action: "invite.create", targetType: "user", targetId: user.id },
  ]);
  return json({ invite: { code: invite.code, expiresAt: invite.expiresAt } }, 201);
}

async function createSigninCode(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const user = await targetUser(ctx);
  const created = await prepareCode(env, "signin", user.id, auth.user.id, now);
  await batchWithAudit(env.DB, created.statements, [
    { at: now, actor: actorOf(auth), action: "signin_code.create", targetType: "user", targetId: user.id },
  ]);
  return json({ code: created.code, expiresAt: created.expiresAt }, 201);
}

async function revokeDevices(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const user = await targetUser(ctx);
  const entry: AuditInput = {
    at: now,
    actor: actorOf(auth),
    action: "user.revoke_devices",
    targetType: "user",
    targetId: user.id,
  };
  const [result] = await batchWithAudit(env.DB, [revokeUserDevices(env.DB, user.id, now)], [entry]);
  await refreshRoomsOf(env, user.id);
  return json({ revoked: result?.meta.changes ?? 0 });
}

export function registerAdminUserRoutes(router: Router): void {
  router.admin("GET", "/admin/users", listUsers);
  router.admin("POST", "/admin/users", createUser);
  router.admin("PATCH", "/admin/users/:id", updateUser);
  router.admin("POST", "/admin/users/:id/invite", createInvite);
  router.admin("POST", "/admin/users/:id/signin-codes", createSigninCode);
  router.admin("POST", "/admin/users/:id/revoke-devices", revokeDevices);
}
