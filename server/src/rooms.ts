import type { Env } from "./env";
import type { RoomChannel } from "./shared-text";
import { named } from "./sql";

export const SEATS = 8;
export const ROOM_MS = 12 * 60 * 60 * 1000;

export type ControlMode = "owner" | "members";

/** SQL condition: room `r` is still running. */
export const OPEN = `(r.status = 'open' AND r.expires_at > :now
  AND EXISTS (SELECT 1 FROM users o WHERE o.id = r.owner_id AND o.disabled = 0))`;

/** SQL condition: `:me` sits in no running room; a person watches in one room at a time. */
export const FREE = `NOT EXISTS (SELECT 1 FROM room_members m JOIN rooms r ON r.id = m.room_id
  WHERE m.user_id = :me AND ${OPEN})`;

export interface RoomView {
  id: string;
  name: string;
  ownerId: string;
  controlMode: ControlMode;
  expiresAt: number;
  open: boolean;
  channel: RoomChannel | null;
  rev: number;
  channelBy: string | null;
  members: { userId: string; name: string; role: "owner" | "member"; joinedAt: number }[];
}

interface RoomRow {
  id: string;
  name: string;
  owner_id: string;
  control_mode: ControlMode;
  expires_at: number;
  is_open: number;
  channel_name: string | null;
  channel_tvg_id: string | null;
  state_rev: number;
  state_updated_by: string | null;
}

interface MemberRow {
  user_id: string;
  display_name: string;
  role: "owner" | "member";
  joined_at: number;
}

export async function loadRoom(db: D1Database, id: string, now: number): Promise<RoomView | null> {
  const [rooms, members] = await db.batch([
    named(db, `SELECT r.*, ${OPEN} AS is_open FROM rooms r WHERE r.id = :id`, { id, now }),
    named(
      db,
      `SELECT m.user_id, u.display_name, m.role, m.joined_at FROM room_members m JOIN users u ON u.id = m.user_id
       WHERE m.room_id = :id AND u.disabled = 0 ORDER BY m.role = 'owner' DESC, m.joined_at, m.user_id`,
      { id },
    ),
  ]);
  const row = rooms?.results[0] as RoomRow | undefined;
  if (row === undefined) return null;
  return {
    id: row.id,
    name: row.name,
    ownerId: row.owner_id,
    controlMode: row.control_mode,
    expiresAt: row.expires_at,
    open: row.is_open === 1,
    channel:
      row.channel_name === null
        ? null
        : { name: row.channel_name, ...(row.channel_tvg_id === null ? {} : { tvgId: row.channel_tvg_id }) },
    rev: row.state_rev,
    channelBy: row.state_updated_by,
    members: ((members?.results ?? []) as MemberRow[]).map((m) => ({
      userId: m.user_id,
      name: m.display_name,
      role: m.role,
      joinedAt: m.joined_at,
    })),
  };
}

/** The room as its members see it. */
export function roomJson(room: RoomView, isOnline?: (userId: string) => boolean) {
  return {
    id: room.id,
    name: room.name,
    ownerId: room.ownerId,
    controlMode: room.controlMode,
    expiresAt: room.expiresAt,
    channel: room.channel,
    rev: room.rev,
    channelBy: room.channelBy,
    members: room.members.map(({ userId, name, role }) => ({
      userId,
      name,
      role,
      ...(isOnline === undefined ? {} : { online: isOnline(userId) }),
    })),
  };
}

export type ChannelChange = { rev: number } | { error: "not_found" | "room_closed" | "forbidden" | "room_state_changed" };

/** Sets the room's channel if `userId` may, and (with `ifRev`) if nobody changed it meanwhile. */
export async function setRoomChannel(
  db: D1Database,
  roomId: string,
  userId: string,
  channel: RoomChannel,
  ifRev: number | null,
  now: number,
): Promise<ChannelChange> {
  const updated = await named(
    db,
    `UPDATE rooms AS r SET channel_name = :name, channel_tvg_id = :tvg, state_rev = state_rev + 1,
       state_updated_at = :now, state_updated_by = :me
     WHERE r.id = :room AND ${OPEN} AND (:rev IS NULL OR r.state_rev = :rev)
       AND EXISTS (SELECT 1 FROM room_members m WHERE m.room_id = r.id AND m.user_id = :me
                   AND (m.role = 'owner' OR r.control_mode = 'members'))
     RETURNING state_rev`,
    { name: channel.name, tvg: channel.tvgId ?? null, now, me: userId, room: roomId, rev: ifRev },
  ).first<{ state_rev: number }>();
  if (updated !== null) return { rev: updated.state_rev };
  const room = await loadRoom(db, roomId, now);
  if (room === null || !room.members.some((m) => m.userId === userId)) return { error: "not_found" };
  if (!room.open) return { error: "room_closed" };
  if (room.controlMode === "owner" && room.ownerId !== userId) return { error: "forbidden" };
  return { error: "room_state_changed" };
}

export function roomStub(env: Env, roomId: string) {
  return env.ROOMS.get(env.ROOMS.idFromName(roomId));
}

/** Tells a room that something about it changed. A missed notice is made up for within a minute. */
export async function refreshRoom(env: Env, roomId: string): Promise<void> {
  try {
    await roomStub(env, roomId).refresh();
  } catch (error) {
    console.error(`A room was not told about a change: ${error instanceof Error ? error.name : "unknown error"}`);
  }
}

/** The same for every running room `userId` sits in: after a sign-out, a revocation or a new name. */
export async function refreshRoomsOf(env: Env, userId: string): Promise<void> {
  const { results } = await env.DB.prepare(
    `SELECT m.room_id FROM room_members m JOIN rooms r ON r.id = m.room_id WHERE m.user_id = ?1 AND r.status = 'open' LIMIT 10`,
  )
    .bind(userId)
    .all<{ room_id: string }>();
  await Promise.all(results.map((row) => refreshRoom(env, row.room_id)));
}
