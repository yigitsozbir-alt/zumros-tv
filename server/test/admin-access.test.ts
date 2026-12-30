import { env } from "cloudflare:workers";
import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import {
  ADMIN,
  type ApiResult,
  type Signed,
  USER,
  call,
  createSource,
  expectError,
  freshIp,
  loginAndroid,
  loginWeb,
  sharedSource,
  twoAccounts,
} from "./helpers";

// The owner's decision of 2026-12-27: the administrator may open any account and its sources,
// nobody else may, and there is no access without an entry in the audit log.

let admin: Signed;
let user: Signed;
let other: Signed;

beforeAll(async () => {
  ({ admin, user } = await twoAccounts());
  const created = await call("POST", "/admin/users", { token: admin.token, body: { username: "third-one", displayName: "Third", role: "user" } });
  const code = (await call("POST", `/admin/users/${created.body.user.id}/signin-codes`, { token: admin.token })).body.code;
  const signedIn = await call("POST", "/auth/code-login", {
    body: { code, client: "android", device: { name: "TV", platform: "android-tv", appVersion: "0.2.0" } },
  });
  other = { token: signedIn.body.token, deviceId: signedIn.body.session.device.id, userId: created.body.user.id };
});

beforeEach(async () => {
  await env.DB.batch(["source_access", "sources", "documents", "events", "rate_limits"].map((t) => env.DB.prepare(`DELETE FROM ${t}`)));
});

const m3u = (name: string, url = `https://example.com/${name}.m3u`) => ({ name, kind: "m3u", m3u: { url } });
const xtream = (name: string) => ({
  name,
  kind: "xtream",
  xtream: { server: "http://panel.example.com:8080", username: "canary-user", password: "canary-pass" },
});

interface AuditRow {
  actor_user_id: string | null;
  action: string;
  target_type: string | null;
  target_id: string | null;
  account_id: string | null;
  detail: string | null;
}
/** What `run` added to the audit log. */
async function audited(run: () => Promise<ApiResult>): Promise<{ result: ApiResult; rows: AuditRow[] }> {
  const last = (await env.DB.prepare("SELECT COALESCE(MAX(id), 0) AS id FROM audit").first<{ id: number }>())?.id ?? 0;
  const result = await run();
  const { results } = await env.DB.prepare(
    "SELECT actor_user_id, action, target_type, target_id, account_id, detail FROM audit WHERE id > ?1 ORDER BY id",
  )
    .bind(last)
    .all<AuditRow>();
  return { result, rows: results };
}

/** Every way the administrator reaches another account's sources, and what it is called in the log. */
function accessRoutes(id: string): { method: string; path: string; body?: unknown; action: string }[] {
  const base = `/admin/users/${user.userId}`;
  return [
    { method: "GET", path: `${base}/sources`, action: "source.view" },
    { method: "GET", path: `${base}/sources/${id}`, action: "source.view" },
    { method: "POST", path: `${base}/sources/${id}/reveal`, action: "source.reveal" },
    { method: "POST", path: `${base}/sources`, body: m3u("added"), action: "source.create" },
    { method: "PATCH", path: `${base}/sources/${id}`, body: { name: "Renamed" }, action: "source.update" },
    // An edit that changes nothing still answers with the source.
    { method: "PATCH", path: `${base}/sources/${id}`, body: {}, action: "source.view" },
    { method: "POST", path: `${base}/sources/${id}/refresh`, action: "source.refresh" },
    { method: "POST", path: `${base}/sources/${id}/test`, action: "source.test" },
    { method: "GET", path: `/admin/diagnostics?userId=${user.userId}`, action: "diagnostics.view" },
    { method: "DELETE", path: `${base}/sources/${id}`, action: "source.delete" },
  ];
}

