import { batchWithAudit } from "../audit";
import { toBase64 } from "../crypto";
import { ApiError, conflict, invalidCredentials, json, readJsonObject } from "../http";
import { type UserRow, bumpCatalog, userJson } from "../model";
import { RULES, consume } from "../ratelimit";
import type { Context, Router } from "../router";
import { authKeyHash, bootstrapTokenMatches } from "../secrets";
import { DISPLAY_NAME, Fields, requiredPasswordSetup, requiredText, requiredUsername } from "../validation";

async function health(ctx: Context): Promise<Response> {
  return json({ ok: true, apiVersion: 1, serverTime: ctx.now });
}

async function anyUserExists(db: D1Database): Promise<boolean> {
  return (await db.prepare("SELECT 1 AS one FROM users LIMIT 1").first()) !== null;
}

async function setupStatus(ctx: Context): Promise<Response> {
  return json({ setupRequired: !(await anyUserExists(ctx.env.DB)) });
}

async function setup(ctx: Context): Promise<Response> {
  const { env, now } = ctx;
  if (env.BOOTSTRAP_TOKEN === undefined || env.BOOTSTRAP_TOKEN.length < 32) {
    throw new ApiError(503, "setup_disabled");
  }
  await consume(env.DB, RULES.setup, ctx.ip, now);
  if (await anyUserExists(env.DB)) throw conflict("setup_complete");

  const body = await readJsonObject(ctx.request);
  if (typeof body.bootstrapToken !== "string" || !(await bootstrapTokenMatches(env, body.bootstrapToken))) {
    throw invalidCredentials();
  }
  const fields = new Fields();
  const username = requiredUsername(body, fields);
  const displayName = requiredText(body, "displayName", fields, DISPLAY_NAME);
  const password = requiredPasswordSetup(body, "password", fields);
  fields.check();
  if (username === undefined || displayName === undefined || password === undefined) return fields.unreachable();

  const user: UserRow = {
    id: crypto.randomUUID(),
    username,
    display_name: displayName,
    role: "admin",
    disabled: 0,
    kdf_salt: password.salt,
    kdf_iterations: password.iterations,
    auth_hash: toBase64(await authKeyHash(env, password.authKey)),
    created_at: now,
  };
  // Inserting only while the table is empty keeps two concurrent setups from both succeeding.
  const inserted = await env.DB.prepare(
    `INSERT INTO users (id, username, display_name, role, disabled, kdf_salt, kdf_iterations, auth_hash, created_at)
     SELECT ?1, ?2, ?3, 'admin', 0, ?4, ?5, ?6, ?7 WHERE NOT EXISTS (SELECT 1 FROM users)`,
  )
    .bind(user.id, user.username, user.display_name, user.kdf_salt, user.kdf_iterations, user.auth_hash, now)
    .run();
  if (inserted.meta.changes !== 1) throw conflict("setup_complete");
  await batchWithAudit(
    env.DB,
    [bumpCatalog(env.DB, now)],
    [
      {
        at: now,
        actor: { userId: user.id, username: user.username, deviceId: null },
        action: "setup.complete",
        targetType: "user",
        targetId: user.id,
        detail: { username: user.username },
      },
    ],
  );
  console.log("First-run setup completed; the BOOTSTRAP_TOKEN secret can now be deleted.");
  return json({ user: userJson(user) }, 201);
}

export function registerSetupRoutes(router: Router): void {
  router.public("GET", "/health", health);
  router.public("GET", "/setup", setupStatus);
  router.public("POST", "/setup", setup);
}
