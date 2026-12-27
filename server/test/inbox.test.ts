import { evictDurableObject } from "cloudflare:test";
import { env } from "cloudflare:workers";
import { afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { inboxStub } from "../src/inbox";
import {
  ADMIN,
  LiveSocket,
  type Signed,
  befriend,
  call,
  createUser,
  enterInbox,
  expectError,
  loginAndroid,
  loginWeb,
  openInbox,
  setupAdmin,
  useClock,
} from "./helpers";

const BORA = { username: "bora-test", displayName: "Bora", password: "bora-password-12" };
const CAN = { username: "can-test", displayName: "Can", password: "can-password-1234" };

let ana: Signed;
let bora: Signed;
let can: Signed;
const opened: LiveSocket[] = [];

/** A device of this account with its app on screen; its greeting is already read. */
const watch = async (who: { token: string }) => {
  const socket = await enterInbox(who.token);
  opened.push(socket);
  await socket.next("hello");
  return socket;
};
const heard = async (socket: LiveSocket) => (await socket.settle()).map((m) => m.type);
const openRoom = async (who: Signed): Promise<string> => {
  const made = await call("POST", "/rooms", { token: who.token, body: { name: "Maç gecesi" } });
  expect(made.status).toBe(201);
  return made.body.room.id;
};
const invite = async (room: string, from: Signed, whom: Signed) =>
  expect((await call("POST", `/rooms/${room}/invites`, { token: from.token, body: { userId: whom.userId } })).status).toBe(201);

beforeAll(async () => {
  await setupAdmin();
  ana = await loginAndroid(ADMIN.username, ADMIN.password);
  await createUser(ana.token, BORA);
  await createUser(ana.token, CAN);
  bora = await loginAndroid(BORA.username, BORA.password);
  can = await loginAndroid(CAN.username, CAN.password);
});

beforeEach(async () => {
  const tables = ["room_invites", "room_members", "rooms", "friendships", "friend_codes", "rate_limits"];
  await env.DB.batch(tables.map((t) => env.DB.prepare(`DELETE FROM ${t}`)));
  await befriend(ana, bora);
});

afterEach(() => {
  for (const socket of opened.splice(0)) if (socket.closed === null) socket.close();
});

describe("the line for news", () => {
  it("opens for the app's token only", async () => {
    expect((await openInbox({})).status).toBe(401);
    expect((await openInbox({ token: `${bora.token.slice(0, -1)}!` })).status).toBe(401);
    const { cookie } = await loginWeb(BORA.username, BORA.password);
    // Any site's request would carry the cookie, whatever page it says it is from.
    expect((await openInbox({ cookie })).status).toBe(403);
    expect((await openInbox({ cookie, origin: "https://evil.example.com" })).status).toBe(403);
    expectError(await call("GET", "/me/live", { token: bora.token }), 426, "upgrade_required");
    // A token in the address would end up in logs, so it opens nothing.
    expectError(await call("GET", `/me/live?token=${bora.token}`, { headers: { Upgrade: "websocket" } }), 401, "unauthorized");
    await watch(bora);
  });

  it("tells every device of the invited person at once, and nobody else", async () => {
    const second = await loginAndroid(BORA.username, BORA.password);
    const [tv, other, stranger, host] = [await watch(bora), await watch(second), await watch(can), await watch(ana)];
    const room = await openRoom(ana);
    await invite(room, ana, bora);
    await tv.next("changed");
    await other.next("changed");
    expect(await heard(stranger)).toEqual([]);
    expect(await heard(host)).toEqual([]);
    // What is new, the device asks for as ever.
    expect((await call("GET", "/rooms", { token: bora.token })).body.invites).toEqual([
      expect.objectContaining({ roomId: room, from: { userId: ana.userId, name: ADMIN.displayName } }),
    ]);
  });

  it("carries a word and nothing about anyone", async () => {
    const tv = await enterInbox(bora.token);
    opened.push(tv);
    const room = await openRoom(ana);
    await invite(room, ana, bora);
    await call("DELETE", `/rooms/${room}/invites/${bora.userId}`, { token: ana.token });
    await call("DELETE", `/friends/${bora.userId}`, { token: ana.token });
    expect(await tv.settle()).toEqual([{ type: "hello" }, { type: "changed" }, { type: "changed" }, { type: "changed" }]);
  });

  it("follows everything that changes what a device would show, and never tells the one that did it", async () => {
    const elsewhere = await loginAndroid(BORA.username, BORA.password);
    const [host, guest, guests] = [await watch(ana), await watch(bora), await watch(elsewhere)];
    const all = async () => ({ host: await heard(host), guest: await heard(guest), guests: await heard(guests) });
    const does = async (who: Signed, method: string, path: string, body?: unknown) => {
      const result = await call(method, path, { token: who.token, body });
      expect(result.status, `${method} ${path}`).toBeLessThan(300);
      return { result, ...(await all()) };
    };
    const quiet = { host: [], guest: [], guests: [] };

    const made = await does(bora, "POST", "/rooms", { name: "Bora'nın odası" });
    expect(made).toMatchObject({ ...quiet, guests: ["changed"] });
    const boras = made.result.body.room.id;
    expect(await does(bora, "POST", `/rooms/${boras}/invites`, { userId: ana.userId })).toMatchObject({ ...quiet, host: ["changed"] });
    // Declined: the one who asked learns it too, for the seats are counted.
    expect(await does(ana, "DELETE", `/rooms/${boras}/invites/${ana.userId}`)).toMatchObject({ host: [], guest: ["changed"], guests: ["changed"] });
    expect(await does(bora, "POST", `/rooms/${boras}/invites`, { userId: ana.userId })).toMatchObject({ ...quiet, host: ["changed"] });
    // Closed while the invitation waits: it goes with the room.
    expect(await does(bora, "POST", `/rooms/${boras}/close`)).toMatchObject({ host: ["changed"], guest: [], guests: ["changed"] });

    const room = await openRoom(ana);
    expect(await all()).toEqual(quiet);
    await invite(room, ana, bora);
    expect(await all()).toEqual({ ...quiet, guest: ["changed"], guests: ["changed"] });
    // Joined on one device: the other's invitation has gone, and it may enter as well.
    expect(await does(bora, "POST", `/rooms/${room}/join`)).toMatchObject({ ...quiet, guests: ["changed"] });
    expect(await does(bora, "POST", `/rooms/${room}/leave`)).toMatchObject({ ...quiet, guests: ["changed"] });
    await invite(room, ana, bora);
    await call("POST", `/rooms/${room}/join`, { token: bora.token });
    await all();
    expect(await does(ana, "DELETE", `/rooms/${room}/members/${bora.userId}`)).toMatchObject({ host: [], guest: ["changed"], guests: ["changed"] });
    await invite(room, ana, bora);
    await call("POST", `/rooms/${room}/join`, { token: bora.token });
    await all();
    expect(await does(ana, "POST", `/rooms/${room}/close`)).toMatchObject({ host: [], guest: ["changed"], guests: ["changed"] });

    expect(await does(ana, "DELETE", `/friends/${bora.userId}`)).toMatchObject({ host: [], guest: ["changed"], guests: ["changed"] });
    const code = async (who: Signed) => (await call("POST", "/friends/code", { token: who.token })).body.code;
    expect(await does(ana, "POST", "/friends/requests", { code: await code(bora) })).toMatchObject({ host: [], guest: ["changed"], guests: ["changed"] });
    // Taken back before an answer.
    expect(await does(ana, "DELETE", `/friends/${bora.userId}`)).toMatchObject({ host: [], guest: ["changed"], guests: ["changed"] });
    await does(ana, "POST", "/friends/requests", { code: await code(bora) });
    expect(await does(bora, "POST", `/friends/${ana.userId}/accept`)).toMatchObject({ host: ["changed"], guest: [], guests: ["changed"] });
  });

  it("does not tell someone that their request was declined", async () => {
    const [asker, asked] = [await watch(can), await watch(ana)];
    const code = (await call("POST", "/friends/code", { token: ana.token })).body.code;
    await call("POST", "/friends/requests", { token: can.token, body: { code } });
    expect(await heard(asked)).toEqual(["changed"]);
    expect((await call("POST", `/friends/${can.userId}/decline`, { token: ana.token })).status).toBe(204);
    expect(await heard(asker)).toEqual([]);
  });

  it("says nothing about a request that changed nothing", async () => {
    const [tv, host] = [await watch(bora), await watch(ana)];
    const room = await openRoom(ana);
    await invite(room, ana, bora);
    expect(await heard(tv)).toEqual(["changed"]);
    expect((await call("POST", `/rooms/${room}/invites`, { token: ana.token, body: { userId: bora.userId } })).status).toBe(409);
    expect((await call("DELETE", `/rooms/${room}/invites/${bora.userId}`, { token: can.token })).status).toBe(404);
    expect((await call("POST", `/friends/${bora.userId}/accept`, { token: ana.token })).status).toBe(404);
    expect(await heard(tv)).toEqual([]);
    expect(await heard(host)).toEqual([]);
  });

  it("ends at once with the session behind it", async () => {
    const [gone, kept] = [await loginAndroid(BORA.username, BORA.password), await loginAndroid(BORA.username, BORA.password)];
    const [lost, stays] = [await watch(gone), await watch(kept)];
    await call("POST", `/admin/devices/${gone.deviceId}/revoke`, { token: ana.token });
    expect(await lost.end()).toBe(4401);
    expect(await heard(stays)).toEqual([]);

    const [mine] = [await watch(await loginAndroid(BORA.username, BORA.password))];
    await call("POST", "/auth/logout", { token: kept.token });
    expect(await stays.end()).toBe(4401);
    await call("POST", `/admin/users/${bora.userId}/revoke-devices`, { token: ana.token });
    expect(await mine.end()).toBe(4401);

    bora = await loginAndroid(BORA.username, BORA.password);
    const last = await watch(bora);
    await call("PATCH", `/admin/users/${bora.userId}`, { token: ana.token, body: { disabled: true } });
    expect(await last.end()).toBe(4401);
    expect((await openInbox({ token: bora.token })).status).toBe(401);
    await call("PATCH", `/admin/users/${bora.userId}`, { token: ana.token, body: { disabled: false } });
    bora = await loginAndroid(BORA.username, BORA.password);
  });

  it("tells a device nothing once its session has ended, even if nobody said so", async () => {
    const silent = await loginAndroid(BORA.username, BORA.password);
    const [ended, tv] = [await watch(silent), await watch(bora)];
    await env.DB.prepare("UPDATE devices SET revoked_at = 1 WHERE id = ?1").bind(silent.deviceId).run();
    await invite(await openRoom(ana), ana, bora);
    expect(await ended.end()).toBe(4401);
    expect(ended.received).toEqual([]);
    await tv.next("changed");
  });

  it("is one for each device, and at most eight for an account", async () => {
    const clock = useClock();
    const before = await watch(bora);
    clock.advance(1000);
    const again = await watch(bora);
    expect(await before.end()).toBe(4408);
    const others: LiveSocket[] = [];
    for (let i = 0; i < 7; i++) {
      clock.advance(1000);
      others.push(await watch(await loginAndroid(BORA.username, BORA.password)));
    }
    expect(await heard(again)).toEqual([]);
    clock.advance(1000);
    others.push(await watch(await loginAndroid(BORA.username, BORA.password)));
    expect(await again.end()).toBe(4408);
    for (const socket of others) expect(await heard(socket)).toEqual([]);
  });

  it("goes on after hibernation", async () => {
    const tv = await watch(bora);
    await evictDurableObject(inboxStub(env, bora.userId));
    await invite(await openRoom(ana), ana, bora);
    await tv.next("changed");
  });

  it("takes no words but a ping", async () => {
    const tv = await watch(bora);
    tv.send({ type: "changed" });
    expect(await tv.end()).toBe(1003);
  });

  it("opens at most sixty times in ten minutes", async () => {
    const statuses = new Set<number>();
    for (let i = 0; i < 60; i++) statuses.add((await call("GET", "/me/live", { token: can.token })).status);
    expect([...statuses]).toEqual([426]);
    expectError(await call("GET", "/me/live", { token: can.token }), 429, "rate_limited");
    expect((await call("GET", "/me/live", { token: bora.token })).status).toBe(426);
  });

  it("is never what an invitation fails on", async () => {
    const away = {
      idFromName: (name: string) => env.INBOX.idFromName(name),
      get: () => {
        throw new Error("The inbox is away");
      },
    };
    const workerEnv = { ...env, INBOX: away as unknown as typeof env.INBOX };
    const room = await openRoom(ana);
    const answer = await call("POST", `/rooms/${room}/invites`, { token: ana.token, body: { userId: bora.userId }, workerEnv });
    expect(answer.status).toBe(201);
    expect((await call("GET", "/rooms", { token: bora.token })).body.invites).toHaveLength(1);
    const phone = await loginAndroid(BORA.username, BORA.password);
    expect((await call("POST", "/auth/logout", { token: phone.token, workerEnv })).status).toBe(204);
    expect((await call("GET", "/me", { token: phone.token })).status).toBe(401);
  });

  it("knows the device from the session, never from the request", async () => {
    const phone = await loginAndroid(CAN.username, CAN.password);
    const response = await openInbox({ token: phone.token, headers: { "X-Inbox-Device": bora.deviceId } });
    const socket = new LiveSocket(response.webSocket as WebSocket);
    opened.push(socket);
    await socket.next("hello");
    await call("POST", "/auth/logout", { token: phone.token });
    expect(await socket.end()).toBe(4401);
  });
});