describe("the administrator in another account", () => {
  it("can list, read, reveal, add, edit, refresh, test and delete its sources, each time with an audit entry", async () => {
    vi.spyOn(globalThis, "fetch").mockImplementation(async () => new Response("#EXTM3U\n#EXTINF:-1,A\nhttps://example.com/a.ts\n"));
    const { id } = await createSource(user.token, m3u("users"));
    for (const { method, path, body, action } of accessRoutes(id)) {
      const { result, rows } = await audited(() => call(method, path, { token: admin.token, body }));
      expect(result.status, `${method} ${path} ${result.text}`).toBeLessThan(300);
      expect(rows, `${method} ${path}`).toHaveLength(1);
      expect(rows[0], `${method} ${path}`).toMatchObject({ actor_user_id: admin.userId, action, account_id: user.userId });
    }
    expect((await call("GET", "/me/sources", { token: user.token })).body.sources.map((s: { name: string }) => s.name)).toEqual(["added"]);
    // Nothing of it reached the administrator's own account.
    expect((await call("GET", "/me/sources", { token: admin.token })).body.sources).toEqual([]);
    expect((await call("GET", "/catalog", { token: admin.token })).body.sources).toEqual([]);
  });

  it("is refused to everyone else, for any account, and leaves no trace", async () => {
    const fetched = vi.spyOn(globalThis, "fetch");
    const { id } = await createSource(user.token, m3u("users"));
    const web = await loginWeb(USER.username, USER.password);
    for (const { method, path, body } of accessRoutes(id)) {
      for (const [who, credentials] of [
        ["another user", { token: other.token }],
        ["the owner", { token: user.token }],
        ["the owner's browser", { cookie: web.cookie }],
      ] as const) {
        const { result, rows } = await audited(() => call(method, path, { ...credentials, body }));
        expect({ who, status: result.status, code: result.body?.error?.code }).toEqual({ who, status: 403, code: "forbidden" });
        expect(result.text).not.toContain("example.com");
        expect(rows).toEqual([]);
      }
      expectError(await call(method, path, { body }), 401, "unauthorized");
    }
    expect(fetched).not.toHaveBeenCalled();
    expect((await call("GET", "/me/sources", { token: user.token })).body.sources).toHaveLength(1);
  });

  it("ends with the role, on the very next request", async () => {
    const { id } = await createSource(other.token, m3u("third"));
    const path = `/admin/users/${other.userId}/sources/${id}/reveal`;
    await call("PATCH", `/admin/users/${user.userId}`, { token: admin.token, body: { role: "admin" } });
    expect((await call("POST", path, { token: user.token })).status).toBe(200);
    await call("PATCH", `/admin/users/${user.userId}`, { token: admin.token, body: { role: "user" } });
    expectError(await call("POST", path, { token: user.token }), 403, "forbidden");
  });

  it("gives out nothing and changes nothing when the access cannot be written down", async () => {
    vi.spyOn(console, "error").mockImplementation(() => {});
    vi.spyOn(globalThis, "fetch").mockImplementation(async () => new Response("#EXTM3U\n"));
    const { id } = await createSource(user.token, xtream("users"));
    const sources = () => env.DB.prepare("SELECT * FROM sources ORDER BY id").all();
    const before = (await sources()).results;
    await env.DB.prepare("CREATE TRIGGER no_audit BEFORE INSERT ON audit BEGIN SELECT RAISE(ABORT, 'audit is full'); END").run();
    try {
      for (const { method, path, body } of accessRoutes(id)) {
        const result = await call(method, path, { token: admin.token, body });
        expectError(result, 500, "internal");
        for (const secret of ["panel.example.com", "canary-user", "canary-pass", id]) expect(result.text, `${method} ${path}`).not.toContain(secret);
      }
    } finally {
      await env.DB.prepare("DROP TRIGGER no_audit").run();
    }
    expect((await sources()).results).toEqual(before);
    // And with the log back, the same request answers.
    expect((await call("GET", `/admin/users/${user.userId}/sources`, { token: admin.token })).status).toBe(200);
  });

  it("answers 404 for an unknown account, and for a source under an account that does not own it", async () => {
    const { id } = await createSource(user.token, m3u("users"));
    const old = await sharedSource([admin.userId, user.userId], m3u("old"));
    for (const path of [
      `/admin/users/${crypto.randomUUID()}/sources`,
      `/admin/users/${other.userId}/sources/${id}`,
      `/admin/users/${user.userId}/sources/${old}`,
      `/admin/users/${user.userId}/sources/${crypto.randomUUID()}`,
      `/admin/diagnostics?userId=${crypto.randomUUID()}`,
    ]) {
      expectError(await call("GET", path, { token: admin.token }), 404, "not_found");
    }
    expectError(await call("POST", `/admin/users/${other.userId}/sources/${id}/reveal`, { token: admin.token }), 404, "not_found");
    expectError(await call("DELETE", `/admin/users/${other.userId}/sources/${id}`, { token: admin.token }), 404, "not_found");
    expect((await call("GET", "/me/sources", { token: user.token })).body.sources).toHaveLength(1);
  });

  it("adds a source for the account it opened, not for itself, and cannot copy one", async () => {
    const path = `/admin/users/${user.userId}/sources`;
    const added = await call("POST", path, { token: admin.token, body: m3u("added") });
    expect(added.status).toBe(201);
    expect(await env.DB.prepare("SELECT owner_id FROM sources WHERE id = ?1").bind(added.body.source.id).first()).toEqual({ owner_id: user.userId });
    expect((await call("GET", "/catalog", { token: user.token })).body.sources).toHaveLength(1);
    // The same provider account goes into no second account, whoever types it.
    expectError(await call("POST", "/me/sources", { token: admin.token, body: m3u("added") }), 409, "source_in_use");
    expectError(await call("POST", `/admin/users/${other.userId}/sources`, { token: admin.token, body: m3u("added") }), 409, "source_in_use");
    const refused = await call("POST", path, { token: admin.token, body: { ...m3u("b"), ownerId: admin.userId } });
    expect(refused.body.error.fields).toEqual({ ownerId: "not_allowed" });
  });
});

