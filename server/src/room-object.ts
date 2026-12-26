import { DurableObject } from "cloudflare:workers";
import { now } from "./clock";
import { utf8 } from "./crypto";
import type { Env } from "./env";
import { ApiError, type JsonObject, isObject } from "./http";
import { ANDROID_IDLE_MS } from "./model";
import { type RoomView, loadRoom, roomJson, setRoomChannel } from "./rooms";
import { REACTIONS, chatText, onlyKeys, roomChannel } from "./shared-text";
import { Fields } from "./validation";

/** Whose socket it is. The Worker fills it from the checked session, never from the request. */
export interface Seat {
  roomId: string;
  userId: string;
  deviceId: string;
}

/** Why the room ended a socket; the clients act on these (docs/api.md §4.5). */
export const CLOSE = { session: 4401, notMember: 4404, replaced: 4408, closed: 4409, tooMany: 4429 } as const;

const MAX_FRAME_BYTES = 2048;
const SOCKETS_PER_USER = 3;
const KEPT_MESSAGES = 100;
/** Sessions and seats are checked again at least this often while anyone is connected. */
const RECHECK_MS = 60_000;
const LIMITS = { frame: [60, 10_000], chat: [20, 10_000], reaction: [10, 10_000], channel: [20, 60_000] } as const;
const CLIENT_ID = /^[A-Za-z0-9-]{1,64}$/;

interface ChatRow extends Record<string, SqlStorageValue> {
  id: string;
  user_id: string;
  text: string;
  at: number;
  client_id: string;
}

/**
 * One room while it runs: relays chat, reactions and the channel between its members. D1 decides
 * who is a member and which channel is on; this object holds only the sockets and the last
 * messages, and forgets both when the room ends. No source, address or credential passes here.
 */
export class RoomObject extends DurableObject<Env> {
  private room: RoomView | null = null;
  /** Checks that were started, and the latest one whose answer is in. */
  private started = 0;
  private answered = 0;
  private readonly hits = new Map<string, number[]>();

