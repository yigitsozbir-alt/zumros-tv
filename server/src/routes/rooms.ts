import { type Auth, authenticate, pageSession } from "../auth";
import { conflict, forbidden, json, noContent, notFound, readJsonObject, unauthorized } from "../http";
import { tellPeople } from "../inbox";
import { requireWebSocket } from "../live";
import { LIVE_PROTOCOL, newLiveTicket, offeredTicket, ticketDevice } from "../live-ticket";
import { RULES, consume } from "../ratelimit";
import type { Seat } from "../room-object";
import { FREE, OPEN, ROOM_MS, type RoomView, SEATS, loadRoom, refreshRoom, roomJson, roomStub } from "../rooms";
import type { AuthedContext, Context, Router } from "../router";
import { roomName } from "../shared-text";
import { named } from "../sql";
import { Fields, optionalEnum, requiredText } from "../validation";

const CONTROL_MODES = ["owner", "members"] as const;

/** `:me` and room `r`'s owner are friends. */
const FRIEND_OF_OWNER = `EXISTS (SELECT 1 FROM friendships f WHERE f.status = 'accepted'
  AND f.user_low = min(r.owner_id, :me) AND f.user_high = max(r.owner_id, :me))`;
const OWNS = `EXISTS (SELECT 1 FROM rooms r WHERE r.id = :room AND r.owner_id = :me AND ${OPEN})`;

/** The running room the caller sits in. To anyone else it does not exist. */
async function memberRoom(ctx: AuthedContext): Promise<RoomView> {
  const room = await loadRoom(ctx.env.DB, ctx.params.id as string, ctx.now);
  if (room === null || !room.members.some((m) => m.userId === ctx.auth.user.id)) throw notFound();
  if (!room.open) throw conflict("room_closed");
  return room;
}

async function ownedRoom(ctx: AuthedContext): Promise<RoomView> {
  const room = await memberRoom(ctx);
  if (room.ownerId !== ctx.auth.user.id) throw forbidden();
  return room;
}

/** A room as the caller may see it: its owner also learns who is still invited. */
async function roomFor(ctx: AuthedContext, room: RoomView) {
  if (room.ownerId !== ctx.auth.user.id) return roomJson(room);
  const { results } = await named(
    ctx.env.DB,
    `SELECT i.invitee_id, u.display_name FROM room_invites i JOIN users u ON u.id = i.invitee_id
     WHERE i.room_id = :room AND i.expires_at > :now AND u.disabled = 0 ORDER BY i.created_at`,
    { room: room.id, now: ctx.now },
  ).all<{ invitee_id: string; display_name: string }>();
  return { ...roomJson(room), invited: results.map((r) => ({ userId: r.invitee_id, name: r.display_name })) };
}

async function answer(ctx: AuthedContext, room: RoomView, status = 200): Promise<Response> {
  return json({ room: await roomFor(ctx, room) }, status);
}

/** The room the caller sits in, and who invites them. An invitation says no more than that. */
async function myRooms(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const me = auth.user.id;
  const [current, invites] = await env.DB.batch([
    named(
      env.DB,
      `SELECT r.id FROM room_members m JOIN rooms r ON r.id = m.room_id WHERE m.user_id = :me AND ${OPEN} LIMIT 1`,
      { me, now },
    ),
    named(
      env.DB,
      `SELECT i.room_id, r.owner_id, u.display_name, i.created_at FROM room_invites i
       JOIN rooms r ON r.id = i.room_id JOIN users u ON u.id = r.owner_id
       WHERE i.invitee_id = :me AND i.expires_at > :now AND ${OPEN} AND ${FRIEND_OF_OWNER}
       ORDER BY i.created_at DESC LIMIT 20`,
      { me, now },
    ),
  ]);
  const id = (current?.results[0] as { id: string } | undefined)?.id;
  const room = id === undefined ? null : await loadRoom(env.DB, id, now);
  return json({
    room: room === null ? null : await roomFor(ctx, room),
    invites: ((invites?.results ?? []) as { room_id: string; owner_id: string; display_name: string; created_at: number }[]).map(
      (row) => ({ roomId: row.room_id, from: { userId: row.owner_id, name: row.display_name }, at: row.created_at }),
    ),
  });
}

