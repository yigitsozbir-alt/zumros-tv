import { env } from "cloudflare:workers";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";
import {
  ADMIN,
  DAY,
  HOUR,
  MINUTE,
  type Signed,
  XTREAM_SOURCE,
  befriend,
  call,
  createSource,
  createUser,
  expectError,
  loginAndroid,
  loginWeb,
  setupAdmin,
  useClock,
} from "./helpers";

let ana: Signed; // The administrator: in friends and rooms an ordinary person.
let bora: Signed;
let can: Signed;
let dila: Signed;

const account = (name: string) => ({ username: `${name}-test`, displayName: name, password: `${name}-password-12` });

beforeAll(async () => {
  await setupAdmin();
  ana = await loginAndroid(ADMIN.username, ADMIN.password);
  const signed = [];
  for (const name of ["bora", "cancan", "dila"]) {
    await createUser(ana.token, account(name));
    signed.push(await loginAndroid(account(name).username, account(name).password));
  }
  [bora, can, dila] = signed as [Signed, Signed, Signed];
});

beforeEach(async () => {
  const tables = ["room_invites", "room_members", "rooms", "friendships", "friend_codes", "rate_limits"];
  await env.DB.batch(tables.map((t) => env.DB.prepare(`DELETE FROM ${t}`)));
});

const codeOf = async (who: Signed) => (await call("POST", "/friends/code", { token: who.token })).body.code as string;
const ask = (who: Signed, code: string, ip?: string) =>
  call("POST", "/friends/requests", { token: who.token, body: { code }, ...(ip ? { ip } : {}) });
const friendsOf = async (who: Signed) => (await call("GET", "/friends", { token: who.token })).body;
const names = (people: { name: string }[]) => people.map((p) => p.name);

const open = async (who: Signed, body: Record<string, unknown> = { name: "Maç gecesi" }) => {
  const created = await call("POST", "/rooms", { token: who.token, body });
  expect(created.status, created.text).toBe(201);
  return created.body.room.id as string;
};
const invite = (who: Signed, room: string, guest: Signed | string) =>
  call("POST", `/rooms/${room}/invites`, { token: who.token, body: { userId: typeof guest === "string" ? guest : guest.userId } });
const join = (who: Signed, room: string) => call("POST", `/rooms/${room}/join`, { token: who.token });
const roomsOf = async (who: Signed) => (await call("GET", "/rooms", { token: who.token })).body;

