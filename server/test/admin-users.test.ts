import { env } from "cloudflare:workers";
import { beforeAll, describe, expect, it } from "vitest";
import {
  ADMIN,
  MINUTE,
  type Signed,
  USER,
  call,
  createSource,
  expectError,
  loginAndroid,
  loginWeb,
  passwordSetup,
  twoAccounts,
  useClock,
  sharedSource,
} from "./helpers";

let admin: Signed;
let user: Signed;

beforeAll(async () => {
  ({ admin, user } = await twoAccounts());
});

async function catalogRevision(): Promise<number> {
  const row = await env.DB.prepare("SELECT value FROM meta WHERE key = 'catalog_rev'").first<{ value: number }>();
  return row?.value ?? 0;
}

describe("users", () => {
  it("lists users with their active device counts", async () => {
    const result = await call("GET", "/admin/users", { token: admin.token });
    expect(result.status).toBe(200);
    expect(result.body.users.map((u: { username: string }) => u.username)).toEqual([ADMIN.username, USER.username]);
    for (const listed of result.body.users) {
      expect(listed).toEqual({
        id: expect.any(String),
        username: expect.any(String),
        displayName: expect.any(String),
        role: expect.stringMatching(/^(admin|user)$/),
        disabled: false,
        hasPassword: true,
        createdAt: expect.any(Number),
        activeDevices: 1,
      });
    }
  });

  it("enforces MAX_USERS", async () => {
    const result = await call("POST", "/admin/users", {
      token: admin.token,
      body: { username: "third-user", displayName: "Third", role: "user" },
      workerEnv: { ...env, MAX_USERS: "2" },
    });
    expectError(result, 409, "user_limit_reached");
    const raised = await call("POST", "/admin/users", {
      token: admin.token,
      body: { username: "third-user", displayName: "Third", role: "user" },
      workerEnv: { ...env, MAX_USERS: "3" },
    });
    expect(raised.status).toBe(201);
    expect(raised.body.user).toMatchObject({ username: "third-user", role: "user", hasPassword: false, disabled: false });
    expect(raised.body.invite).toEqual({ code: expect.stringMatching(/^[A-Z2-9]{4}-[A-Z2-9]{4}$/), expiresAt: expect.any(Number) });
    const taken = await call("POST", "/admin/users", {
      token: admin.token,
      body: { username: "THIRD-USER", displayName: "Again", role: "admin" },
      workerEnv: { ...env, MAX_USERS: "4" },
    });
    expectError(taken, 409, "username_taken");
  });

  it("validates a new user", async () => {
    const result = await call("POST", "/admin/users", {
      token: admin.token,
      body: { username: "x".repeat(33), displayName: "a\u0007b", role: "owner" },
      workerEnv: { ...env, MAX_USERS: "9" },
    });
    expectError(result, 400, "validation_failed");
    expect(result.body.error.fields).toEqual({ username: "too_long", displayName: "invalid", role: "invalid" });
  });

  it("gives a new user no source: not the administrator's, not a shared one", async () => {
    await createSource(admin.token, { name: "Admin's", kind: "m3u", m3u: { url: "https://example.com/admin.m3u" } });
    const shared = await sharedSource([admin.userId], { name: "Old shared", kind: "m3u", m3u: { url: "https://example.com/old.m3u" } });
    const created = await call("POST", "/admin/users", {
      token: admin.token,
      body: { username: "fourth-user", displayName: "Fourth", role: "user" },
      workerEnv: { ...env, MAX_USERS: "9" },
    });
    const listed = await call("GET", "/admin/sources", { token: admin.token });
    expect(listed.body.sources.find((s: { id: string }) => s.id === shared).accessUserIds).toEqual([admin.userId]);
    expect(listed.body.owned.find((o: { userId: string }) => o.userId === created.body.user.id)).toMatchObject({ total: 0 });
  });

  it("does not let an admin disable or demote themselves", async () => {
    expectError(
      await call("PATCH", `/admin/users/${admin.userId}`, { token: admin.token, body: { disabled: true } }),
      409,
      "cannot_modify_self",
    );
    expectError(
      await call("PATCH", `/admin/users/${admin.userId}`, { token: admin.token, body: { role: "user" } }),
      409,
      "cannot_modify_self",
    );
    const renamed = await call("PATCH", `/admin/users/${admin.userId}`, {
      token: admin.token,
      body: { displayName: "Admin Renamed", role: "admin", disabled: false },
    });
    expect(renamed.status).toBe(200);
    expect(renamed.body.user.displayName).toBe("Admin Renamed");
  });

  it("disabling a user revokes all their devices and changes the catalog revision", async () => {
    const tv = await loginAndroid(USER.username, USER.password, "android-tv");
    const before = await catalogRevision();
    const result = await call("PATCH", `/admin/users/${user.userId}`, { token: admin.token, body: { disabled: true } });
    expect(result.status).toBe(200);
    expect(result.body.user.disabled).toBe(true);
    expect(await catalogRevision()).toBeGreaterThan(before);
    expectError(await call("GET", "/catalog", { token: tv.token }), 401, "unauthorized");
    expectError(await call("GET", "/catalog", { token: user.token }), 401, "unauthorized");
    const rows = await env.DB.prepare("SELECT COUNT(*) AS n FROM devices WHERE user_id = ?1 AND revoked_at IS NULL")
      .bind(user.userId)
      .first<{ n: number }>();
    expect(rows?.n).toBe(0);

    await call("PATCH", `/admin/users/${user.userId}`, { token: admin.token, body: { disabled: false } });
    // Re-enabling does not bring revoked devices back.
    expectError(await call("GET", "/catalog", { token: tv.token }), 401, "unauthorized");
    user = await loginAndroid(USER.username, USER.password);
  });

  it("answers 404 for unknown users", async () => {
    const id = crypto.randomUUID();
    expectError(await call("PATCH", `/admin/users/${id}`, { token: admin.token, body: { displayName: "x" } }), 404, "not_found");
    expectError(await call("POST", `/admin/users/${id}/invite`, { token: admin.token }), 404, "not_found");
    expectError(await call("POST", `/admin/users/${id}/signin-codes`, { token: admin.token }), 404, "not_found");
    expectError(await call("POST", `/admin/users/${id}/revoke-devices`, { token: admin.token }), 404, "not_found");
  });

  it("revokes all devices of a user and says how many", async () => {
    await loginAndroid(USER.username, USER.password, "android-tv");
    const result = await call("POST", `/admin/users/${user.userId}/revoke-devices`, { token: admin.token });
    expect(result.status).toBe(200);
    expect(result.body).toEqual({ revoked: 2 });
    expectError(await call("GET", "/me", { token: user.token }), 401, "unauthorized");
    user = await loginAndroid(USER.username, USER.password);
  });

  it("an invite for a user who has a password works as a reset", async () => {
    const invite = await call("POST", `/admin/users/${user.userId}/invite`, { token: admin.token });
    expect(invite.status).toBe(201);
    const accepted = await call("POST", "/auth/accept-invite", {
      body: { code: invite.body.invite.code, password: await passwordSetup(USER.password) },
    });
    expect(accepted.status).toBe(200);
    expectError(await call("GET", "/me", { token: user.token }), 401, "unauthorized");
    user = await loginAndroid(USER.username, USER.password);
  });
});

