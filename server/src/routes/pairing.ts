import { batchWithAudit, otherAccount } from "../audit";
import { actorOf, prepareDevice, sessionJson } from "../auth";
import { generateCode, normalizeCode } from "../codes";
import { sha256Hex, toBase64 } from "../crypto";
import { ApiError, conflict, json, notFound, readJsonObject } from "../http";
import { RULES, consume } from "../ratelimit";
import type { AuthedContext, Context, Router } from "../router";
import { codeHash } from "../secrets";
import { type Client, Fields, checkKeyBytes, requiredDeviceInfo, requiredEnum, requiredText } from "../validation";
import { findUserById } from "./auth";

/**
 * Pairing: a TV is signed in by the administrator, with nothing typed on the TV.
 *
 * 1. The TV makes a random 32-byte secret, keeps it in memory, and sends it with its name.
 *    It gets back an id and a short code, which it shows on screen.
 * 2. The admin types that code in the panel and picks the account.
 * 3. The TV asks with its id and secret every few seconds; once approved, the answer is a
 *    device token, exactly as a sign-in would give. The pairing is then deleted.
 *
 * Seeing the code is not enough to get the token: that also takes the secret, which never
 * leaves the TV except to this server. The admin types the code read off the TV itself, so a
 * code someone else requested is not approved by mistake.
 */
export const PAIRING_TTL_MS = 15 * 60 * 1000;
/** Seconds between the TV's checks. */
export const PAIRING_INTERVAL_S = 5;
/** Pairings waiting at once, across all callers; more are refused until some expire. */
export const MAX_PENDING_PAIRINGS = 20;

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
const CODE_INPUT = { min: 1, max: 32, noControl: true };

const pairingExpired = () => new ApiError(410, "pairing_expired");

interface PairingRow {
  id: string;
  secret_hash: string;
  name: string;
  platform: "android-tv" | "android-phone";
  app_version: string | null;
  expires_at: number;
  user_id: string | null;
}

async function secretHash(secret: Uint8Array): Promise<string> {
  return sha256Hex(toBase64(secret));
}

async function startPairing(ctx: Context): Promise<Response> {
  const { env, now } = ctx;
  await consume(env.DB, RULES.pairingStart, ctx.ip, now);
  const body = await readJsonObject(ctx.request);
  const fields = new Fields();
  const secret = checkKeyBytes(body.secret, "secret", fields, 32);
  const client = requiredEnum<Client>(body, "client", ["android"], fields);
  const info = requiredDeviceInfo(body, fields, client);
  fields.check();
  if (secret === undefined || info === undefined) return fields.unreachable();

  await env.DB.prepare("DELETE FROM pairings WHERE expires_at <= ?1").bind(now).run();
  const id = crypto.randomUUID();
  const code = generateCode();
  const expiresAt = now + PAIRING_TTL_MS;
  // The count condition makes the cap hold even for concurrent requests.
  const inserted = await env.DB.prepare(
    `INSERT INTO pairings (id, code_hash, secret_hash, name, platform, app_version, created_at, expires_at)
     SELECT ?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8 WHERE (SELECT COUNT(*) FROM pairings) < ?9`,
  )
    .bind(
      id,
      await codeHash(env, normalizeCode(code) as string),
      await secretHash(secret),
      info.name,
      info.platform,
      info.appVersion,
      now,
      expiresAt,
      MAX_PENDING_PAIRINGS,
    )
    .run();
  if (inserted.meta.changes !== 1) throw new ApiError(429, "too_many_pairings");
  return json({ pairing: { id, code, expiresAt, interval: PAIRING_INTERVAL_S } }, 201);
}