describe("friends", () => {
  it("become friends with a code and the other side's yes", async () => {
    const created = await call("POST", "/friends/code", { token: bora.token });
    expect(created.status).toBe(201);
    expect(created.body.code).toMatch(/^[A-Z0-9]{4}-[A-Z0-9]{4}$/);
    const stored = await env.DB.prepare("SELECT * FROM friend_codes").all();
    expect(JSON.stringify(stored.results)).not.toContain(created.body.code.replace("-", ""));

    const asked = await ask(can, created.body.code.toLowerCase());
    expect(asked.status, asked.text).toBe(201);
    expect(asked.body).toEqual({ status: "pending", friend: { userId: bora.userId, name: "bora" } });
    expectError(await ask(can, created.body.code), 409, "friend_request_pending");
    expect(names((await friendsOf(bora)).incoming)).toEqual(["cancan"]);
    expect(names((await friendsOf(can)).outgoing)).toEqual(["bora"]);
    expect((await friendsOf(can)).friends).toEqual([]);

    // Only the person who was asked can say yes.
    expectError(await call("POST", `/friends/${bora.userId}/accept`, { token: can.token }), 404, "not_found");
    expect((await call("POST", `/friends/${can.userId}/accept`, { token: bora.token })).status).toBe(204);
    expect(names((await friendsOf(bora)).friends)).toEqual(["cancan"]);
    expect(names((await friendsOf(can)).friends)).toEqual(["bora"]);
    expectError(await ask(can, created.body.code), 409, "already_friends");
  });

  it("answers every code that does not work in the same words", async () => {
    const clock = useClock();
    const replaced = await codeOf(bora);
    const own = await codeOf(can);
    const current = await codeOf(bora);
    const answers = [await ask(can, "ABCD-2345"), await ask(can, "not a code"), await ask(can, replaced), await ask(can, own)];
    clock.advance(DAY + 1);
    answers.push(await ask(can, current));
    for (const answer of answers) {
      expectError(answer, 404, "invalid_friend_code");
      expect(answer.text).toBe(answers[0]?.text);
    }
    expect((await friendsOf(bora)).incoming).toEqual([]);
  });

  it("stops guessing, even once the guess is right", async () => {
    const code = await codeOf(bora);
    for (let i = 0; i < 10; i++) expectError(await ask(can, `ABCD-234${"BCDEFGHJKM"[i]}`), 404, "invalid_friend_code");
    expectError(await ask(can, code), 429, "rate_limited");
    // The same address cannot go on with other accounts for long either.
    for (let i = 0; i < 30; i++) await ask([ana, dila, bora][i % 3] as Signed, "ABCD-2345", "192.0.2.1");
    await env.DB.prepare("DELETE FROM rate_limits WHERE key LIKE '%:user:%'").run();
    expectError(await ask(dila, code, "192.0.2.1"), 429, "rate_limited");
  });

  it("counts guesses made at the same time", async () => {
    const answers = await Promise.all(Array.from({ length: 30 }, () => ask(can, "ABCD-2345")));
    expect(answers.filter((a) => a.status === 404)).toHaveLength(10);
    expect(answers.filter((a) => a.status === 429)).toHaveLength(20);
  });

  it("makes two people who ask each other friends at once", async () => {
    await ask(can, await codeOf(bora));
    const back = await ask(bora, await codeOf(can));
    expect(back.status).toBe(200);
    expect(back.body.status).toBe("accepted");
    expect(names((await friendsOf(can)).friends)).toEqual(["bora"]);
  });

  it("keeps a declined person from asking again for a week, without telling them", async () => {
    const clock = useClock();
    await ask(can, await codeOf(bora));
    expect((await call("POST", `/friends/${can.userId}/decline`, { token: bora.token })).status).toBe(204);
    expect(await friendsOf(can)).toMatchObject({ friends: [], incoming: [], outgoing: [] });
    const again = await ask(can, await codeOf(bora));
    expectError(again, 404, "invalid_friend_code");
    // The one who declined may change their mind.
    expect((await ask(bora, await codeOf(can))).status).toBe(201);
    await call("DELETE", `/friends/${can.userId}`, { token: bora.token });
    await ask(can, await codeOf(bora));
    await call("POST", `/friends/${can.userId}/decline`, { token: bora.token });
    clock.advance(7 * DAY + 1);
    expect((await ask(can, await codeOf(bora))).status).toBe(201);
  });

  it("lets a request lapse after two weeks and be taken back", async () => {
    const clock = useClock();
    await ask(can, await codeOf(bora));
    clock.advance(14 * DAY + 1);
    expect((await friendsOf(bora)).incoming).toEqual([]);
    expectError(await call("POST", `/friends/${can.userId}/accept`, { token: bora.token }), 404, "not_found");
    await ask(can, await codeOf(bora));
    expectError(await call("DELETE", `/friends/${can.userId}`, { token: bora.token }), 404, "not_found");
    expect((await call("DELETE", `/friends/${bora.userId}`, { token: can.token })).status).toBe(204);
    expect((await friendsOf(bora)).incoming).toEqual([]);
  });

  it("limits how many requests wait", async () => {
    const now = Date.now();
    const fill = (from: string, count: number, to?: string) =>
      env.DB.batch(
        Array.from({ length: count }, (_, i) => {
          const other = `zz-${from.slice(0, 8)}-${i}`;
          const [asker, asked] = to === undefined ? [from, other] : [other, to];
          return [
            env.DB.prepare(
              "INSERT OR IGNORE INTO users (id, username, display_name, role, disabled, created_at) VALUES (?1, ?1, 'x', 'user', 0, 1)",
            ).bind(other),
            env.DB.prepare(
              "INSERT INTO friendships (user_low, user_high, requested_by, status, created_at, expires_at) VALUES (?1, ?2, ?3, 'pending', ?4, ?5)",
            ).bind(asker < asked ? asker : asked, asker < asked ? asked : asker, asker, now, now + DAY),
          ];
        }).flat(),
      );
    await fill(can.userId, 10);
    expectError(await ask(can, await codeOf(bora)), 409, "friend_request_limit");
    await fill(dila.userId, 20, bora.userId);
    expectError(await ask(dila, await codeOf(bora)), 409, "friend_request_limit");
    await env.DB.prepare("DELETE FROM friendships").run();
    await env.DB.prepare("DELETE FROM users WHERE id LIKE 'zz-%'").run();
  });
});

