import { env } from "cloudflare:workers";
import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import {
  type Signed,
  USER,
  XTREAM_SOURCE,
  call,
  createSource,
  expectError,
  loginAndroid,
  loginWeb,
  sharedSource,
  twoAccounts,
} from "./helpers";

let admin: Signed;
let user: Signed;

beforeAll(async () => {
  ({ admin, user } = await twoAccounts());
});

beforeEach(async () => {
  await env.DB.batch(["source_access", "sources", "documents", "history", "events", "rate_limits"].map((t) => env.DB.prepare(`DELETE FROM ${t}`)));
});

const m3u = (name: string, url = `https://example.com/${name}.m3u`) => ({ name, kind: "m3u", m3u: { url } });
const xtream = (server: string, username = "acc", password = "pw") => ({ name: "X", kind: "xtream", xtream: { server, username, password } });
const namesFor = async (token: string) => {
  const result = await call("GET", "/catalog", { token });
  expect(result.status).toBe(200);
  return result.body.sources.map((s: { name: string }) => s.name).sort();
};
/** The access list: all an older version of the Worker goes by, should it ever run again. */
const accessRows = async () =>
  (await env.DB.prepare("SELECT source_id, user_id FROM source_access").all<{ source_id: string; user_id: string }>()).results;
const row = (id: string) => env.DB.prepare("SELECT * FROM sources WHERE id = ?1").bind(id).first<Record<string, unknown>>();

describe("one owner per source", () => {
  it("answers another account's source exactly like an unknown id, on every route, for both roles", async () => {
    const fetched = vi.spyOn(globalThis, "fetch");
    const unknown = crypto.randomUUID();
    for (const [owner, other] of [
      [user, admin],
      [admin, user],
    ] as const) {
      const id = (await createSource(owner.token, m3u(`own-${owner.userId}`))).id;
      const before = await row(id);
      for (const [method, tail, body] of [
        ["GET", "", undefined],
        ["PATCH", "", { name: "Taken" }],
        ["PATCH", "", { m3u: { url: "https://example.com/hijack.m3u" } }],
        ["DELETE", "", undefined],
        ["POST", "/refresh", undefined],
        ["POST", "/test", undefined],
      ] as const) {
        const theirs = await call(method, `/me/sources/${id}${tail}`, { token: other.token, body });
        const nothing = await call(method, `/me/sources/${unknown}${tail}`, { token: other.token, body });
        // 404 and never 401: the app deletes the account's data on a 401.
        expectError(theirs, 404, "not_found");
        expect(theirs.text).toBe(nothing.text);
      }
      expectError(await call("GET", `/me/lineups/${id}`, { token: other.token }), 404, "not_found");
      expect(await row(id)).toEqual(before);
    }
    expect(fetched).not.toHaveBeenCalled();
  });

  it("puts only an account's own sources in its catalog and list, the administrator's too", async () => {
    await createSource(user.token, m3u("users"));
    await createSource(admin.token, m3u("admins"));
    expect(await namesFor(user.token)).toEqual(["users"]);
    expect(await namesFor(admin.token)).toEqual(["admins"]);
    for (const [token, name] of [
      [user.token, "users"],
      [admin.token, "admins"],
    ] as const) {
      const list = await call("GET", "/me/sources", { token });
      expect(list.body).toMatchObject({ sources: [{ name }], shared: [] });
      expect(list.body.sources).toHaveLength(1);
    }
  });

  it("takes the owner from the session: a body that names one is refused", async () => {
    for (const extra of [{ ownerId: admin.userId }, { ownerId: user.userId }, { accessUserIds: [admin.userId] }]) {
      const key = Object.keys(extra)[0] as string;
      const created = await call("POST", "/me/sources", { token: user.token, body: { ...m3u("a"), ...extra } });
      expect(created.body.error.fields).toEqual({ [key]: "not_allowed" });
      const own = await createSource(user.token, m3u("b"));
      const patched = await call("PATCH", `/me/sources/${own.id}`, { token: user.token, body: extra });
      expect(patched.body.error.fields).toEqual({ [key]: "not_allowed" });
      expect((await row(own.id))?.owner_id).toBe(user.userId);
    }
  });

  it("gives a browser the source list but never the catalog with its addresses", async () => {
    await createSource(user.token, m3u("users"));
    const web = await loginWeb(USER.username, USER.password);
    expect((await call("GET", "/me/sources", { cookie: web.cookie })).body.sources).toHaveLength(1);
    expectError(await call("GET", "/catalog", { cookie: web.cookie }), 403, "android_only");
  });

  it("keeps its owner, and nobody else, in the access list an older version would go by", async () => {
    const mine = await createSource(admin.token, m3u("admins"));
    const theirs = await createSource(user.token, m3u("users"));
    expect(await accessRows()).toHaveLength(2);
    expect(await accessRows()).toEqual(
      expect.arrayContaining([
        { source_id: mine.id, user_id: admin.userId },
        { source_id: theirs.id, user_id: user.userId },
      ]),
    );
    expect((await call("GET", "/me/sources", { token: user.token })).body.shared).toEqual([]);
    expect((await call("DELETE", `/me/sources/${theirs.id}`, { token: user.token })).status).toBe(204);
    expect(await accessRows()).toEqual([{ source_id: mine.id, user_id: admin.userId }]);
  });

  it("limits an account to 10 sources without touching the other account", async () => {
    for (let i = 0; i < 10; i++) await createSource(user.token, m3u(`s${i}`));
    expectError(await call("POST", "/me/sources", { token: user.token, body: m3u("s10") }), 409, "source_limit_reached");
    expect((await createSource(admin.token, m3u("a0"))).name).toBe("a0");
  });
});

