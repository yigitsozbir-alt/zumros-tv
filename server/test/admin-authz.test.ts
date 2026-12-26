import { env } from "cloudflare:workers";
import { beforeAll, describe, expect, it } from "vitest";
import { type Signed, USER, call, createSource, expectError, sharedSource, loginWeb, twoAccounts } from "./helpers";

let admin: Signed;
let user: Signed;
let sourceId: string;
let adminSourceId: string;
let sharedId: string;

beforeAll(async () => {
  ({ admin, user } = await twoAccounts());
  sourceId = (await createSource(user.token)).id;
  adminSourceId = (await createSource(admin.token, { name: "Admin's", kind: "m3u", m3u: { url: "https://example.com/admin.m3u" } })).id;
  sharedId = await sharedSource([admin.userId, user.userId], { name: "Old", kind: "m3u", m3u: { url: "https://example.com/old.m3u" } });
});

function adminRoutes(): [string, string, unknown?][] {
  return [
    ["GET", "/admin/dashboard"],
    ["GET", "/admin/users"],
    ["POST", "/admin/users", { username: "third", displayName: "Third", role: "user" }],
    ["PATCH", `/admin/users/${user.userId}`, { role: "admin" }],
    ["POST", `/admin/users/${admin.userId}/invite`],
    ["POST", `/admin/users/${admin.userId}/signin-codes`],
    ["POST", `/admin/users/${admin.userId}/revoke-devices`],
    ["GET", "/admin/devices?includeRevoked=true"],
    ["POST", `/admin/devices/${admin.deviceId}/revoke`],
    ["GET", "/admin/sources"],
    ["POST", `/admin/sources/${sharedId}/owner`, { ownerId: user.userId }],
    ["GET", "/admin/diagnostics"],
    ["GET", "/admin/audit"],
    ["POST", "/admin/pairings", { code: "AAAA-BBBB", userId: user.userId }],
  ];
}

describe("admin routes", () => {
  it("answer 401 without a session", async () => {
    for (const [method, path, body] of adminRoutes()) {
      const result = await call(method, path, { body });
      expectError(result, 401, "unauthorized");
    }
  });

  it("answer 403 to a normal user and change nothing", async () => {
    const before = await env.DB.prepare(
      "SELECT (SELECT COUNT(*) FROM users) AS users, (SELECT COUNT(*) FROM sources) AS sources, (SELECT value FROM meta WHERE key = 'catalog_rev') AS rev",
    ).first();
    for (const [method, path, body] of adminRoutes()) {
      const result = await call(method, path, { token: user.token, body });
      expect({ route: `${method} ${path}`, status: result.status, code: result.body?.error?.code }).toEqual({
        route: `${method} ${path}`,
        status: 403,
        code: "forbidden",
      });
    }
    const after = await env.DB.prepare(
      "SELECT (SELECT COUNT(*) FROM users) AS users, (SELECT COUNT(*) FROM sources) AS sources, (SELECT value FROM meta WHERE key = 'catalog_rev') AS rev",
    ).first();
    expect(after).toEqual(before);
    expect((await call("GET", "/me", { token: user.token })).body.user.role).toBe("user");
    expect((await call("GET", "/me", { token: admin.token })).status).toBe(200);
  });

  it("follow a role change on the very next request", async () => {
    expect((await call("PATCH", `/admin/users/${user.userId}`, { token: admin.token, body: { role: "admin" } })).status).toBe(200);
    expect((await call("GET", "/admin/users", { token: user.token })).status).toBe(200);
    expect((await call("PATCH", `/admin/users/${user.userId}`, { token: admin.token, body: { role: "user" } })).status).toBe(200);
    expectError(await call("GET", "/admin/users", { token: user.token }), 403, "forbidden");
  });

  it("are refused to a promoted-then-demoted panel session", async () => {
    await call("PATCH", `/admin/users/${user.userId}`, { token: admin.token, body: { role: "admin" } });
    const web = await loginWeb(USER.username, USER.password);
    await call("PATCH", `/admin/users/${user.userId}`, { token: admin.token, body: { role: "user" } });
    // Demotion ends the panel sessions outright.
    expectError(await call("GET", "/admin/users", { cookie: web.cookie }), 401, "unauthorized");
    expect((await call("GET", "/me", { token: user.token })).status).toBe(200);
  });
});

describe("a user's private data", () => {
  it("is invisible to other users", async () => {
    await call("PUT", "/me/settings", {
      token: admin.token,
      headers: { "If-None-Match": "*" },
      body: { doc: { schema: 1, lastChannel: null } },
    });
    await call("POST", "/me/history", {
      token: admin.token,
      body: { entries: [{ sourceId: adminSourceId, channelKey: "admin-only", channelName: "Admin channel", startedAt: Date.now(), watchedSeconds: 5 }] },
    });
    expectError(await call("GET", "/me/settings", { token: user.token }), 404, "not_found");
    const history = await call("GET", "/me/history", { token: user.token });
    expect(history.body.entries).toEqual([]);
    const devices = await call("GET", "/me/devices", { token: user.token });
    expect(devices.body.devices.every((d: { userId: string }) => d.userId === user.userId)).toBe(true);
    expectError(await call("POST", `/me/devices/${admin.deviceId}/revoke`, { token: user.token }), 404, "not_found");
  });

  it("history is never shown by the admin routes", async () => {
    await call("POST", "/me/history", {
      token: user.token,
      body: { entries: [{ sourceId, channelKey: "private-key-xyz", channelName: "Private channel xyz", startedAt: Date.now(), watchedSeconds: 5 }] },
    });
    for (const path of ["/admin/dashboard", "/admin/users", "/admin/devices", "/admin/sources", "/admin/diagnostics", "/admin/audit"]) {
      const result = await call("GET", path, { token: admin.token });
      expect(result.text).not.toContain("private-key-xyz");
      expect(result.text).not.toContain("Private channel xyz");
    }
  });
});
