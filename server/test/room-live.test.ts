import { evictDurableObject, runDurableObjectAlarm, runInDurableObject } from "cloudflare:test";
import { env } from "cloudflare:workers";
import { afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { roomStub } from "../src/rooms";
import { REACTIONS } from "../src/shared-text";
import {
  ADMIN,
  HOUR,
  type LiveSocket,
  type Signed,
  befriend,
  call,
  createUser,
  enterLive,
  expectError,
  liveTicket,
  loginAndroid,
  loginWeb,
  openLive,
  setupAdmin,
  useClock,
} from "./helpers";

const BORA = { username: "bora-test", displayName: "Bora", password: "bora-password-12" };
const CAN = { username: "can-test", displayName: "Can", password: "can-password-1234" };

let ana: Signed;
let bora: Signed;
let can: Signed;
let room: string;
const opened: LiveSocket[] = [];

const enter = async (who: { token?: string; cookie?: string }, id = room) => {
  const socket = await enterLive(id, who);
  opened.push(socket);
  return socket;
};
const chat = (text: string, clientMsgId: string = crypto.randomUUID()) => ({ type: "chat", text, clientMsgId });
const bring = async (guest: Signed) => {
  expect((await call("POST", `/rooms/${room}/invites`, { token: ana.token, body: { userId: guest.userId } })).status).toBe(201);
  expect((await call("POST", `/rooms/${room}/join`, { token: guest.token })).status).toBe(200);
};

beforeAll(async () => {
  await setupAdmin();
  ana = await loginAndroid(ADMIN.username, ADMIN.password);
  await createUser(ana.token, BORA);
  await createUser(ana.token, CAN);
  bora = await loginAndroid(BORA.username, BORA.password);
  can = await loginAndroid(CAN.username, CAN.password);
  await befriend(ana, bora);
  await befriend(ana, can);
});

beforeEach(async () => {
  await env.DB.batch(["room_invites", "room_members", "rooms", "rate_limits"].map((t) => env.DB.prepare(`DELETE FROM ${t}`)));
  room = (await call("POST", "/rooms", { token: ana.token, body: { name: "Maç gecesi" } })).body.room.id;
  await bring(bora);
});

afterEach(() => {
  for (const socket of opened.splice(0)) if (socket.closed === null) socket.close();
});

describe("getting in", () => {
  it("needs a session, a seat and a WebSocket", async () => {
    expect((await openLive(room, {})).status).toBe(401);
    expect((await openLive(room, { token: can.token })).status).toBe(404);
    expect((await openLive(crypto.randomUUID(), { token: ana.token })).status).toBe(404);
    expectError(await call("GET", `/rooms/${room}/live`, { token: ana.token }), 426, "upgrade_required");
    // A token in the address would end up in logs, so it opens nothing.
    expectError(await call("GET", `/rooms/${room}/live?token=${ana.token}`, { headers: { Upgrade: "websocket" } }), 401, "unauthorized");
  });

  it("lets a browser in from the panel's own page only", async () => {
    const { cookie } = await loginWeb(BORA.username, BORA.password);
    const ticket = await liveTicket(room, cookie);
    for (const origin of ["https://evil.example.com", "http://tv.example.com", "null", null]) {
      expect((await openLive(room, { ticket, origin })).status).toBe(403);
    }
    // A cookie goes along with any site's request, so by itself it opens nothing.
    expect((await openLive(room, { cookie })).status).toBe(403);
    const socket = await enter({ cookie });
    expect((await socket.next("hello")).you).toBe(bora.userId);
  });

  it("takes a ticket for its own room, from its own session and for half a minute only", async () => {
    const clock = useClock();
    const { cookie } = await loginWeb(BORA.username, BORA.password);
    const stranger = await loginWeb(CAN.username, CAN.password);
    expectError(await call("POST", `/rooms/${room}/live-ticket`, { cookie: stranger.cookie }), 404, "not_found");
    expectError(await call("POST", `/rooms/${room}/live-ticket`, {}), 401, "unauthorized");

    const ticket = await liveTicket(room, cookie);
    const status = async (offered: string, id = room) => {
      const response = await openLive(id, { ticket: offered });
      response.webSocket?.accept();
      response.webSocket?.close();
      return response.status;
    };
    expect(await status(ticket)).toBe(101);
    expect(await status(ticket, crypto.randomUUID())).toBe(401);
    expect(await status(ticket.replace(/.$/, (c) => (c === "0" ? "1" : "0")))).toBe(401);
    expect(await status("ticket.nonsense")).toBe(401);
    expect((await openLive(room, { token: ticket })).status).toBe(401);
    expectError(await call("GET", "/me", { token: ticket }), 401, "unauthorized");

    clock.advance(31_000);
    expect(await status(ticket)).toBe(401);
    const fresh = await liveTicket(room, cookie);
    await call("POST", "/auth/logout", { cookie });
    expect(await status(fresh)).toBe(401);
  });

  it("gives no ticket for a room that is over", async () => {
    const { cookie } = await loginWeb(BORA.username, BORA.password);
    await call("POST", `/rooms/${room}/close`, { token: ana.token });
    const result = await call("POST", `/rooms/${room}/live-ticket`, { cookie });
    expect([404, 409]).toContain(result.status);
  });

  it("greets with the room and who is there", async () => {
    const first = await enter(ana);
    const hello = await first.next("hello");
    expect(hello).toMatchObject({ you: ana.userId, room: { id: room, name: "Maç gecesi", controlMode: "owner", channel: null, rev: 0 }, messages: [] });
    expect(hello.room.members.map((m: { name: string; online: boolean }) => [m.name, m.online])).toEqual([
      [ADMIN.displayName, true],
      ["Bora", false],
    ]);
    const online = (yes: boolean) => (m: any) => m.room.members[1]?.online === yes;
    const second = await enter(bora);
    await first.next("room", online(true));
    second.close();
    await first.next("room", online(false));
  });
});

describe("chat and reactions", () => {
  it("reach everyone in the room and nobody else", async () => {
    const [a, b] = [await enter(ana), await enter(bora)];
    a.send(chat("  Gol!  ", "m-1"));
    const message = await b.next("chat");
    expect(message).toEqual({ type: "chat", id: expect.any(String), userId: ana.userId, text: "Gol!", at: expect.any(Number), clientMsgId: "m-1" });
    expect(await a.next("chat")).toEqual(message);
    for (const emoji of REACTIONS) {
      b.send({ type: "reaction", emoji });
      expect(await a.next("reaction")).toEqual({ type: "reaction", userId: bora.userId, emoji, at: expect.any(Number) });
    }
    b.send({ type: "reaction", emoji: "💣" });
    expect(await b.next("error")).toMatchObject({ code: "validation_failed", fields: { emoji: "invalid" } });

    // A sent message lives in the room only: no table of the database has it.
    a.send(chat("Yalnız odada"));
    await b.next("chat");
    const { results } = await env.DB.prepare("SELECT name FROM sqlite_schema WHERE type = 'table' AND name NOT LIKE '\\_%' ESCAPE '\\'").all<{ name: string }>();
    expect(results.length).toBeGreaterThan(10);
    for (const { name } of results.filter((t) => !t.name.startsWith("sqlite_"))) {
      expect(JSON.stringify((await env.DB.prepare(`SELECT * FROM "${name}"`).all()).results)).not.toContain("Yalnız odada");
    }
  });

  it("carry no address, no credential and no unknown field", async () => {
    const [a, b] = [await enter(ana), await enter(bora)];
    await b.settle();
    for (const text of [
      "http://example.com/live/u/p/1.ts",
      "bak: example.com:8080",
      "example.com/list.m3u",
      "www.example.com",
      "username=demo",
      "şifre password = 1234",
      "10.0.0.1",
    ]) {
      a.send(chat(text, "x"));
      expect(await a.next("error"), text).toEqual({ type: "error", code: "validation_failed", fields: { text: "not_allowed" }, clientMsgId: "x" });
    }
    // The database would refuse these names, so they are answered before they get there.
    for (const channel of [{ name: "Awww... kanalı" }, { name: "Örnek", tvgId: "awww.tr" }]) {
      a.send({ type: "channel", ...channel });
      expect(await a.next("error")).toMatchObject({ code: "validation_failed" });
    }
    a.send({ ...chat("Merhaba"), url: "example" });
    expect(await a.next("error")).toMatchObject({ fields: { url: "not_allowed" } });
    a.send(chat(""));
    expect(await a.next("error")).toMatchObject({ fields: { text: "required" } });
    a.send(chat("a".repeat(501)));
    expect(await a.next("error")).toMatchObject({ fields: { text: "too_long" } });
    a.send("{");
    expect(await a.next("error")).toMatchObject({ code: "bad_request" });
    a.send({ type: "play" });
    expect(await a.next("error")).toMatchObject({ code: "validation_failed" });
    expect((await b.settle()).filter((m) => m.type === "chat")).toEqual([]);
    // Ordinary talk with a dot, a score or a time in it goes through.
    for (const text of ["Maç 2.1 bitti.Harika", "20.45'te başlıyor", "3-1", "evet...", "Awww... çok tatlı", "a".repeat(500)]) {
      a.send(chat(text));
      expect((await b.next("chat")).text).toBe(text);
    }
  });

  it("send a repeated message once", async () => {
    const [a, b] = [await enter(ana), await enter(bora)];
    a.send(chat("Merhaba", "same"));
    const first = await a.next("chat");
    await b.next("chat");
    a.send(chat("Merhaba", "same"));
    expect(await a.next("chat")).toEqual(first);
    expect((await b.settle()).filter((m) => m.type === "chat")).toEqual([]);
  });

  it("show a latecomer only what came after they joined", async () => {
    const clock = useClock();
    const a = await enter(ana);
    a.send(chat("Eskisi"));
    await a.next("chat");
    clock.advance(1000);
    await bring(can);
    clock.advance(1000);
    a.send(chat("Yenisi"));
    await a.next("chat");
    const texts = async (who: Signed) => (await (await enter(who)).next("hello")).messages.map((m: { text: string }) => m.text);
    expect(await texts(can)).toEqual(["Yenisi"]);
    expect(await texts(bora)).toEqual(["Eskisi", "Yenisi"]);
  });

  it("have a pace", async () => {
    const clock = useClock();
    const [a, b] = [await enter(ana), await enter(bora)];
    for (let i = 0; i < 21; i++) a.send(chat(`Mesaj ${i}`, `n-${i}`));
    expect(await a.next("error")).toEqual({ type: "error", code: "rate_limited", clientMsgId: "n-20" });
    for (let i = 0; i < 11; i++) a.send({ type: "reaction", emoji: REACTIONS[0] });
    expect(await a.next("error")).toMatchObject({ code: "rate_limited" });
    // The other person is not held back, and the window passes.
    b.send(chat("Ben yazabilirim"));
    await a.next("chat", (m) => m.text === "Ben yazabilirim");
    clock.advance(10_001);
    a.send(chat("Yine ben"));
    await b.next("chat", (m) => m.text === "Yine ben");
    for (let i = 0; i < 70; i++) a.send({ type: "play" });
    expect(await a.end()).toBe(4429);
  });

  it("refuse a frame over the limit", async () => {
    const a = await enter(ana);
    a.send(`"${"ş".repeat(1100)}"`);
    expect(await a.end()).toBe(1009);
  });
});

describe("the channel", () => {
  it("is the owner's, or everyone's when the owner says so", async () => {
    const [a, b] = [await enter(ana), await enter(bora)];
    a.send({ type: "channel", name: "Deneme Spor", tvgId: "spor.example" });
    expect(await b.next("channel")).toEqual({
      type: "channel",
      channel: { name: "Deneme Spor", tvgId: "spor.example" },
      rev: 1,
      userId: ana.userId,
      at: expect.any(Number),
    });
    b.send({ type: "channel", name: "Başka" });
    expect(await b.next("error")).toMatchObject({ code: "forbidden" });
    await call("PATCH", `/rooms/${room}`, { token: ana.token, body: { controlMode: "members" } });
    await b.next("room", (m) => m.room.controlMode === "members");
    b.send({ type: "channel", name: "Başka", ifRev: 1 });
    expect(await a.next("channel", (m) => m.rev === 2)).toMatchObject({ channel: { name: "Başka" }, userId: bora.userId });
    // Two people at once: the second is told, and gets the room as it is.
    a.send({ type: "channel", name: "Geç kalan", ifRev: 1 });
    expect((await a.next("room")).room).toMatchObject({ channel: { name: "Başka" }, rev: 2, channelBy: bora.userId });
    expect(await a.next("error")).toMatchObject({ code: "room_state_changed" });
    expect((await call("GET", `/rooms/${room}`, { token: bora.token })).body.room).toMatchObject({ channel: { name: "Başka" }, rev: 2 });
  });

  it("is a name and a tvg-id, never an address", async () => {
    const [a, b] = [await enter(ana), await enter(bora)];
    await b.settle();
    for (const [message, field] of [
      [{ name: "http://example.com/live/u/p/7.ts" }, "name"],
      [{ name: "example.com:8080/live/u/p/7" }, "name"],
      [{ name: "Kanal 123456789" }, "name"],
      [{ name: "Kanal", tvgId: "http://example.com" }, "tvgId"],
      [{ name: "Kanal", tvgId: "a/b" }, "tvgId"],
      [{ name: "Kanal", tvgId: "123456789" }, "tvgId"],
      [{ name: "Kanal", url: "x" }, "url"],
      [{ name: "Kanal", sourceId: "x" }, "sourceId"],
      [{ name: "Kanal", ifRev: "1" }, "ifRev"],
      [{}, "name"],
    ] as const) {
      a.send({ type: "channel", ...message });
      expect(Object.keys((await a.next("error")).fields)).toEqual([field]);
    }
    expect((await b.settle()).filter((m) => m.type === "channel")).toEqual([]);
  });
});

describe("getting out", () => {
  it("happens at once when a right ends", async () => {
    const a = await enter(ana);
    const phone = await loginAndroid(BORA.username, BORA.password);
    const { cookie } = await loginWeb(BORA.username, BORA.password);
    const [kept, revoked, web] = [await enter(bora), await enter(phone), await enter({ cookie })];
    await call("POST", `/me/devices/${phone.deviceId}/revoke`, { token: bora.token });
    expect(await revoked.end()).toBe(4401);
    await call("POST", "/auth/logout", { cookie });
    expect(await web.end()).toBe(4401);
    kept.send(chat("Ben buradayım"));
    await a.next("chat");

    await call("DELETE", `/rooms/${room}/members/${bora.userId}`, { token: ana.token });
    expect(await kept.end()).toBe(4404);
    expect((await a.next("room", (m) => m.room.members.length === 1)).room.members).toHaveLength(1);

    await bring(bora);
    const again = await enter(bora);
    await call("DELETE", `/friends/${bora.userId}`, { token: ana.token });
    expect(await again.end()).toBe(4404);
    await befriend(ana, bora);

    await bring(bora);
    const last = await enter(bora);
    await call("POST", `/rooms/${room}/close`, { token: ana.token });
    expect(await last.end()).toBe(4409);
    expect(await a.end()).toBe(4409);
  });

  it("happens with a disabled account and when the administrator signs someone out", async () => {
    await bring(can);
    const [a, b, c] = [await enter(ana), await enter(bora), await enter(can)];
    await call("POST", `/admin/users/${bora.userId}/revoke-devices`, { token: ana.token });
    expect(await b.end()).toBe(4401);
    await call("PATCH", `/admin/users/${can.userId}`, { token: ana.token, body: { disabled: true } });
    expect(await c.end()).toBe(4401);
    await a.next("room", (m) => m.room.members.length === 2);
    await call("PATCH", `/admin/users/${can.userId}`, { token: ana.token, body: { disabled: false } });
    bora = await loginAndroid(BORA.username, BORA.password);
    can = await loginAndroid(CAN.username, CAN.password);
  });

  it("happens within a minute even if nobody told the room", async () => {
    const clock = useClock();
    const { cookie } = await loginWeb(BORA.username, BORA.password);
    const [a, web] = [await enter(ana), await enter({ cookie })];
    await web.next("hello");
    clock.advance(12 * HOUR - 1000);
    // The web session has a second left, and so has the room; the session was opened first.
    await env.DB.prepare("UPDATE rooms SET expires_at = expires_at + 3600000").run();
    clock.advance(2000);
    expect(await runDurableObjectAlarm(roomStub(env, room))).toBe(true);
    expect(await web.end()).toBe(4401);
    a.send(chat("Hâlâ açık"));
    await a.next("chat");
    clock.advance(HOUR);
    expect(await runDurableObjectAlarm(roomStub(env, room))).toBe(true);
    expect(await a.end()).toBe(4409);
  });

  it("makes room for a fourth connection of the same person", async () => {
    const sockets = [];
    for (let i = 0; i < 4; i++) sockets.push(await enter(bora));
    expect(await (sockets[0] as LiveSocket).end()).toBe(4408);
    await (sockets[1] as LiveSocket).settle();
  });

  it("lets a phone's lost connections make way before the same person's TV", async () => {
    const clock = useClock();
    const tv = await enter(bora);
    const { cookie } = await loginWeb(BORA.username, BORA.password);
    const phone: LiveSocket[] = [];
    for (let i = 0; i < 5; i++) {
      clock.advance(1000);
      phone.push(await enter({ cookie }));
    }
    for (const lost of phone.slice(0, 3)) expect(await lost.end()).toBe(4408);
    await (phone[4] as LiveSocket).settle();
    await tv.settle();
    expect(tv.closed).toBeNull();
  });

  it("goes on after a check the database did not answer", async () => {
    const a = await enter(ana);
    await a.next("hello");
    const next = await runInDurableObject(roomStub(env, room), async (object, state) => {
      const inside = object as unknown as { env: unknown; alarm(): Promise<void> };
      const real = inside.env;
      const down = () => {
        throw new Error("The database is away");
      };
      inside.env = { DB: { prepare: down, batch: down } };
      await state.storage.deleteAlarm();
      await inside.alarm().catch(() => undefined);
      inside.env = real;
      return state.storage.getAlarm();
    });
    expect(next).not.toBeNull();
    a.send(chat("Hâlâ buradayız"));
    await a.next("chat");
  });

  it("stops checking once the room is over", async () => {
    const a = await enter(ana);
    await a.next("hello");
    await call("POST", `/rooms/${room}/close`, { token: ana.token });
    await a.end();
    const next = await runInDurableObject(roomStub(env, room), async (object, state) => {
      await (object as unknown as { alarm(): Promise<void> }).alarm();
      return state.storage.getAlarm();
    });
    expect(next).toBeNull();
  });
});

describe("the room object", () => {
  it("keeps the later of two answers about itself, whichever arrives first", async () => {
    const a = await enter(ana);
    await a.next("hello");
    const name = await runInDurableObject(roomStub(env, room), async (object) => {
      const inside = object as unknown as { env: { DB: D1Database }; room: { name: string }; refresh(): Promise<void> };
      const real = inside.env;
      let arrive = () => {};
      const held = new Promise<void>((resolve) => (arrive = resolve));
      const batch = async (statements: D1PreparedStatement[]) => {
        const answer = await real.DB.batch(statements);
        await held;
        return answer;
      };
      inside.env = { ...real, DB: { prepare: (sql: string) => real.DB.prepare(sql), batch } as unknown as D1Database };
      const early = inside.refresh();
      inside.env = real;
      await scheduler.wait(50);
      await real.DB.prepare("UPDATE rooms SET name = 'Yeni ad' WHERE id = ?1").bind(room).run();
      await inside.refresh();
      arrive();
      await early;
      return inside.room.name;
    });
    expect(name).toBe("Yeni ad");
  });

  it("never goes back to an earlier channel, however late the database's answer is", async () => {
    const a = await enter(ana);
    a.send({ type: "channel", name: "Örnek Spor" });
    await a.next("channel");
    // The room's check asks the database; before the answer is back, the channel changes.
    await runInDurableObject(roomStub(env, room), async (object) => {
      const inside = object as unknown as { room: { rev: number; channel: unknown }; refresh(): Promise<void> };
      const checked = inside.refresh();
      inside.room = { ...inside.room, rev: 2, channel: { name: "Örnek Haber" } };
      await checked;
    });
    expect((await a.next("room")).room).toMatchObject({ rev: 2, channel: { name: "Örnek Haber" } });
  });

  it("goes on after hibernation", async () => {
    const [a, b] = [await enter(ana), await enter(bora)];
    a.send(chat("Önce", "before"));
    await b.next("chat");
    await evictDurableObject(roomStub(env, room));
    b.send(chat("Sonra", "after"));
    expect((await a.next("chat", (m) => m.clientMsgId === "after")).userId).toBe(bora.userId);
    a.send(chat("Önce", "before"));
    await a.next("chat", (m) => m.clientMsgId === "before");
    await evictDurableObject(roomStub(env, room));
    b.close();
    await a.next("room", (m) => m.room.members[1].online === false);
  });

  it("forgets the chat when the room closes", async () => {
    const a = await enter(ana);
    a.send(chat("Kalmasın"));
    await a.next("chat");
    const rows = () =>
      runInDurableObject(roomStub(env, room), (_, state) =>
        state.storage.sql.exec("SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'chat'").toArray().length,
      );
    expect(await rows()).toBe(1);
    await call("POST", `/rooms/${room}/close`, { token: ana.token });
    await a.end();
    expect(await rows()).toBe(0);
  });

  it("cannot be reached around the Worker's checks", async () => {
    // The seat comes from the session; one the client sends is dropped.
    const headers = { Upgrade: "websocket", "X-Room-Seat": JSON.stringify({ roomId: room, userId: ana.userId, deviceId: ana.deviceId }) };
    expectError(await call("GET", `/rooms/${room}/live`, { token: can.token, headers }), 404, "not_found");
  });
});