async function createRoom(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const body = await readJsonObject(ctx.request);
  const fields = new Fields();
  const name = roomName(body, fields);
  const mode = optionalEnum(body, "controlMode", CONTROL_MODES, fields) ?? "owner";
  fields.check();
  if (name === undefined) return fields.unreachable();

  const id = crypto.randomUUID();
  const values = { me: auth.user.id, now };
  const mineAndOver = "(SELECT id FROM rooms WHERE owner_id = :me AND (status = 'closed' OR expires_at <= :now))";
  const results = await env.DB.batch([
    named(env.DB, `DELETE FROM room_invites WHERE room_id IN ${mineAndOver}`, values),
    named(env.DB, `DELETE FROM room_members WHERE room_id IN ${mineAndOver}`, values),
    named(env.DB, "DELETE FROM rooms WHERE owner_id = :me AND (status = 'closed' OR expires_at <= :now)", values),
    named(
      env.DB,
      `INSERT INTO rooms (id, owner_id, name, status, control_mode, created_at, expires_at)
       SELECT :room, :me, :name, 'open', :mode, :now, :exp WHERE ${FREE}`,
      { ...values, room: id, name, mode, exp: now + ROOM_MS },
    ),
    named(
      env.DB,
      `INSERT INTO room_members (room_id, user_id, role, joined_at)
       SELECT id, owner_id, 'owner', created_at FROM rooms WHERE id = :room`,
      { room: id },
    ),
  ]);
  if (results[3]?.meta.changes !== 1) throw conflict("already_in_room");
  await tellPeople(env, [auth.user.id], auth.device.id);
  return answer(ctx, (await loadRoom(env.DB, id, now)) as RoomView, 201);
}

async function getRoom(ctx: AuthedContext): Promise<Response> {
  return answer(ctx, await memberRoom(ctx));
}

async function updateRoom(ctx: AuthedContext): Promise<Response> {
  const { env, now } = ctx;
  const room = await ownedRoom(ctx);
  const body = await readJsonObject(ctx.request);
  const fields = new Fields();
  const name = body.name === undefined ? undefined : roomName(body, fields);
  const mode = optionalEnum(body, "controlMode", CONTROL_MODES, fields);
  fields.check();
  await named(
    env.DB,
    `UPDATE rooms SET name = COALESCE(:name, name), control_mode = COALESCE(:mode, control_mode)
     WHERE id = :room AND owner_id = :me AND status = 'open'`,
    { name: name ?? null, mode: mode ?? null, room: room.id, me: ctx.auth.user.id },
  ).run();
  await refreshRoom(env, room.id);
  return answer(ctx, (await loadRoom(env.DB, room.id, now)) as RoomView);
}

async function closeRoom(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const room = await ownedRoom(ctx);
  const [people] = await env.DB.batch<{ id: string }>([
    named(
      env.DB,
      `SELECT user_id AS id FROM room_members WHERE room_id = :room
       UNION SELECT invitee_id FROM room_invites WHERE room_id = :room`,
      { room: room.id },
    ),
    named(env.DB, "UPDATE rooms SET status = 'closed', closed_at = :now WHERE id = :room AND owner_id = :me AND status = 'open'", {
      now,
      room: room.id,
      me: auth.user.id,
    }),
    named(env.DB, "DELETE FROM room_invites WHERE room_id = :room", { room: room.id }),
  ]);
  await Promise.all([refreshRoom(env, room.id), tellPeople(env, (people?.results ?? []).map((p) => p.id), auth.device.id)]);
  return noContent();
}

