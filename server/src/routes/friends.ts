import { generateCode, normalizeCode } from "../codes";
import { ApiError, conflict, json, noContent, notFound, readJsonObject } from "../http";
import { tellPeople } from "../inbox";
import { RULES, consume } from "../ratelimit";
import { refreshRoom } from "../rooms";
import type { AuthedContext, Router } from "../router";
import { friendCodeHash } from "../secrets";
import { named } from "../sql";
import { Fields, requiredText } from "../validation";

const DAY = 24 * 60 * 60 * 1000;
const CODE_MS = DAY;
const REQUEST_MS = 14 * DAY;
/** How long a declined request keeps the same person from asking again. */
const DECLINED_MS = 7 * DAY;
const MAX_SENT = 10;
const MAX_RECEIVED = 20;

const PAIR = "user_low = :low AND user_high = :high";

function pairOf(a: string, b: string): { low: string; high: string } {
  return a < b ? { low: a, high: b } : { low: b, high: a };
}

interface FriendRow {
  user_id: string;
  display_name: string;
  status: "pending" | "accepted";
  requested_by: string;
  created_at: number;
  responded_at: number | null;
}

async function listFriends(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const me = auth.user.id;
  const [friends, codes] = await env.DB.batch([
    named(
      env.DB,
      `SELECT u.id AS user_id, u.display_name, f.status, f.requested_by, f.created_at, f.responded_at
       FROM friendships f JOIN users u ON u.id = CASE WHEN f.user_low = :me THEN f.user_high ELSE f.user_low END
       WHERE (f.user_low = :me OR f.user_high = :me) AND u.disabled = 0
         AND (f.status = 'accepted' OR (f.status = 'pending' AND f.expires_at > :now))
       ORDER BY u.display_name, u.id`,
      { me, now },
    ),
    named(env.DB, "SELECT expires_at FROM friend_codes WHERE user_id = :me AND expires_at > :now", { me, now }),
  ]);
  const rows = (friends?.results ?? []) as FriendRow[];
  const person = (row: FriendRow) => ({ userId: row.user_id, name: row.display_name });
  const code = codes?.results[0] as { expires_at: number } | undefined;
  return json({
    friends: rows.filter((r) => r.status === "accepted").map((r) => ({ ...person(r), since: r.responded_at })),
    incoming: rows.filter((r) => r.status === "pending" && r.requested_by !== me).map((r) => ({ ...person(r), at: r.created_at })),
    outgoing: rows.filter((r) => r.status === "pending" && r.requested_by === me).map((r) => ({ ...person(r), at: r.created_at })),
    codeExpiresAt: code?.expires_at ?? null,
  });
}

/** A new code to hand to a friend; it replaces the earlier one. Only its hash is stored. */
async function createCode(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const code = generateCode();
  const expiresAt = now + CODE_MS;
  await env.DB.batch([
    named(env.DB, "DELETE FROM friend_codes WHERE expires_at <= :now", { now }),
    named(
      env.DB,
      `INSERT INTO friend_codes (user_id, code_hash, created_at, expires_at) VALUES (:me, :hash, :now, :exp)
       ON CONFLICT (user_id) DO UPDATE SET code_hash = excluded.code_hash, created_at = excluded.created_at,
         expires_at = excluded.expires_at`,
      { me: auth.user.id, hash: await friendCodeHash(env, normalizeCode(code) as string), now, exp: expiresAt },
    ),
  ]);
  return json({ code, expiresAt }, 201);
}

async function deleteCode(ctx: AuthedContext): Promise<Response> {
  await named(ctx.env.DB, "DELETE FROM friend_codes WHERE user_id = :me", { me: ctx.auth.user.id }).run();
  return noContent();
}

const invalidCode = () => new ApiError(404, "invalid_friend_code");

/**
 * Asks the code's owner to be friends, or answers their waiting request with yes. Every wrong
 * code answers the same, whatever is wrong with it.
 */