describe("one account per provider account", () => {
  it("refuses the same provider account in a second account, however it is written", async () => {
    const own = await createSource(user.token, xtream("http://example.com:8080/panel"));
    for (const copy of [
      xtream("http://example.com:8080/panel"),
      xtream("https://EXAMPLE.com:8080/panel/"),
      xtream("http://example.com.:8080/panel"),
      m3u("copy", "http://example.com:8080/panel/get.php?username=acc&password=pw&type=m3u_plus&output=ts"),
    ]) {
      const refused = await call("POST", "/me/sources", { token: admin.token, body: copy });
      expectError(refused, 409, "source_in_use");
      expect(refused.text).not.toContain("example.com");
    }
    expect((await call("POST", "/me/sources", { token: admin.token, body: xtream("http://example.com:8080/panel", "acc", "other") })).status).toBe(201);
    // Free again once its owner deletes it.
    expect((await call("DELETE", `/me/sources/${own.id}`, { token: user.token })).status).toBe(204);
    expect((await call("POST", "/me/sources", { token: admin.token, body: xtream("http://example.com:8080/panel") })).status).toBe(201);
  });

  it("refuses an edit that turns a source into another account's", async () => {
    await createSource(user.token, m3u("list", "https://example.com/list.m3u?b=2&a=1"));
    const mine = await createSource(admin.token, m3u("mine"));
    const before = await row(mine.id);
    const patched = await call("PATCH", `/me/sources/${mine.id}`, {
      token: admin.token,
      body: { m3u: { url: "http://example.com/list.m3u?a=1&b=2" } },
    });
    expectError(patched, 409, "source_in_use");
    expect(await row(mine.id)).toEqual(before);
  });

  it("lets only one of two simultaneous requests have it", async () => {
    const results = await Promise.all([user, admin].map(({ token }) => call("POST", "/me/sources", { token, body: XTREAM_SOURCE })));
    expect(results.map((r) => r.status).sort()).toEqual([201, 409]);
    expect(await env.DB.prepare("SELECT COUNT(*) AS n FROM sources").first()).toEqual({ n: 1 });
  });

  it("keeps every edit it accepted when several arrive at once", async () => {
    for (let round = 0; round < 5; round++) {
      const own = await createSource(user.token, xtream(`http://example.com:8080/round-${round}`));
      const edits = [
        { xtream: { username: "acc", password: "new-password" } },
        { name: "New name" },
        { xtream: { username: "new-account" } },
        { position: 7 },
      ];
      const answers = await Promise.all(edits.map((body) => call("PATCH", `/me/sources/${own.id}`, { token: user.token, body })));
      const [password, name, account, position] = answers.map((a) => a.status);
      expect([name, position]).toEqual([200, 200]);
      // Two edits of the address or the account cannot both start from the same one.
      for (const status of [password, account]) expect([200, 409]).toContain(status);
      expect([password, account]).toContain(200);
      const stored = (await call("GET", "/catalog", { token: user.token })).body.sources.find((s: { id: string }) => s.id === own.id);
      expect(stored.name).toBe("New name");
      expect((await row(own.id))?.position).toBe(7);
      if (password === 200) expect(stored.xtream.password).toBe("new-password");
      if (account === 200) expect(stored.xtream.username).toBe("new-account");
      if (password !== 200) expect(stored.xtream.password).toBe("pw");
      if (account !== 200) expect(stored.xtream.username).toBe("acc");
    }
  });

  it("adds, changes and hands over a source completely or not at all", async () => {
    const id = await sharedSource([user.userId], { ...m3u("Old"), name: "Old" });
    const own = await createSource(user.token, m3u("mine"));
    const before = [await row(id), await row(own.id), await accessRows()];
    await env.DB.prepare("CREATE TRIGGER audit_away BEFORE INSERT ON audit BEGIN SELECT RAISE(ABORT, 'away'); END").run();
    try {
      const { token } = user;
      expect((await call("POST", "/me/sources", { token, body: m3u("new") })).status).toBe(500);
      expect((await call("PATCH", `/me/sources/${own.id}`, { token, body: { name: "Renamed" } })).status).toBe(500);
      expect((await call("POST", `/admin/sources/${id}/owner`, { token: admin.token, body: { ownerId: user.userId } })).status).toBe(500);
    } finally {
      await env.DB.prepare("DROP TRIGGER audit_away").run();
    }
    expect([await row(id), await row(own.id), await accessRows()]).toEqual(before);
    expect(await env.DB.prepare("SELECT COUNT(*) AS n FROM sources").first()).toEqual({ n: 2 });
  });

  it("changes nothing for anyone when it refuses: no audit entry, no new catalog", async () => {
    await createSource(user.token, XTREAM_SOURCE);
    const mine = await createSource(admin.token, m3u("mine"));
    const old = await sharedSource([admin.userId, user.userId], { ...m3u("Old"), name: "Old" });
    await sharedSource([user.userId], { ...m3u("Waiting"), name: "Waiting" });
    const state = () =>
      env.DB.prepare("SELECT (SELECT COUNT(*) FROM audit) AS audit, (SELECT value FROM meta WHERE key = 'catalog_rev') AS catalog").first();
    await call("PATCH", `/me/sources/${mine.id}`, { token: admin.token, body: { enabled: false } });
    const before = await state();
    expectError(await call("POST", "/me/sources", { token: admin.token, body: XTREAM_SOURCE }), 409, "source_in_use");
    expectError(await call("PATCH", `/me/sources/${mine.id}`, { token: admin.token, body: m3u("Waiting") }), 409, "source_in_use");
    expectError(await call("POST", `/admin/sources/${old}/owner`, { token: admin.token, body: { ownerId: user.userId } }), 409, "own_source_missing");
    expect(await state()).toEqual(before);
  });

  it("stores a fingerprint that no answer contains", async () => {
    const own = await createSource(user.token, XTREAM_SOURCE);
    const fingerprint = (await row(own.id))?.cred_fp as string;
    expect(fingerprint).toMatch(/^[0-9a-f]{64}$/);
    for (const [path, token] of [
      ["/me/sources", user.token],
      [`/me/sources/${own.id}`, user.token],
      ["/catalog", user.token],
      ["/admin/sources", admin.token],
      ["/admin/audit", admin.token],
    ] as const) {
      expect((await call("GET", path, { token })).text, path).not.toContain(fingerprint);
    }
  });
});