async function invite(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const room = await ownedRoom(ctx);
  const body = await readJsonObject(ctx.request);
  const fields = new Fields();
  const target = requiredText(body, "userId", fields, { min: 1, max: 64 });
  fields.check();
  if (target === undefined) return fields.unreachable();
  const me = auth.user.id;
  const values = { room: room.id, me, target, low: me < target ? me : target, high: me < target ? target : me, now };
  const friend = `EXISTS (SELECT 1 FROM friendships WHERE user_low = :low AND user_high = :high AND status = 'accepted')
    AND EXISTS (SELECT 1 FROM users t WHERE t.id = :target AND t.disabled = 0)`;
  const known = `(EXISTS (SELECT 1 FROM room_members WHERE room_id = :room AND user_id = :target)
    OR EXISTS (SELECT 1 FROM room_invites WHERE room_id = :room AND invitee_id = :target))`;
  const [inserted, why] = await env.DB.batch([
    named(
      env.DB,
      `INSERT INTO room_invites (room_id, invitee_id, inviter_id, created_at, expires_at)
       SELECT :room, :target, :me, :now, r.expires_at FROM rooms r
       WHERE r.id = :room AND r.owner_id = :me AND ${OPEN} AND ${friend} AND NOT ${known}
         AND (SELECT COUNT(*) FROM room_members WHERE room_id = :room)
           + (SELECT COUNT(*) FROM room_invites WHERE room_id = :room) < ${SEATS}`,
      values,
    ),
    named(env.DB, `SELECT ${friend} AS friend, ${known} AS known`, values),
  ]);
  if (inserted?.meta.changes !== 1) {
    const row = why?.results[0] as { friend: number; known: number };
    // Someone who is not a friend is answered like someone who does not exist.
    if (row.friend !== 1) throw notFound();
    throw conflict(row.known === 1 ? "already_invited" : "room_full");
  }
  await tellPeople(env, [target], auth.device.id);
  return answer(ctx, room, 201);
}

/** The owner takes an invitation back, or the invited person declines it. */
async function deleteInvite(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const target = ctx.params.userId as string;
  const gone = await named(
    env.DB,
    `DELETE FROM room_invites WHERE room_id = :room AND invitee_id = :target AND (invitee_id = :me OR ${OWNS})
     RETURNING inviter_id`,
    { room: ctx.params.id as string, target, me: auth.user.id, now },
  ).first<{ inviter_id: string }>();
  if (gone === null) throw notFound();
  await tellPeople(env, [target, gone.inviter_id], auth.device.id);
  return noContent();
}

async function joinRoom(ctx: AuthedContext): Promise<Response> {
  const { env, now, auth } = ctx;
  const id = ctx.params.id as string;
  const values = { room: id, me: auth.user.id, now };
  const invited = `EXISTS (SELECT 1 FROM room_invites i JOIN rooms r ON r.id = i.room_id
    WHERE i.room_id = :room AND i.invitee_id = :me AND i.expires_at > :now AND ${OPEN} AND ${FRIEND_OF_OWNER})`;
  const [joined, , why] = await env.DB.batch([
    named(
      env.DB,
      `INSERT INTO room_members (room_id, user_id, role, joined_at) SELECT :room, :me, 'member', :now
       WHERE ${invited} AND ${FREE} AND (SELECT COUNT(*) FROM room_members WHERE room_id = :room) < ${SEATS}`,
      values,
    ),
    named(
      env.DB,
      `DELETE FROM room_invites WHERE room_id = :room AND invitee_id = :me
         AND EXISTS (SELECT 1 FROM room_members WHERE room_id = :room AND user_id = :me)`,
      { room: id, me: auth.user.id },
    ),
    named(env.DB, `SELECT ${invited} AS invited, ${FREE} AS free`, values),
  ]);
  if (joined?.meta.changes !== 1) {
    const row = why?.results[0] as { invited: number; free: number };
    if (row.invited !== 1) return answer(ctx, await memberRoom(ctx)); // Already in it, or 404.
    throw conflict(row.free === 1 ? "room_full" : "already_in_room");
  }
  await Promise.all([refreshRoom(env, id), tellPeople(env, [auth.user.id], auth.device.id)]);
  return answer(ctx, (await loadRoom(env.DB, id, now)) as RoomView);
}