  constructor(ctx: DurableObjectState, env: Env) {
    super(ctx, env);
    // Answered without waking the object: an idle room costs nothing.
    ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair("ping", "pong"));
  }

  /** Only the Worker can call this, with a seat it has checked. */
  override async fetch(request: Request): Promise<Response> {
    const seat = JSON.parse(request.headers.get("X-Room-Seat") ?? "") as Seat;
    this.ctx.storage.kv.put("room", seat.roomId);
    const own = this.sockets().filter((ws) => seatOf(ws).userId === seat.userId);
    const { 0: client, 1: server } = new WebSocketPair();
    this.ctx.acceptWebSocket(server);
    server.serializeAttachment({ ...seat, at: now() });
    // A phone that lost its network leaves dead sockets behind. A device's own older ones make
    // way first, so they never push the same person's TV out; then the oldest.
    const elsewhere = (ws: WebSocket) => Number(seatOf(ws).deviceId !== seat.deviceId);
    own.sort((a, b) => elsewhere(a) - elsewhere(b) || a.deserializeAttachment().at - b.deserializeAttachment().at);
    for (const ws of own.slice(0, Math.max(0, own.length - SOCKETS_PER_USER + 1))) ws.close(CLOSE.replaced, "replaced");

    await this.refresh();
    const joinedAt = this.room?.members.find((m) => m.userId === seat.userId)?.joinedAt;
    if (this.room !== null && joinedAt !== undefined && server.readyState === WebSocket.OPEN) {
      const messages = this.chat()
        .exec<ChatRow>("SELECT * FROM chat WHERE at >= ? ORDER BY seq", joinedAt)
        .toArray()
        .map(chatJson);
      send(server, { type: "hello", you: seat.userId, serverTime: now(), room: this.json(this.room), messages });
    }
    const protocol = request.headers.get("Sec-WebSocket-Protocol");
    return new Response(null, {
      status: 101,
      webSocket: client,
      headers: protocol === null ? {} : { "Sec-WebSocket-Protocol": protocol },
    });
  }

  /** Reads the room again, ends the sockets that may no longer stay and tells the others. */
  async refresh(): Promise<void> {
    const roomId = this.ctx.storage.kv.get<string>("room");
    if (roomId === undefined) return; // Nobody has connected to this room yet.
    const at = now();
    const turn = ++this.started;
    const sockets = this.sockets();
    const [room, sessions] = await Promise.all([loadRoom(this.env.DB, roomId, at), this.liveSessions(sockets, at)]);
    if (turn < this.answered) return; // A later check has already answered, for these sockets too.
    this.answered = turn;
    // The channel may have changed while the database was asked: the newer one stays.
    const known = this.room;
    this.room =
      room !== null && known !== null && known.rev > room.rev
        ? { ...room, channel: known.channel, rev: known.rev, channelBy: known.channelBy }
        : room;
    if (room === null || !room.open) {
      for (const ws of sockets) ws.close(CLOSE.closed, "room_closed");
      this.room = null;
      await this.ctx.storage.deleteAlarm();
      await this.ctx.storage.deleteAll();
      return;
    }
    for (const ws of sockets) {
      const seat = seatOf(ws);
      if (!sessions.has(seat.deviceId)) ws.close(CLOSE.session, "unauthorized");
      else if (!room.members.some((m) => m.userId === seat.userId)) ws.close(CLOSE.notMember, "not_found");
    }
    this.tellRoom();
    // Without anyone connected, the next thing to do is to forget the chat when the room expires.
    await this.ctx.storage.setAlarm(this.sockets().length > 0 ? Math.min(at + RECHECK_MS, room.expiresAt) : room.expiresAt);
  }

  override async alarm(): Promise<void> {
    // Set first: if the database does not answer, seats and sessions are checked a minute later.
    if (this.ctx.storage.kv.get("room") !== undefined) await this.ctx.storage.setAlarm(now() + RECHECK_MS);
    await this.refresh();
  }

  override async webSocketMessage(ws: WebSocket, data: string | ArrayBuffer): Promise<void> {
    const seat = seatOf(ws);
    if (typeof data !== "string" || utf8(data).byteLength > MAX_FRAME_BYTES) return ws.close(1009, "too_big");
    if (!this.within("frame", seat.userId)) return ws.close(CLOSE.tooMany, "rate_limited");
    if (this.room === null) await this.refresh(); // Woken from hibernation.
    if (this.room === null || ws.readyState !== WebSocket.OPEN) return;

    let body: unknown;
    try {
      body = JSON.parse(data);
    } catch {
      return send(ws, { type: "error", code: "bad_request" });
    }
    if (!isObject(body)) return send(ws, { type: "error", code: "bad_request" });
    const about = typeof body.clientMsgId === "string" && CLIENT_ID.test(body.clientMsgId) ? { clientMsgId: body.clientMsgId } : {};
    try {
      if (body.type === "chat") this.say(ws, seat, body);
      else if (body.type === "reaction") this.react(ws, seat, body);
      else if (body.type === "channel") await this.changeChannel(ws, seat, body);
      else send(ws, { type: "error", code: "validation_failed", fields: { type: "invalid" } });
    } catch (error) {
      if (!(error instanceof ApiError)) throw error;
      send(ws, { type: "error", code: error.code, ...(error.fields ? { fields: error.fields } : {}), ...about });
    }
  }

  override async webSocketClose(ws: WebSocket): Promise<void> {
    if (this.room === null) await this.refresh();
    else this.tellRoom(ws);
  }

  override async webSocketError(ws: WebSocket): Promise<void> {
    await this.webSocketClose(ws);
  }

  private say(ws: WebSocket, seat: Seat, body: JsonObject): void {
    const fields = new Fields();
    onlyKeys(body, ["type", "text", "clientMsgId"], fields);
    const text = chatText(body, fields);
    const clientId = body.clientMsgId;
    if (typeof clientId !== "string" || !CLIENT_ID.test(clientId)) fields.add("clientMsgId", "invalid");
    fields.check();
    const sql = this.chat();
    // Sent again after a lost connection: the sender gets the stored one, the others nothing.
    const sent = sql.exec<ChatRow>("SELECT * FROM chat WHERE user_id = ? AND client_id = ?", seat.userId, clientId as string).toArray()[0];
    if (sent !== undefined) return send(ws, { type: "chat", ...chatJson(sent) });
    if (!this.within("chat", seat.userId)) throw new ApiError(429, "rate_limited");
    const row: ChatRow = { id: crypto.randomUUID(), user_id: seat.userId, text: text as string, at: now(), client_id: clientId as string };
    sql.exec("INSERT INTO chat (id, user_id, text, at, client_id) VALUES (?, ?, ?, ?, ?)", row.id, row.user_id, row.text, row.at, row.client_id);
    sql.exec("DELETE FROM chat WHERE seq <= (SELECT MAX(seq) FROM chat) - ?", KEPT_MESSAGES);
    this.tell({ type: "chat", ...chatJson(row) });
  }

  private react(_ws: WebSocket, seat: Seat, body: JsonObject): void {
    const fields = new Fields();
    onlyKeys(body, ["type", "emoji"], fields);
    if (typeof body.emoji !== "string" || !REACTIONS.includes(body.emoji)) fields.add("emoji", "invalid");
    fields.check();
    if (!this.within("reaction", seat.userId)) throw new ApiError(429, "rate_limited");
    this.tell({ type: "reaction", userId: seat.userId, emoji: body.emoji, at: now() });
  }

  private async changeChannel(ws: WebSocket, seat: Seat, body: JsonObject): Promise<void> {
    const fields = new Fields();
    onlyKeys(body, ["type", "name", "tvgId", "ifRev"], fields);
    const channel = roomChannel(body, fields);
    const ifRev = body.ifRev;
    if (ifRev !== undefined && (typeof ifRev !== "number" || !Number.isSafeInteger(ifRev) || ifRev < 0)) fields.add("ifRev", "invalid");
    fields.check();
    if (channel === undefined) return fields.unreachable();
    if (!this.within("channel", seat.userId)) throw new ApiError(429, "rate_limited");
    const at = now();
    const change = await setRoomChannel(this.env.DB, seat.roomId, seat.userId, channel, (ifRev as number | undefined) ?? null, at);
    if ("error" in change) {
      await this.refresh(); // The sender is behind: this brings the room as it is now.
      if (ws.readyState === WebSocket.OPEN) send(ws, { type: "error", code: change.error });
      return;
    }
    if (this.room !== null && change.rev > this.room.rev) {
      this.room = { ...this.room, channel, rev: change.rev, channelBy: seat.userId };
    }
    this.tell({ type: "channel", channel, rev: change.rev, userId: seat.userId, at });
  }

  /** The device ids among these sockets whose session still stands. */
  private async liveSessions(sockets: WebSocket[], at: number): Promise<Set<string>> {
    const ids = [...new Set(sockets.map((ws) => seatOf(ws).deviceId))];
    if (ids.length === 0) return new Set();
    const { results } = await this.env.DB.prepare(
      `SELECT d.id FROM devices d JOIN users u ON u.id = d.user_id
       WHERE d.id IN (${ids.map((_, i) => `?${i + 3}`).join(", ")}) AND d.revoked_at IS NULL AND u.disabled = 0
         AND ((d.platform = 'web' AND d.expires_at > ?1) OR (d.platform <> 'web' AND d.last_seen_at > ?2))`,
    )
      .bind(at, at - ANDROID_IDLE_MS, ...ids)
      .all<{ id: string }>();
    return new Set(results.map((row) => row.id));
  }

  private chat(): SqlStorage {
    const { sql } = this.ctx.storage;
    sql.exec(`CREATE TABLE IF NOT EXISTS chat (seq INTEGER PRIMARY KEY AUTOINCREMENT, id TEXT NOT NULL, user_id TEXT NOT NULL,
      text TEXT NOT NULL, at INTEGER NOT NULL, client_id TEXT NOT NULL, UNIQUE (user_id, client_id))`);
    return sql;
  }

  private sockets(): WebSocket[] {
    return this.ctx.getWebSockets().filter((ws) => ws.readyState === WebSocket.OPEN);
  }

  private json(room: RoomView, leaving?: WebSocket) {
    const online = new Set(this.sockets().filter((ws) => ws !== leaving).map((ws) => seatOf(ws).userId));
    return roomJson(room, (userId) => online.has(userId));
  }

  private tellRoom(leaving?: WebSocket): void {
    if (this.room !== null) this.tell({ type: "room", room: this.json(this.room, leaving) }, leaving);
  }

  private tell(message: unknown, except?: WebSocket): void {
    for (const ws of this.sockets()) if (ws !== except) send(ws, message);
  }

  /** Counts one `kind` for this person; false once they are over its limit. */
  private within(kind: keyof typeof LIMITS, userId: string): boolean {
    const [limit, windowMs] = LIMITS[kind];
    const key = `${kind}:${userId}`;
    const at = now();
    const recent = (this.hits.get(key) ?? []).filter((t) => t > at - windowMs);
    if (recent.length < limit) recent.push(at);
    else return false;
    this.hits.set(key, recent);
    return true;
  }
}

function seatOf(ws: WebSocket): Seat {
  return ws.deserializeAttachment() as Seat;
}

function chatJson(row: ChatRow) {
  return { id: row.id, userId: row.user_id, text: row.text, at: row.at, clientMsgId: row.client_id };
}

function send(ws: WebSocket, message: unknown): void {
  try {
    ws.send(JSON.stringify(message));
  } catch {
    // Closed meanwhile; its close event follows.
  }
}