describe("a source from before ownership", () => {
  const old = xtream("http://example.com:8080/old");
  const assign = (id: string, ownerId: string, token = admin.token) => call("POST", `/admin/sources/${id}/owner`, { token, body: { ownerId } });

  it("keeps working for the accounts that used it, and can be neither changed nor copied", async () => {
    const id = await sharedSource([admin.userId, user.userId], { ...old, name: "Old" });
    expect(await namesFor(user.token)).toEqual(["Old"]);
    expect(await namesFor(admin.token)).toEqual(["Old"]);
    expect((await call("GET", "/me/sources", { token: user.token })).body).toEqual({ sources: [], shared: [{ id, name: "Old", enabled: true }] });
    const lineup = { token: user.token, headers: { "If-None-Match": "*" }, body: { doc: { schema: 1 } } };
    expect((await call("PUT", `/me/lineups/${id}`, lineup)).status).toBe(200);
    for (const { token } of [admin, user]) {
      expectError(await call("PATCH", `/me/sources/${id}`, { token, body: { enabled: false } }), 404, "not_found");
      expectError(await call("DELETE", `/me/sources/${id}`, { token }), 404, "not_found");
      expectError(await call("POST", "/me/sources", { token, body: old }), 409, "source_in_use");
    }
    for (const [method, path, body] of [
      ["POST", "/admin/sources", { ...m3u("shared"), accessUserIds: [user.userId] }],
      ["PATCH", `/admin/sources/${id}`, { enabled: false }],
      ["DELETE", `/admin/sources/${id}`, undefined],
      ["PUT", `/admin/sources/${id}/access`, { userIds: [admin.userId] }],
      ["POST", `/admin/sources/${id}/test`, undefined],
    ] as const) {
      expect((await call(method, path, { token: admin.token, body })).status, `${method} ${path}`).toBe(404);
    }
    expect(await namesFor(user.token)).toEqual(["Old"]);
  });

  it("is given to one account only once the other has its own working source", async () => {
    const id = await sharedSource([admin.userId, user.userId], { ...old, name: "Old" });
    const early = await assign(id, user.userId);
    expectError(early, 409, "own_source_missing");
    expect(early.body.userIds).toEqual([admin.userId]);
    const own = await createSource(admin.token, { ...m3u("admins"), enabled: false });
    expectError(await assign(id, user.userId), 409, "own_source_missing");
    expect(await namesFor(admin.token)).toEqual(["Old"]);
    expect((await row(id))?.owner_id).toBeNull();

    await call("PATCH", `/me/sources/${own.id}`, { token: admin.token, body: { enabled: true } });
    const moved = await assign(id, user.userId);
    expect(moved.status).toBe(200);
    expect(moved.body).toEqual({ moved: 1 });
    expect(await namesFor(user.token)).toEqual(["Old"]);
    expect(await namesFor(admin.token)).toEqual(["admins"]);
    expect(await accessRows()).toHaveLength(2);
    expect(await accessRows()).toEqual(
      expect.arrayContaining([
        { source_id: id, user_id: user.userId },
        { source_id: own.id, user_id: admin.userId },
      ]),
    );
    expectError(await call("GET", `/me/sources/${id}`, { token: admin.token }), 404, "not_found");
    expect((await call("GET", `/me/sources/${id}`, { token: user.token })).body.source.name).toBe("Old");
    // It has an owner now: it cannot be moved on.
    expectError(await assign(id, admin.userId), 404, "not_found");
    const listed = await call("GET", "/admin/sources", { token: admin.token });
    expect(listed.body.sources).toEqual([]);
    expect(listed.body.owned).toEqual([
      { userId: admin.userId, total: 1, enabled: 1 },
      { userId: user.userId, total: 1, enabled: 1 },
    ]);
    expect(listed.text).not.toContain("Old");
  });

  it("is given only to an enabled account that already used it, and only by the administrator", async () => {
    const id = await sharedSource([admin.userId], { ...old, name: "Old" });
    expect((await assign(id, user.userId)).body.error.fields).toEqual({ ownerId: "invalid" });
    expect((await assign(id, crypto.randomUUID())).body.error.fields).toEqual({ ownerId: "invalid" });
    expect((await call("POST", `/admin/sources/${id}/owner`, { token: admin.token, body: {} })).body.error.fields).toEqual({ ownerId: "required" });
    expectError(await assign(id, user.userId, user.token), 403, "forbidden");
    expectError(await assign(crypto.randomUUID(), admin.userId), 404, "not_found");
    expect((await assign(id, admin.userId)).status).toBe(200);
  });

  it("goes to the administrator, and to nobody else, when no account used it", async () => {
    const id = await sharedSource([], { ...old, name: "Old" });
    expect((await assign(id, user.userId)).body.error.fields).toEqual({ ownerId: "invalid" });
    expect((await assign(id, admin.userId)).body).toEqual({ moved: 1 });
    expect(await namesFor(admin.token)).toEqual(["Old"]);
    expect((await call("DELETE", `/me/sources/${id}`, { token: admin.token })).status).toBe(204);
    // A copy that somebody does use is not up for taking.
    const used = await sharedSource([user.userId], { ...old, name: "Used" });
    const unused = await sharedSource([], { ...old, name: "Unused" });
    expect((await assign(unused, admin.userId)).body.error.fields).toEqual({ ownerId: "invalid" });
    expect((await assign(used, user.userId)).body).toEqual({ moved: 2 });
  });

  it("does not count a source of the same provider account as somebody's own", async () => {
    // Two rows of one provider account from before ownership move together.
    const id = await sharedSource([admin.userId, user.userId], { ...old, name: "Old 1" });
    await sharedSource([admin.userId, user.userId], { ...old, name: "Old 2" });
    expectError(await assign(id, user.userId), 409, "own_source_missing");
    await createSource(admin.token, m3u("admins"));
    expect((await assign(id, user.userId)).body).toEqual({ moved: 2 });
    expect(await namesFor(user.token)).toEqual(["Old 1", "Old 2"]);
    expect(await namesFor(admin.token)).toEqual(["admins"]);
  });
});