describe("rooms", () => {
  it("are private: a friend sees the invitation, and the room only once inside", async () => {
    await befriend(ana, bora);
    const room = await open(ana, { name: "Derbi  Akşamı", controlMode: "members" });
    const invited = await invite(ana, room, bora);
    expect(invited.status, invited.text).toBe(201);
    expect(names(invited.body.room.invited)).toEqual(["bora"]);
    expectError(await invite(ana, room, bora), 409, "already_invited");

    expect(names((await roomsOf(ana)).room.invited)).toEqual(["bora"]);

    const waiting = await roomsOf(bora);
    expect(waiting.room).toBeNull();
    // Who invites, not what the room is called or who sits in it.
    expect(waiting.invites).toEqual([{ roomId: room, from: { userId: ana.userId, name: ADMIN.displayName }, at: expect.any(Number) }]);
    expectError(await call("GET", `/rooms/${room}`, { token: bora.token }), 404, "not_found");

    const joined = await join(bora, room);
    expect(joined.status, joined.text).toBe(200);
    expect(joined.body.room).toMatchObject({ name: "Derbi  Akşamı", controlMode: "members", ownerId: ana.userId, channel: null });
    expect(joined.body.room.members.map((m: { name: string; role: string }) => [m.name, m.role])).toEqual([
      [ADMIN.displayName, "owner"],
      ["bora", "member"],
    ]);
    expect(joined.body.room.invited).toBeUndefined();
    const inside = await roomsOf(bora);
    expect(inside.room.id).toBe(room);
    // Who else was asked is the owner's to know.
    expect(inside.room.invited).toBeUndefined();
    expect(inside.invites).toEqual([]);
    expect((await join(bora, room)).status).toBe(200);
  });

  it("answer a stranger exactly like a room that does not exist", async () => {
    const room = await open(ana);
    const unknown = crypto.randomUUID();
    const cookie = (await loginWeb(account("bora").username, account("bora").password)).cookie;
    for (const [method, tail, body] of [
      ["GET", "", undefined],
      ["PATCH", "", { name: "Mine" }],
      ["POST", "/close", undefined],
      ["POST", "/join", undefined],
      ["POST", "/leave", undefined],
      ["POST", "/invites", { userId: can.userId }],
      ["DELETE", `/invites/${can.userId}`, undefined],
      ["DELETE", `/members/${ana.userId}`, undefined],
    ] as const) {
      for (const session of [{ token: bora.token }, { cookie }]) {
        const theirs = await call(method, `/rooms/${room}${tail}`, { ...session, body });
        const nothing = await call(method, `/rooms/${unknown}${tail}`, { ...session, body });
        expectError(theirs, 404, "not_found");
        expect(theirs.text).toBe(nothing.text);
      }
    }
    expect((await roomsOf(ana)).room.name).toBe("Maç gecesi");
  });

  it("take in friends of the owner only", async () => {
    const room = await open(ana);
    const stranger = await invite(ana, room, bora);
    expectError(stranger, 404, "not_found");
    expect(stranger.text).toBe((await invite(ana, room, "nobody")).text);
    await befriend(ana, bora);
    await befriend(bora, can);
    await invite(ana, room, bora);
    await join(bora, room);
    // A member invites nobody, and a friend's friend stays outside.
    expectError(await invite(bora, room, can), 403, "forbidden");
    expectError(await join(can, room), 404, "not_found");
  });

  it("are the owner's to change and close; a member can only leave", async () => {
    await befriend(ana, bora);
    await befriend(ana, can);
    const room = await open(ana);
    for (const guest of [bora, can]) {
      await invite(ana, room, guest);
      await join(guest, room);
    }
    expectError(await call("PATCH", `/rooms/${room}`, { token: bora.token, body: { name: "Mine" } }), 403, "forbidden");
    expectError(await call("POST", `/rooms/${room}/close`, { token: bora.token }), 403, "forbidden");
    expectError(await call("DELETE", `/rooms/${room}/members/${can.userId}`, { token: bora.token }), 403, "forbidden");
    expectError(await call("POST", `/rooms/${room}/leave`, { token: ana.token }), 403, "forbidden");
    expectError(await call("DELETE", `/rooms/${room}/members/${ana.userId}`, { token: ana.token }), 404, "not_found");

    const renamed = await call("PATCH", `/rooms/${room}`, { token: ana.token, body: { name: "Film", controlMode: "members" } });
    expect(renamed.body.room).toMatchObject({ name: "Film", controlMode: "members" });
    expect((await call("POST", `/rooms/${room}/leave`, { token: bora.token })).status).toBe(204);
    expect((await call("DELETE", `/rooms/${room}/members/${can.userId}`, { token: ana.token })).status).toBe(204);
    for (const gone of [bora, can]) {
      expectError(await call("GET", `/rooms/${room}`, { token: gone.token }), 404, "not_found");
      expectError(await join(gone, room), 404, "not_found");
    }

    await invite(ana, room, bora);
    await join(bora, room);
    await invite(ana, room, can);
    expect((await call("POST", `/rooms/${room}/close`, { token: ana.token })).status).toBe(204);
    expectError(await call("GET", `/rooms/${room}`, { token: bora.token }), 409, "room_closed");
    expect((await roomsOf(can)).invites).toEqual([]);
    expect((await roomsOf(ana)).room).toBeNull();
    await open(bora);
  });

  it("hold one room per person and eight seats", async () => {
    const room = await open(ana);
    expectError(await call("POST", "/rooms", { token: ana.token, body: { name: "İkinci" } }), 409, "already_in_room");
    await befriend(ana, bora);
    const second = await open(bora);
    await invite(ana, room, bora);
    expectError(await join(bora, room), 409, "already_in_room");
    await call("POST", `/rooms/${second}/close`, { token: bora.token });
    expect((await join(bora, room)).status).toBe(200);

    const now = Date.now();
    await env.DB.batch(
      Array.from({ length: 6 }, (_, i) => [
        env.DB.prepare("INSERT INTO users (id, username, display_name, role, disabled, created_at) VALUES (?1, ?1, 'x', 'user', 0, 1)").bind(`seat-${i}`),
        env.DB.prepare("INSERT INTO room_members (room_id, user_id, role, joined_at) VALUES (?1, ?2, 'member', ?3)").bind(room, `seat-${i}`, now),
      ]).flat(),
    );
    await befriend(ana, can);
    expectError(await invite(ana, room, can), 409, "room_full");
    await env.DB.prepare("DELETE FROM room_members WHERE user_id LIKE 'seat-%'").run();
    await env.DB.prepare("DELETE FROM users WHERE id LIKE 'seat-%'").run();
  });

  it("end after twelve hours", async () => {
    const clock = useClock();
    await befriend(ana, bora);
    const room = await open(ana);
    await invite(ana, room, bora);
    clock.advance(12 * HOUR + MINUTE);
    expectError(await call("GET", `/rooms/${room}`, { token: ana.token }), 409, "room_closed");
    expectError(await join(bora, room), 404, "not_found");
    expect(await roomsOf(ana)).toEqual({ room: null, invites: [] });
    await open(ana);
  });

  it("end for people who stop being friends", async () => {
    await befriend(ana, bora);
    await befriend(ana, can);
    const room = await open(ana);
    await invite(ana, room, bora);
    await join(bora, room);
    await invite(ana, room, can);
    await call("DELETE", `/friends/${ana.userId}`, { token: bora.token });
    await call("DELETE", `/friends/${can.userId}`, { token: ana.token });
    expectError(await call("GET", `/rooms/${room}`, { token: bora.token }), 404, "not_found");
    expect((await roomsOf(can)).invites).toEqual([]);
    expect((await roomsOf(ana)).room.members).toHaveLength(1);
  });

  it("end with their owner's account", async () => {
    await befriend(bora, can);
    const room = await open(bora);
    await invite(bora, room, can);
    await join(can, room);
    expect((await call("PATCH", `/admin/users/${bora.userId}`, { token: ana.token, body: { disabled: true } })).status).toBe(200);
    expectError(await call("GET", `/rooms/${room}`, { token: can.token }), 409, "room_closed");
    expect((await friendsOf(can)).friends).toEqual([]);
    await call("PATCH", `/admin/users/${bora.userId}`, { token: ana.token, body: { disabled: false } });
    expectError(await call("GET", `/rooms/${room}`, { token: can.token }), 409, "room_closed");
    bora = await loginAndroid(account("bora").username, account("bora").password);
  });

  it("take no address as a name", async () => {
    for (const name of ["http://example.com/live/a/b/1.ts", "example.com:8080/get.php", "www.example.com", "username=a", "10.0.0.1", "Awww... film gecesi", ""]) {
      const answer = await call("POST", "/rooms", { token: ana.token, body: { name } });
      expectError(answer, 400, "validation_failed");
    }
    await open(ana, { name: "St. Pauli – 1.FC Köln 2.0" });
  });

  it("carry nothing about anyone's source", async () => {
    await createSource(ana.token, XTREAM_SOURCE);
    await befriend(ana, bora);
    const room = await open(ana);
    await invite(ana, room, bora);
    const seen = [
      (await call("GET", "/friends", { token: bora.token })).text,
      (await call("GET", "/rooms", { token: bora.token })).text,
      (await join(bora, room)).text,
      (await call("GET", `/rooms/${room}`, { token: bora.token })).text,
    ].join("\n");
    for (const secret of ["example.com", "demo-user", "demo-pass", "Provider", "source", "username"]) expect(seen).not.toContain(secret);
    const { results } = await env.DB.prepare(
      "SELECT m.name AS t, p.name AS c FROM sqlite_schema m, pragma_table_info(m.name) p WHERE m.name IN ('rooms','room_members','room_invites','friendships','friend_codes')",
    ).all<{ t: string; c: string }>();
    expect(results.length).toBeGreaterThan(20);
    expect(results.filter((r) => /url|source|server|password|config|stream|playlist|key/i.test(r.c))).toEqual([]);
  });
});