async function requestFriend(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const me = auth.user.id;
  // Counted before the code is looked at, so guesses sent together cannot pass the limit.
  await consume(env.DB, RULES.friendTryUser, me, now);
  await consume(env.DB, RULES.friendTryIp, ctx.ip, now);
  const body = await readJsonObject(ctx.request);
  const fields = new Fields();
  const input = requiredText(body, "code", fields, { min: 1, max: 32 });
  fields.check();
  if (input === undefined) return fields.unreachable();

  const normalized = normalizeCode(input);
  if (normalized === null) throw invalidCode();
  const hash = await friendCodeHash(env, normalized);
  const owner = await named(
    env.DB,
    `SELECT c.user_id FROM friend_codes c JOIN users u ON u.id = c.user_id
     WHERE c.code_hash = :hash AND c.expires_at > :now AND u.disabled = 0 AND c.user_id <> :me`,
    { hash, now, me },
  ).first<{ user_id: string }>();
  if (owner === null) throw invalidCode();

  const other = owner.user_id;
  const values = { ...pairOf(me, other), me, owner: other, hash, now, exp: now + REQUEST_MS };
  const live = "EXISTS (SELECT 1 FROM friend_codes c WHERE c.user_id = :owner AND c.code_hash = :hash AND c.expires_at > :now)";
  const [, accepted, requested, current] = await env.DB.batch([
    named(
      env.DB,
      `DELETE FROM friendships WHERE ${PAIR} AND ${live}
         AND ((status <> 'accepted' AND expires_at <= :now) OR (status = 'declined' AND requested_by = :owner))`,
      values,
    ),
    named(
      env.DB,
      `UPDATE friendships SET status = 'accepted', expires_at = NULL, responded_at = :now
       WHERE ${PAIR} AND status = 'pending' AND requested_by = :owner AND ${live}`,
      values,
    ),
    named(
      env.DB,
      `INSERT INTO friendships (user_low, user_high, requested_by, status, created_at, expires_at)
       SELECT :low, :high, :me, 'pending', :now, :exp
       WHERE ${live} AND NOT EXISTS (SELECT 1 FROM friendships WHERE ${PAIR})
         AND (SELECT COUNT(*) FROM friendships WHERE requested_by = :me AND status = 'pending' AND expires_at > :now) < ${MAX_SENT}
         AND (SELECT COUNT(*) FROM friendships WHERE (user_low = :owner OR user_high = :owner) AND requested_by <> :owner
                AND status = 'pending' AND expires_at > :now) < ${MAX_RECEIVED}`,
      values,
    ),
    named(
      env.DB,
      `SELECT u.display_name, f.status, f.requested_by, ${live} AS live
       FROM users u LEFT JOIN friendships f ON f.user_low = :low AND f.user_high = :high WHERE u.id = :owner`,
      values,
    ),
  ]);
  const row = current?.results[0] as { display_name: string; status: string | null; requested_by: string | null; live: number };
  const friend = { userId: other, name: row.display_name };
  const isFriend = accepted?.meta.changes === 1;
  if (isFriend || requested?.meta.changes === 1) {
    await tellPeople(env, [other, me], auth.device.id);
    return isFriend ? json({ status: "accepted", friend }) : json({ status: "pending", friend }, 201);
  }
  if (row.live !== 1) throw invalidCode();
  if (row.status === "accepted") throw conflict("already_friends");
  if (row.status === "pending") throw conflict("friend_request_pending");
  if (row.status === "declined") throw invalidCode();
  throw conflict("friend_request_limit");
}

async function accept(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const other = ctx.params.userId as string;
  const result = await named(
    env.DB,
    `UPDATE friendships SET status = 'accepted', expires_at = NULL, responded_at = :now
     WHERE ${PAIR} AND status = 'pending' AND requested_by = :other AND expires_at > :now
       AND EXISTS (SELECT 1 FROM users u WHERE u.id = :other AND u.disabled = 0)`,
    { ...pairOf(auth.user.id, other), other, now },
  ).run();
  if (result.meta.changes !== 1) throw notFound();
  await tellPeople(env, [other, auth.user.id], auth.device.id);
  return noContent();
}

async function decline(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const other = ctx.params.userId as string;
  const result = await named(
    env.DB,
    `UPDATE friendships SET status = 'declined', expires_at = :exp, responded_at = :now
     WHERE ${PAIR} AND status = 'pending' AND requested_by = :other AND expires_at > :now`,
    { ...pairOf(auth.user.id, other), other, now, exp: now + DECLINED_MS },
  ).run();
  if (result.meta.changes !== 1) throw notFound();
  // Not `other`: they are not to learn of it.
  await tellPeople(env, [auth.user.id], auth.device.id);
  return noContent();
}

/** Ends a friendship, or takes back a request. Each leaves the other's room and loses its invites. */
async function remove(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const me = auth.user.id;
  const other = ctx.params.userId as string;
  const values = { ...pairOf(me, other), me, other, now };
  const friends = `EXISTS (SELECT 1 FROM friendships WHERE ${PAIR} AND status = 'accepted')`;
  const theirRooms = (person: string) =>
    `((${person} = :other AND room_id IN (SELECT id FROM rooms WHERE owner_id = :me))
      OR (${person} = :me AND room_id IN (SELECT id FROM rooms WHERE owner_id = :other)))`;
  const [, left, removed] = await env.DB.batch<{ room_id: string }>([
    named(env.DB, `DELETE FROM room_invites WHERE ${friends} AND ${theirRooms("invitee_id")}`, values),
    named(
      env.DB,
      `DELETE FROM room_members WHERE ${friends} AND role = 'member' AND ${theirRooms("user_id")} RETURNING room_id`,
      values,
    ),
    named(
      env.DB,
      `DELETE FROM friendships WHERE ${PAIR}
         AND (status = 'accepted' OR (status = 'pending' AND requested_by = :me AND expires_at > :now))`,
      values,
    ),
  ]);
  if (removed?.meta.changes !== 1) throw notFound();
  await Promise.all([
    ...(left?.results ?? []).map((row) => refreshRoom(env, row.room_id)),
    tellPeople(env, [other, me], auth.device.id),
  ]);
  return noContent();
}

export function registerFriendRoutes(router: Router): void {
  router.user("GET", "/friends", listFriends);
  router.user("POST", "/friends/code", createCode, { limit: RULES.friendCode });
  router.user("DELETE", "/friends/code", deleteCode);
  router.user("POST", "/friends/requests", requestFriend);
  router.user("POST", "/friends/:userId/accept", accept);
  router.user("POST", "/friends/:userId/decline", decline);
  router.user("DELETE", "/friends/:userId", remove);
}