describe("what others learn", () => {
  it("drops history and reports about a source the caller cannot use", async () => {
    const theirs = (await createSource(admin.token, m3u("admins"))).id;
    const mine = (await createSource(user.token, m3u("users"))).id;
    const at = Date.now();
    const entry = (sourceId: string) => ({ sourceId, channelKey: "k", channelName: "n", startedAt: at, watchedSeconds: 1 });
    const event = (sourceId?: string) => ({ at, kind: "playlist_error", ...(sourceId === undefined ? {} : { sourceId }) });
    expect((await call("POST", "/me/history", { token: user.token, body: { entries: [entry(theirs), entry(mine)] } })).status).toBe(204);
    expect((await call("POST", "/me/history", { token: user.token, body: { entries: [entry(theirs)] } })).status).toBe(204);
    expect((await call("POST", "/me/reports", { token: user.token, body: { events: [event(theirs), event(mine), event()] } })).status).toBe(204);
    const stored = async (table: string) =>
      (await env.DB.prepare(`SELECT source_id FROM ${table} ORDER BY source_id`).all<{ source_id: string | null }>()).results.map((r) => r.source_id);
    expect(await stored("history")).toEqual([mine]);
    expect(await stored("events")).toEqual([null, mine]);
    expect((await call("GET", `/me/sources/${theirs}`, { token: admin.token })).body.source.health).toBeNull();
  });

  it("keeps other people's sources out of the administrator's general pages", async () => {
    const source = await createSource(user.token, m3u("Private name", "https://example.com/users.m3u"));
    await call("PATCH", `/me/sources/${source.id}`, { token: user.token, body: { name: "Private name 2" } });
    const report = { at: Date.now(), kind: "playback_error", sourceId: source.id, channelKey: "private-channel", code: "http_403" };
    const loaded = { ...report, kind: "playlist_loaded", detail: "private-detail", stats: { channels: 98765, categories: 1, skipped: 0, truncated: false } };
    expect((await call("POST", "/me/reports", { token: user.token, body: { events: [loaded, report] } })).status).toBe(204);
    const phone = await loginAndroid(USER.username, USER.password);
    // Opening the account itself is another matter, and is written down (admin-access.test.ts).
    for (const path of ["/admin/sources", "/admin/dashboard", "/admin/diagnostics", "/admin/audit?limit=200", "/admin/users", "/admin/devices"]) {
      const seen = await call("GET", path, { token: admin.token });
      expect(seen.status, path).toBe(200);
      // The audit log says which source an entry is about by its id, and nothing more of it.
      const secrets = ["Private name", "private-channel", "private-detail", "98765", "users.m3u", "example.com"];
      if (!/audit|dashboard/.test(path)) secrets.push(source.id);
      for (const secret of secrets) expect(seen.text, `${path} ${secret}`).not.toContain(secret);
    }
    expect((await call("GET", "/admin/diagnostics", { token: admin.token })).body.events[0]).toMatchObject({ code: "http_403", username: USER.username });
    // Asking for that source by its id does not reveal that it has events either.
    expect((await call("GET", `/admin/diagnostics?sourceId=${source.id}`, { token: admin.token })).body.events).toEqual([]);
    expect(phone.userId).toBe(user.userId);
  });
});