describe("a source's stored address and credentials", () => {
  it("are shown only when the administrator asks for that one source, and never written down", async () => {
    const list = `/admin/users/${user.userId}/sources`;
    const one = await createSource(user.token, xtream("Xtream"));
    const two = await createSource(user.token, m3u("List", "https://example.com/list.m3u?token=canary-token"));
    for (const path of [list, `${list}/${one.id}`, `${list}/${two.id}`]) {
      const seen = await call("GET", path, { token: admin.token });
      expect(seen.status).toBe(200);
      for (const secret of ["canary-user", "canary-pass", "canary-token"]) expect(seen.text, path).not.toContain(secret);
    }
    const web = await loginWeb(ADMIN.username, ADMIN.password);
    const shown = await call("POST", `${list}/${one.id}/reveal`, { cookie: web.cookie });
    expect(shown.body).toEqual({ xtream: { server: "http://panel.example.com:8080", username: "canary-user", password: "canary-pass" } });
    expect(shown.headers.get("Cache-Control")).toBe("no-store");
    expect((await call("POST", `${list}/${two.id}/reveal`, { cookie: web.cookie })).body).toEqual({
      m3u: { url: "https://example.com/list.m3u?token=canary-token" },
    });
    // The panel's request header is needed, as for any write: another site cannot trigger it.
    expectError(await call("POST", `${list}/${one.id}/reveal`, { cookie: web.cookie, csrf: false }), 403, "forbidden");

    const log = await call("GET", "/admin/audit?limit=200", { token: admin.token });
    const rows = JSON.stringify((await env.DB.prepare("SELECT * FROM audit").all()).results);
    for (const secret of ["canary-user", "canary-pass", "canary-token", "panel.example.com"]) {
      expect(log.text).not.toContain(secret);
      expect(rows).not.toContain(secret);
    }
    const entry = log.body.entries.find((e: { action: string }) => e.action === "source.reveal");
    expect(entry).toMatchObject({
      actor: { userId: admin.userId },
      targetType: "source",
      account: { userId: user.userId, username: USER.username },
      detail: { name: "List" },
    });
  });

  it("can be asked for 20 times an hour", async () => {
    const { id } = await createSource(user.token, m3u("users"));
    const reveal = () => call("POST", `/admin/users/${user.userId}/sources/${id}/reveal`, { token: admin.token });
    for (let i = 0; i < 20; i++) expect((await reveal()).status).toBe(200);
    const { result, rows } = await audited(reveal);
    expectError(result, 429, "rate_limited");
    expect(rows).toEqual([]);
  });
});

describe("the log of the administrator's accesses", () => {
  it("can be read for one account", async () => {
    await call("GET", `/admin/users/${user.userId}/sources`, { token: admin.token });
    await call("GET", `/admin/users/${other.userId}/sources`, { token: admin.token });
    await call("POST", `/admin/users/${other.userId}/signin-codes`, { token: admin.token });
    const log = await call("GET", `/admin/audit?userId=${other.userId}&limit=3`, { token: admin.token });
    expect(log.status).toBe(200);
    expect(log.body.entries.slice(0, 2).map((e: { action: string }) => e.action)).toEqual(["signin_code.create", "source.view"]);
    for (const entry of log.body.entries) expect(entry.account.userId).toBe(other.userId);
  });

  it("names every step into another account: codes, pairing, password, devices, role", async () => {
    const steps: [string, () => Promise<ApiResult>][] = [
      ["signin_code.create", () => call("POST", `/admin/users/${user.userId}/signin-codes`, { token: admin.token })],
      ["invite.create", () => call("POST", `/admin/users/${user.userId}/invite`, { token: admin.token })],
      ["user.update", () => call("PATCH", `/admin/users/${user.userId}`, { token: admin.token, body: { displayName: "User Renamed" } })],
      [
        "pairing.approve",
        async () => {
          const pairing = await call("POST", "/pairing", {
            body: { secret: btoa("s".repeat(32)), client: "android", device: { name: "TV", platform: "android-tv", appVersion: "0.2.0" } },
          });
          const approved = await call("POST", "/admin/pairings", { token: admin.token, body: { code: pairing.body.pairing.code, userId: user.userId } });
          expect(approved.status, approved.text).toBe(200);
          await call("POST", `/pairing/${pairing.body.pairing.id}/claim`, { body: { secret: btoa("s".repeat(32)) } });
          return approved;
        },
      ],
      [
        "device.revoke",
        async () => {
          const phone = await loginAndroid(USER.username, USER.password);
          return call("POST", `/admin/devices/${phone.deviceId}/revoke`, { token: admin.token });
        },
      ],
    ];
    for (const [action, step] of steps) {
      const { rows } = await audited(step);
      expect(rows.filter((r) => r.action === action), action).toMatchObject([{ actor_user_id: admin.userId, account_id: user.userId }]);
      // What it led to, such as the TV signing in, belongs to the same account's log.
      for (const row of rows.filter((r) => r.action.startsWith("auth.pairing"))) expect(row.account_id).toBe(user.userId);
    }
    // On the administrator's own account they are ordinary entries.
    const { rows } = await audited(() => call("POST", `/admin/users/${admin.userId}/signin-codes`, { token: admin.token }));
    expect(rows).toMatchObject([{ action: "signin_code.create", account_id: null }]);
  });

  it("cannot be pushed out by other entries", async () => {
    await env.DB.prepare("DELETE FROM audit").run();
    await call("GET", `/admin/users/${user.userId}/sources`, { token: admin.token });
    // Far more ordinary entries than the log keeps, then one more that trims it.
    await env.DB.prepare(
      `INSERT INTO audit (at, action) WITH RECURSIVE n (i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 5400) SELECT i, 'auth.login_failed' FROM n`,
    ).run();
    for (let i = 0; i < 60; i++) {
      await call("POST", "/auth/code-login", { body: { code: "AAAA-AAAA", client: "web", device: { name: "x" } }, ip: freshIp() });
    }
    const kept = await env.DB.prepare(
      "SELECT COUNT(*) AS total, SUM(account_id IS NOT NULL) AS accesses FROM audit",
    ).first<{ total: number; accesses: number }>();
    expect(kept?.accesses).toBe(1);
    expect(kept?.total).toBeLessThan(5100);
  });
});