/** A member leaves. The owner cannot: a room ends when its owner closes it. */
async function leaveRoom(ctx: AuthedContext): Promise<Response> {
  const { env, auth } = ctx;
  const room = await memberRoom(ctx);
  if (room.ownerId === auth.user.id) throw forbidden();
  await named(env.DB, "DELETE FROM room_members WHERE room_id = :room AND user_id = :me AND role = 'member'", {
    room: room.id,
    me: auth.user.id,
  }).run();
  await Promise.all([refreshRoom(env, room.id), tellPeople(env, [auth.user.id], auth.device.id)]);
  return noContent();
}

async function removeMember(ctx: AuthedContext): Promise<Response> {
  const { env, auth } = ctx;
  const room = await ownedRoom(ctx);
  const target = ctx.params.userId as string;
  const result = await named(env.DB, "DELETE FROM room_members WHERE room_id = :room AND user_id = :target AND role = 'member'", {
    room: room.id,
    target,
  }).run();
  if (result.meta.changes !== 1) throw notFound();
  await Promise.all([refreshRoom(env, room.id), tellPeople(env, [target], auth.device.id)]);
  return noContent();
}

/** A page's ticket for the room's WebSocket. A refusal here tells the page why it cannot go in. */
async function liveTicket(ctx: AuthedContext): Promise<Response> {
  const room = await memberRoom(ctx);
  return json(await newLiveTicket(ctx.env, room.id, ctx.auth.device.id, ctx.now), 201);
}

/** Whose WebSocket this is: the app sends its token, a page its ticket. */
async function liveSession({ request, env, url, params, now }: Context, ticket: string | null): Promise<Auth> {
  if (ticket === null) {
    const auth = await authenticate(request, env, url, now);
    // A browser sends the cookie along with any site's WebSocket request, so it opens nothing.
    if (auth.method === "cookie") throw forbidden();
    return auth;
  }
  if (request.headers.get("Origin") !== url.origin) throw forbidden();
  const deviceId = await ticketDevice(env, ticket, params.id as string, now);
  if (deviceId === null) throw unauthorized();
  return pageSession(env, deviceId, now);
}

/** The room's WebSocket. Session and seat are checked here; the room checks them again as it runs. */
async function live(ctx: Context): Promise<Response> {
  const { request, env } = ctx;
  const ticket = offeredTicket(request);
  const auth = await liveSession(ctx, ticket);
  await consume(env.DB, RULES.roomConnect, auth.device.id, ctx.now);
  requireWebSocket(request);
  const room = await memberRoom({ ...ctx, auth });
  const seat: Seat = { roomId: room.id, userId: auth.user.id, deviceId: auth.device.id };
  // A new request: nothing the client sent, its token least of all, reaches the room.
  return roomStub(env, room.id).fetch("https://room/live", {
    headers: {
      Upgrade: "websocket",
      "X-Room-Seat": JSON.stringify(seat),
      // A browser drops a connection whose answer names none of the protocols it offered.
      ...(ticket === null ? {} : { "Sec-WebSocket-Protocol": LIVE_PROTOCOL }),
    },
  });
}

export function registerRoomRoutes(router: Router): void {
  router.user("GET", "/rooms", myRooms);
  router.user("POST", "/rooms", createRoom, { limit: RULES.roomCreate });
  router.user("GET", "/rooms/:id", getRoom);
  router.user("PATCH", "/rooms/:id", updateRoom);
  router.user("POST", "/rooms/:id/close", closeRoom);
  router.user("POST", "/rooms/:id/join", joinRoom);
  router.user("POST", "/rooms/:id/leave", leaveRoom);
  router.user("POST", "/rooms/:id/invites", invite);
  router.user("DELETE", "/rooms/:id/invites/:userId", deleteInvite);
  router.user("DELETE", "/rooms/:id/members/:userId", removeMember);
  router.user("POST", "/rooms/:id/live-ticket", liveTicket, { limit: RULES.roomConnect, ownWriteLimit: true });
  router.public("GET", "/rooms/:id/live", live);
}