async function claimPairing(ctx: Context): Promise<Response> {
  const { env, now } = ctx;
  await consume(env.DB, RULES.pairingClaim, ctx.ip, now);
  const body = await readJsonObject(ctx.request);
  const fields = new Fields();
  const id = ctx.params.id as string;
  if (!UUID.test(id)) fields.add("id", "invalid");
  const secret = checkKeyBytes(body.secret, "secret", fields, 32);
  fields.check();
  if (secret === undefined) return fields.unreachable();

  const hash = await secretHash(secret);
  const row = await env.DB.prepare(
    "SELECT id, secret_hash, name, platform, app_version, expires_at, user_id FROM pairings WHERE id = ?1",
  )
    .bind(id)
    .first<PairingRow>();
  // An unknown id, a wrong secret and an expired code all look alike to the caller.
  if (row === null || row.secret_hash !== hash || row.expires_at <= now) throw pairingExpired();
  if (row.user_id === null) return json({ status: "pending" });

  // Deleting first makes each approval sign in one device, even if the TV asks twice at once.
  const taken = await env.DB.prepare("DELETE FROM pairings WHERE id = ?1 AND secret_hash = ?2 RETURNING user_id, approved_by")
    .bind(id, hash)
    .first<{ user_id: string; approved_by: string }>();
  if (taken === null) throw pairingExpired();
  const user = await findUserById(env.DB, taken.user_id);
  if (user === null) throw pairingExpired();
  if (user.disabled === 1) throw new ApiError(403, "account_disabled");

  const created = await prepareDevice(env, user.id, { name: row.name, platform: row.platform, appVersion: row.app_version }, now);
  await batchWithAudit(env.DB, [created.statement], [
    {
      at: now,
      actor: { userId: user.id, username: user.username, deviceId: created.device.id },
      action: "auth.pairing_login",
      targetType: "device",
      targetId: created.device.id,
      detail: { platform: created.device.platform },
      account: taken.approved_by === user.id ? null : user.id,
    },
  ]);
  return json({ status: "approved", token: created.token, session: sessionJson(user, created.device, now) });
}

async function approvePairing(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const body = await readJsonObject(ctx.request);
  const fields = new Fields();
  const code = requiredText(body, "code", fields, CODE_INPUT);
  const userId = requiredText(body, "userId", fields, { min: 1, max: 64, noControl: true });
  fields.check();
  if (code === undefined || userId === undefined) return fields.unreachable();

  const user = await findUserById(env.DB, userId);
  if (user === null) throw notFound();
  if (user.disabled === 1) throw conflict("account_disabled");

  const normalized = normalizeCode(code);
  const hash = normalized === null ? null : await codeHash(env, normalized);
  const waiting = hash === null
    ? null
    : await env.DB.prepare("SELECT name, platform FROM pairings WHERE code_hash = ?1 AND user_id IS NULL AND expires_at > ?2")
        .bind(hash, now)
        .first<{ name: string; platform: string }>();
  if (waiting === null) throw new ApiError(404, "pairing_not_found");

  // One transaction: a TV is never let into an account without the entry that says who did it.
  const [approved] = await batchWithAudit(
    env.DB,
    [
      env.DB.prepare(
        `UPDATE pairings SET user_id = ?1, approved_by = ?2, approved_at = ?3
         WHERE code_hash = ?4 AND user_id IS NULL AND expires_at > ?3`,
      ).bind(user.id, auth.user.id, now, hash),
    ],
    [
      {
        at: now,
        actor: actorOf(auth),
        action: "pairing.approve",
        targetType: "user",
        targetId: user.id,
        detail: { name: waiting.name, platform: waiting.platform },
        account: otherAccount(actorOf(auth), user.id),
        onlyIf: "pairing",
      },
    ],
  );
  if (approved?.meta.changes !== 1) throw new ApiError(404, "pairing_not_found");
  return json({
    device: { name: waiting.name, platform: waiting.platform },
    user: { id: user.id, username: user.username, displayName: user.display_name },
  });
}

export function registerPairingRoutes(router: Router): void {
  router.public("POST", "/pairing", startPairing);
  router.public("POST", "/pairing/:id/claim", claimPairing);
  router.admin("POST", "/admin/pairings", approvePairing, { limit: RULES.pairingApprove });
}