describe("devices", () => {
  it("lists active devices by recent activity with usernames, revoked ones on request", async () => {
    const clock = useClock();
    const web = await loginWeb(ADMIN.username, ADMIN.password);
    const revoked = await loginAndroid(USER.username, USER.password, "android-tv", "Old TV");
    await call("POST", "/auth/logout", { token: revoked.token });
    clock.advance(10 * MINUTE);
    await call("GET", "/me", { cookie: web.cookie });
    clock.advance(1000);
    await call("GET", "/me", { token: user.token });

    const active = await call("GET", "/admin/devices", { cookie: web.cookie });
    expect(active.status).toBe(200);
    const ids = active.body.devices.map((d: { id: string }) => d.id);
    expect(ids).not.toContain(revoked.deviceId);
    expect(ids.slice(0, 3)).toEqual([user.deviceId, web.deviceId, admin.deviceId]);
    const mine = active.body.devices.find((d: { id: string }) => d.id === web.deviceId);
    expect(mine).toMatchObject({ current: true, username: ADMIN.username, platform: "web" });
    expect(active.body.devices.filter((d: { current: boolean }) => d.current)).toHaveLength(1);

    const all = await call("GET", "/admin/devices?includeRevoked=true", { cookie: web.cookie });
    expect(all.body.devices.map((d: { id: string }) => d.id)).toContain(revoked.deviceId);
    expectError(await call("GET", "/admin/devices?includeRevoked=yes", { cookie: web.cookie }), 400, "validation_failed");
  });

  it("revokes any device, which then gets 401 at once", async () => {
    const tv = await loginAndroid(USER.username, USER.password, "android-tv");
    expect((await call("POST", `/admin/devices/${tv.deviceId}/revoke`, { token: admin.token })).status).toBe(204);
    expectError(await call("GET", "/catalog", { token: tv.token }), 401, "unauthorized");
    // Revoking again keeps the first revocation time.
    const first = await env.DB.prepare("SELECT revoked_at FROM devices WHERE id = ?1").bind(tv.deviceId).first();
    expect((await call("POST", `/admin/devices/${tv.deviceId}/revoke`, { token: admin.token })).status).toBe(204);
    expect(await env.DB.prepare("SELECT revoked_at FROM devices WHERE id = ?1").bind(tv.deviceId).first()).toEqual(first);
    expectError(await call("POST", `/admin/devices/${crypto.randomUUID()}/revoke`, { token: admin.token }), 404, "not_found");
  });
});