describe("another account's device reports", () => {
  it("name its sources and channels only when the administrator opens that account", async () => {
    const source = await createSource(user.token, m3u("Private name", "https://example.com/private.m3u"));
    const report = { at: Date.now(), kind: "playback_error", sourceId: source.id, channelKey: "private-channel", code: "http_403", detail: "private-detail" };
    expect((await call("POST", "/me/reports", { token: user.token, body: { events: [report] } })).status).toBe(204);
    const all = await call("GET", "/admin/diagnostics", { token: admin.token });
    for (const secret of [source.id, "Private name", "private-channel", "private-detail"]) expect(all.text).not.toContain(secret);
    const opened = await call("GET", `/admin/diagnostics?userId=${user.userId}`, { token: admin.token });
    expect(opened.body.events).toMatchObject([
      { code: "http_403", sourceId: source.id, sourceName: "Private name", channelKey: "private-channel", detail: "private-detail", username: USER.username },
    ]);
    expect((await call("GET", `/admin/diagnostics?userId=${other.userId}`, { token: admin.token })).body.events).toEqual([]);
  });
});

describe("a sign-in code in a browser", () => {
  it("opens the account once, as its own role, and the log says who made the code", async () => {
    const created = await call("POST", `/admin/users/${user.userId}/signin-codes`, { token: admin.token });
    const open = () => call("POST", "/auth/code-login", { body: { code: created.body.code, client: "web", device: { name: "Safari" } } });
    const { result, rows } = await audited(open);
    expect(result.status, result.text).toBe(200);
    expect(result.body.session.user.id).toBe(user.userId);
    expect(result.body).not.toHaveProperty("token");
    const cookie = /__Host-zumros_session=([^;]+); Path=\/; HttpOnly; Secure; SameSite=Strict/.exec(result.headers.get("Set-Cookie") ?? "")?.[1] as string;
    expect((await call("GET", "/me", { cookie })).body.user.role).toBe("user");
    expectError(await call("GET", "/admin/users", { cookie }), 403, "forbidden");
    expectError(await call("GET", "/catalog", { cookie }), 403, "android_only");
    expect(rows).toMatchObject([{ action: "auth.code_login", actor_user_id: user.userId, account_id: user.userId }]);
    expect(JSON.parse(rows[0]?.detail as string)).toEqual({ platform: "web", codeBy: ADMIN.username });
    expectError(await open(), 401, "invalid_credentials");
  });

  it("is an ordinary sign-in when the account made the code itself", async () => {
    const own = await call("POST", "/me/signin-codes", { token: user.token });
    const { result, rows } = await audited(() =>
      call("POST", "/auth/code-login", { body: { code: own.body.code, client: "web", device: { name: "Safari" } } }),
    );
    expect(result.status).toBe(200);
    expect(rows).toMatchObject([{ action: "auth.code_login", account_id: null, detail: JSON.stringify({ platform: "web" }) }]);
  });
});