describe("dashboard and audit", () => {
  it("summarizes the deployment", async () => {
    await call("POST", "/me/reports", {
      token: user.token,
      body: { events: [{ at: Date.now(), kind: "playback_error", code: "network_timeout", detail: "Timed out" }] },
    });
    const result = await call("GET", "/admin/dashboard", { token: admin.token });
    expect(result.status).toBe(200);
    expect(result.body).toEqual({
      users: { total: expect.any(Number), disabled: 0 },
      devices: { active: expect.any(Number), revoked: expect.any(Number) },
      sources: { enabled: expect.any(Number), disabled: expect.any(Number) },
      lastCatalogChangeAt: expect.any(Number),
      lastDeviceSeenAt: expect.any(Number),
      recentErrors: expect.any(Array),
      recentAudit: expect.any(Array),
      serverTime: expect.any(Number),
    });
    expect(result.body.recentErrors[0]).toMatchObject({
      kind: "playback_error",
      code: "network_timeout",
      deviceId: user.deviceId,
      userId: user.userId,
      username: USER.username,
      deviceName: "Test phone",
    });
    // Free text from someone else's device could be about their source.
    expect(result.body.recentErrors[0]).not.toHaveProperty("detail");
    expect(result.body.recentAudit).toHaveLength(10);
  });

  it("pages the audit log newest first with a before cursor", async () => {
    const first = await call("GET", "/admin/audit?limit=5", { token: admin.token });
    expect(first.status).toBe(200);
    expect(first.body.entries).toHaveLength(5);
    const ids = first.body.entries.map((e: { id: string }) => Number(e.id));
    expect([...ids].sort((a, b) => b - a)).toEqual(ids);
    expect(first.body.nextBefore).toBe(String(ids[4]));
    const second = await call("GET", `/admin/audit?limit=5&before=${first.body.nextBefore}`, { token: admin.token });
    expect(Number(second.body.entries[0].id)).toBeLessThan(ids[4]);
    const entry = first.body.entries[0];
    expect(Object.keys(entry).sort()).toEqual(["account", "action", "actor", "at", "detail", "id", "targetId", "targetType"]);
    const all = await call("GET", "/admin/audit?limit=200", { token: admin.token });
    const actions = new Set(all.body.entries.map((e: { action: string }) => e.action));
    for (const action of ["setup.complete", "auth.login", "user.create", "invite.create", "invite.accept", "user.update", "device.revoke"]) {
      expect(actions).toContain(action);
    }
    const login = all.body.entries.find((e: { action: string }) => e.action === "auth.login");
    expect(login.actor).toEqual({ userId: expect.any(String), username: expect.any(String), deviceId: expect.any(String) });
    expectError(await call("GET", "/admin/audit?limit=0", { token: admin.token }), 400, "validation_failed");
    expectError(await call("GET", "/admin/audit?before=abc", { token: admin.token }), 400, "validation_failed");
  });
});
