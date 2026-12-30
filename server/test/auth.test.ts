import { env } from "cloudflare:workers";
import { afterEach, beforeAll, describe, expect, it } from "vitest";
import {
  ADMIN,
  DAY,
  HOUR,
  MINUTE,
  ORIGIN,
  type Signed,
  USER,
  authKeyFor,
  call,
  createUser,
  expectError,
  loginAndroid,
  loginWeb,
  passwordSetup,
  setupAdmin,
  useClock,
} from "./helpers";

let admin: Signed;
let userId: string;

beforeAll(async () => {
  await setupAdmin();
  admin = await loginAndroid(ADMIN.username, ADMIN.password);
  userId = await createUser(admin.token);
});

// These tests fail sign-ins on purpose; rate limiting has its own test file.
afterEach(async () => {
  await env.DB.prepare("DELETE FROM rate_limits").run();
});

const device = { name: "Living room TV", platform: "android-tv", appVersion: "0.2.0" };

describe("prelogin", () => {
  it("returns the user's own KDF parameters", async () => {
    const result = await call("POST", "/auth/prelogin", { body: { username: "USER-test" } });
    expect(result.status).toBe(200);
    expect(result.body).toEqual({
      kdf: { algorithm: "PBKDF2-HMAC-SHA256", iterations: 600000, salt: "c2FsdHNhbHRzYWx0c2FsdA==" },
    });
  });

  it("answers an unknown user with the same shape and a stable fake salt", async () => {
    const first = await call("POST", "/auth/prelogin", { body: { username: "nobody-here" } });
    const second = await call("POST", "/auth/prelogin", { body: { username: "nobody-here" } });
    const other = await call("POST", "/auth/prelogin", { body: { username: "someone-else" } });
    expect(first.status).toBe(200);
    expect(Object.keys(first.body)).toEqual(["kdf"]);
    expect(Object.keys(first.body.kdf)).toEqual(["algorithm", "iterations", "salt"]);
    expect(first.body.kdf.algorithm).toBe("PBKDF2-HMAC-SHA256");
    expect(first.body.kdf.iterations).toBe(600000);
    expect(atob(first.body.kdf.salt)).toHaveLength(16);
    expect(second.body).toEqual(first.body);
    expect(other.body.kdf.salt).not.toBe(first.body.kdf.salt);
  });

  it("answers a user without a password like an unknown one", async () => {
    const created = await call("POST", "/admin/users", {
      token: admin.token,
      body: { username: "no-password", displayName: "No Password", role: "user" },
    });
    expect(created.status, created.text).toBe(201);
    const result = await call("POST", "/auth/prelogin", { body: { username: "no-password" } });
    expect(result.body.kdf.iterations).toBe(600000);
  });

  it("validates the username", async () => {
    const result = await call("POST", "/auth/prelogin", { body: { username: "a b" } });
    expectError(result, 400, "validation_failed");
    expect(result.body.error.fields).toEqual({ username: "invalid" });
  });
});

describe("login", () => {
  it("signs in an Android device with a token", async () => {
    const result = await call("POST", "/auth/login", {
      body: { username: USER.username, authKey: await authKeyFor(USER.password), client: "android", device },
    });
    expect(result.status).toBe(200);
    expect(result.body.token).toMatch(/^zt1_[A-Za-z0-9_-]{43}$/);
    expect(result.headers.get("Set-Cookie")).toBeNull();
    expect(result.body.session).toEqual({
      user: {
        id: userId,
        username: USER.username,
        displayName: USER.displayName,
        role: "user",
        disabled: false,
        hasPassword: true,
        createdAt: expect.any(Number),
      },
      device: {
        id: expect.any(String),
        userId,
        name: device.name,
        platform: "android-tv",
        appVersion: "0.2.0",
        createdAt: expect.any(Number),
        lastSeenAt: expect.any(Number),
        revokedAt: null,
        current: true,
      },
      serverTime: expect.any(Number),
    });
    const stored = await env.DB.prepare("SELECT token_hash FROM devices WHERE id = ?1")
      .bind(result.body.session.device.id)
      .first<{ token_hash: string }>();
    expect(stored?.token_hash).toMatch(/^[0-9a-f]{64}$/);
    expect(stored?.token_hash).not.toContain(result.body.token);
  });

  it("signs in the admin panel with a session cookie only", async () => {
    const result = await call("POST", "/auth/login", {
      body: { username: ADMIN.username, authKey: await authKeyFor(ADMIN.password), client: "web", device: { name: "Firefox", platform: "android-tv" } },
    });
    expect(result.status).toBe(200);
    expect(result.body.token).toBeUndefined();
    expect(result.body.session.device.platform).toBe("web");
    const cookie = result.headers.get("Set-Cookie") ?? "";
    expect(cookie).toMatch(/^__Host-zumros_session=zt1_[A-Za-z0-9_-]{43}; Path=\/; HttpOnly; Secure; SameSite=Strict; Max-Age=43200$/);
  });

  it("signs a normal user in from a browser, without any administrator right", async () => {
    const web = await loginWeb(USER.username, USER.password);
    expect((await call("GET", "/me", { cookie: web.cookie })).body.user.role).toBe("user");
    expectError(await call("GET", "/admin/dashboard", { cookie: web.cookie }), 403, "forbidden");
    const wrong = await call("POST", "/auth/login", {
      body: { username: USER.username, authKey: await authKeyFor("wrong"), client: "web", device: { name: "Browser" } },
    });
    expectError(wrong, 401, "invalid_credentials");
  });

  it("answers invalid_credentials for an unknown user or a wrong key, the same way", async () => {
    const unknown = await call("POST", "/auth/login", {
      body: { username: "ghost", authKey: await authKeyFor("x"), client: "android", device },
    });
    const wrong = await call("POST", "/auth/login", {
      body: { username: USER.username, authKey: await authKeyFor("x"), client: "android", device },
    });
    expectError(unknown, 401, "invalid_credentials");
    expectError(wrong, 401, "invalid_credentials");
    expect(unknown.body).toEqual(wrong.body);
  });

  it("validates the request", async () => {
    const result = await call("POST", "/auth/login", {
      body: { username: USER.username, authKey: "c2hvcnQ=", client: "tv", device: { name: "" } },
    });
    expectError(result, 400, "validation_failed");
    expect(result.body.error.fields).toEqual({
      authKey: "invalid",
      client: "invalid",
      "device.name": "required",
      "device.platform": "required",
    });
  });

  it("ignores a role sent by the client", async () => {
    const result = await call("POST", "/auth/login", {
      body: { username: USER.username, authKey: await authKeyFor(USER.password), client: "android", device, role: "admin" },
    });
    expect(result.body.session.user.role).toBe("user");
    expectError(await call("GET", "/admin/users", { token: result.body.token }), 403, "forbidden");
  });

  it("refuses a disabled account only after correct credentials", async () => {
    const extraAdmin = await loginAndroid(ADMIN.username, ADMIN.password);
    expect((await call("PATCH", `/admin/users/${userId}`, { token: extraAdmin.token, body: { disabled: true } })).status).toBe(200);
    const right = await call("POST", "/auth/login", {
      body: { username: USER.username, authKey: await authKeyFor(USER.password), client: "android", device },
    });
    expectError(right, 403, "account_disabled");
    const wrong = await call("POST", "/auth/login", {
      body: { username: USER.username, authKey: await authKeyFor("nope"), client: "android", device },
    });
    expectError(wrong, 401, "invalid_credentials");
    await call("PATCH", `/admin/users/${userId}`, { token: extraAdmin.token, body: { disabled: false } });
  });
});

describe("sessions", () => {
  it("GET /me returns the session; without a token it is 401", async () => {
    const user = await loginAndroid(USER.username, USER.password);
    const me = await call("GET", "/me", { token: user.token });
    expect(me.status).toBe(200);
    expect(me.body.user.username).toBe(USER.username);
    expect(me.body.device.id).toBe(user.deviceId);
    expect(me.body.device.current).toBe(true);
    expectError(await call("GET", "/me"), 401, "unauthorized");
    expectError(await call("GET", "/me", { token: "zt1_" + "A".repeat(43) }), 401, "unauthorized");
    expectError(await call("GET", "/me", { headers: { Authorization: "Basic abc" } }), 401, "unauthorized");
  });

  it("logs out an Android device: its token stops working at once", async () => {
    const user = await loginAndroid(USER.username, USER.password);
    const out = await call("POST", "/auth/logout", { token: user.token });
    expect(out.status).toBe(204);
    expect(out.headers.get("Set-Cookie")).toBeNull();
    expectError(await call("GET", "/me", { token: user.token }), 401, "unauthorized");
    const row = await env.DB.prepare("SELECT revoked_at FROM devices WHERE id = ?1").bind(user.deviceId).first<{ revoked_at: number }>();
    expect(row?.revoked_at).toEqual(expect.any(Number));
  });

  it("logs out the panel and clears the cookie", async () => {
    const web = await loginWeb(ADMIN.username, ADMIN.password);
    expect((await call("GET", "/me", { cookie: web.cookie })).status).toBe(200);
    const out = await call("POST", "/auth/logout", { cookie: web.cookie });
    expect(out.status).toBe(204);
    expect(out.headers.get("Set-Cookie")).toBe(
      "__Host-zumros_session=; Path=/; HttpOnly; Secure; SameSite=Strict; Max-Age=0",
    );
    expectError(await call("GET", "/me", { cookie: web.cookie }), 401, "unauthorized");
  });

  it("expires a panel session 12 hours after sign-in, however active", async () => {
    const clock = useClock();
    const web = await loginWeb(ADMIN.username, ADMIN.password);
    clock.advance(11 * HOUR);
    expect((await call("GET", "/me", { cookie: web.cookie })).status).toBe(200);
    clock.advance(HOUR);
    expectError(await call("GET", "/me", { cookie: web.cookie }), 401, "unauthorized");
  });

  it("expires an Android device after 180 days without use, not while in use", async () => {
    const clock = useClock();
    const idle = await loginAndroid(USER.username, USER.password);
    const active = await loginAndroid(USER.username, USER.password);
    clock.advance(100 * DAY);
    expect((await call("GET", "/me", { token: active.token })).status).toBe(200);
    clock.advance(80 * DAY);
    expectError(await call("GET", "/me", { token: idle.token }), 401, "unauthorized");
    expect((await call("GET", "/me", { token: active.token })).status).toBe(200);
  });

  it("writes last_seen_at at most once per 5 minutes", async () => {
    const clock = useClock();
    const user = await loginAndroid(USER.username, USER.password);
    const lastSeen = async () =>
      (await env.DB.prepare("SELECT last_seen_at FROM devices WHERE id = ?1").bind(user.deviceId).first<{ last_seen_at: number }>())
        ?.last_seen_at;
    const signedInAt = clock.now();
    clock.advance(4 * MINUTE);
    await call("GET", "/me", { token: user.token });
    expect(await lastSeen()).toBe(signedInAt);
    clock.advance(MINUTE);
    const me = await call("GET", "/me", { token: user.token });
    expect(await lastSeen()).toBe(clock.now());
    expect(me.body.device.lastSeenAt).toBe(clock.now());
  });

  it("uses the Bearer token when a cookie is also present", async () => {
    const user = await loginAndroid(USER.username, USER.password);
    const web = await loginWeb(ADMIN.username, ADMIN.password);
    const result = await call("GET", "/me", { token: user.token, cookie: web.cookie });
    expect(result.body.user.username).toBe(USER.username);
    // A Bearer write needs no CSRF header even with the cookie present.
    const write = await call("POST", "/friends/code", { token: user.token, cookie: web.cookie, csrf: false });
    expect(write.status).toBe(201);
  });

  it("accepts a panel token only as the cookie and an Android token only as Bearer", async () => {
    const user = await loginAndroid(USER.username, USER.password);
    const web = await loginWeb(ADMIN.username, ADMIN.password);
    expectError(await call("GET", "/me", { token: web.cookie }), 401, "unauthorized");
    expectError(await call("GET", "/me", { cookie: user.token }), 401, "unauthorized");
  });
});

describe("CSRF protection for the panel", () => {
  it("refuses a cookie-authenticated write without X-Zumros-Csrf", async () => {
    const web = await loginWeb(ADMIN.username, ADMIN.password);
    expectError(await call("POST", "/friends/code", { cookie: web.cookie, csrf: false }), 403, "forbidden");
    expectError(
      await call("POST", "/friends/code", { cookie: web.cookie, csrf: false, headers: { "X-Zumros-Csrf": "0" } }),
      403,
      "forbidden",
    );
    expect((await call("POST", "/friends/code", { cookie: web.cookie })).status).toBe(201);
  });

  it("gives a browser session no code for a longer Android one", async () => {
    const web = await loginWeb(USER.username, USER.password);
    expectError(await call("POST", "/me/signin-codes", { cookie: web.cookie }), 403, "android_only");
  });

  it("refuses a cookie-authenticated write from another origin", async () => {
    const web = await loginWeb(ADMIN.username, ADMIN.password);
    expectError(
      await call("POST", "/friends/code", { cookie: web.cookie, headers: { Origin: "https://evil.example.net" } }),
      403,
      "forbidden",
    );
    expect((await call("POST", "/friends/code", { cookie: web.cookie, headers: { Origin: ORIGIN } })).status).toBe(201);
  });

  it("refuses any write that carries a foreign Origin, signed in or not", async () => {
    const result = await call("POST", "/auth/login", {
      headers: { Origin: "https://evil.example.net" },
      body: { username: ADMIN.username, authKey: await authKeyFor(ADMIN.password), client: "web", device: { name: "x" } },
    });
    expectError(result, 403, "forbidden");
  });

  it("lets cookie-authenticated reads through without the header", async () => {
    const web = await loginWeb(ADMIN.username, ADMIN.password);
    expect((await call("GET", "/admin/users", { cookie: web.cookie })).status).toBe(200);
  });
});

describe("sign-in codes", () => {
  it("signs in a TV with a code from the user's phone, once", async () => {
    const phone = await loginAndroid(USER.username, USER.password);
    const created = await call("POST", "/me/signin-codes", { token: phone.token });
    expect(created.status).toBe(201);
    expect(created.body.code).toMatch(/^[ABCDEFGHJKMNPQRSTVWXYZ23456789]{4}-[ABCDEFGHJKMNPQRSTVWXYZ23456789]{4}$/);
    const typed = ` ${created.body.code.replace("-", "").toLowerCase().slice(0, 4)} ${created.body.code.slice(5).toLowerCase()} `;
    const tv = await call("POST", "/auth/code-login", { body: { code: typed, client: "android", device } });
    expect(tv.status).toBe(200);
    expect(tv.body.token).toMatch(/^zt1_/);
    expect(tv.body.session.user.id).toBe(userId);
    expect(tv.body.session.device.platform).toBe("android-tv");
    const again = await call("POST", "/auth/code-login", { body: { code: created.body.code, client: "android", device } });
    expectError(again, 401, "invalid_credentials");
    const stored = await env.DB.prepare("SELECT hash FROM codes WHERE user_id = ?1").bind(userId).all<{ hash: string }>();
    for (const row of stored.results) expect(row.hash).not.toContain(created.body.code.replace("-", ""));
  });

  it("expires a sign-in code after 10 minutes", async () => {
    const clock = useClock();
    const phone = await loginAndroid(USER.username, USER.password);
    const created = await call("POST", "/me/signin-codes", { token: phone.token });
    expect(created.body.expiresAt).toBe(clock.now() + 10 * MINUTE);
    clock.advance(10 * MINUTE);
    const late = await call("POST", "/auth/code-login", { body: { code: created.body.code, client: "android", device } });
    expectError(late, 401, "invalid_credentials");
  });

  it("accepts admin-made codes for a user, refuses unknown clients and garbage", async () => {
    const created = await call("POST", `/admin/users/${userId}/signin-codes`, { token: admin.token });
    expect(created.status).toBe(201);
    const unknown = await call("POST", "/auth/code-login", { body: { code: created.body.code, client: "desktop", device } });
    expectError(unknown, 400, "validation_failed");
    expect(unknown.body.error.fields).toEqual({ client: "invalid" });
    const garbage = await call("POST", "/auth/code-login", { body: { code: "IIII-0000", client: "android", device } });
    expectError(garbage, 401, "invalid_credentials");
    const ok = await call("POST", "/auth/code-login", { body: { code: created.body.code, client: "android", device } });
    expect(ok.status).toBe(200);
    expect(ok.body.session.user.id).toBe(userId);
  });

  it("an invite code is not a sign-in code", async () => {
    const invite = await call("POST", `/admin/users/${userId}/invite`, { token: admin.token });
    const result = await call("POST", "/auth/code-login", { body: { code: invite.body.invite.code, client: "android", device } });
    expectError(result, 401, "invalid_credentials");
  });
});

describe("invites and password resets", () => {
  it("resets a password with a new invite and revokes all the user's devices", async () => {
    const phone = await loginAndroid(USER.username, USER.password);
    const pending = await call("POST", "/me/signin-codes", { token: phone.token });
    const first = await call("POST", `/admin/users/${userId}/invite`, { token: admin.token });
    const second = await call("POST", `/admin/users/${userId}/invite`, { token: admin.token });
    expect(second.status).toBe(201);
    expect(second.body.invite.expiresAt).toBeGreaterThan(Date.now() + 6 * DAY);

    const replaced = await call("POST", "/auth/accept-invite", {
      body: { code: first.body.invite.code, password: await passwordSetup("another-password") },
    });
    expectError(replaced, 401, "invalid_credentials");

    const accepted = await call("POST", "/auth/accept-invite", {
      body: { code: second.body.invite.code, password: await passwordSetup("another-password") },
    });
    expect(accepted.status).toBe(200);
    expect(accepted.body).toEqual({ username: USER.username });
    expectError(await call("GET", "/me", { token: phone.token }), 401, "unauthorized");
    const oldCode = await call("POST", "/auth/code-login", { body: { code: pending.body.code, client: "android", device } });
    expectError(oldCode, 401, "invalid_credentials");

    const used = await call("POST", "/auth/accept-invite", {
      body: { code: second.body.invite.code, password: await passwordSetup("third-password-x") },
    });
    expectError(used, 401, "invalid_credentials");

    const oldLogin = await call("POST", "/auth/login", {
      body: { username: USER.username, authKey: await authKeyFor(USER.password), client: "android", device },
    });
    expectError(oldLogin, 401, "invalid_credentials");
    await loginAndroid(USER.username, "another-password");

    // Restore the shared password for the other tests.
    const restore = await call("POST", `/admin/users/${userId}/invite`, { token: admin.token });
    await call("POST", "/auth/accept-invite", { body: { code: restore.body.invite.code, password: await passwordSetup(USER.password) } });
  });

  it("expires an invite after 7 days", async () => {
    const clock = useClock();
    const invite = await call("POST", `/admin/users/${userId}/invite`, { token: admin.token });
    clock.advance(7 * DAY);
    const result = await call("POST", "/auth/accept-invite", {
      body: { code: invite.body.invite.code, password: await passwordSetup("late-password-1") },
    });
    expectError(result, 401, "invalid_credentials");
  });

  it("refuses an invite of a disabled user without using it up", async () => {
    const invite = await call("POST", `/admin/users/${userId}/invite`, { token: admin.token });
    await call("PATCH", `/admin/users/${userId}`, { token: admin.token, body: { disabled: true } });
    const body = { code: invite.body.invite.code, password: await passwordSetup(USER.password) };
    expectError(await call("POST", "/auth/accept-invite", { body }), 403, "account_disabled");
    await call("PATCH", `/admin/users/${userId}`, { token: admin.token, body: { disabled: false } });
    expect((await call("POST", "/auth/accept-invite", { body })).status).toBe(200);
  });

  it("validates the new password setup", async () => {
    const result = await call("POST", "/auth/accept-invite", {
      body: { code: "ABCD-EFGH", password: { salt: "AAAA", iterations: 600000 } },
    });
    expectError(result, 400, "validation_failed");
    expect(result.body.error.fields).toEqual({ "password.salt": "invalid", "password.authKey": "required" });
  });
});

describe("password change", () => {
  it("needs the current key, keeps other devices signed in", async () => {
    const phone = await loginAndroid(USER.username, USER.password);
    const tv = await loginAndroid(USER.username, USER.password, "android-tv");
    const wrong = await call("POST", "/me/password", {
      token: phone.token,
      body: { currentAuthKey: await authKeyFor("wrong"), password: await passwordSetup("changed-password") },
    });
    expectError(wrong, 401, "invalid_credentials");

    const salt = btoa("0123456789abcdef");
    const changed = await call("POST", "/me/password", {
      token: phone.token,
      body: { currentAuthKey: await authKeyFor(USER.password), password: await passwordSetup("changed-password", salt) },
    });
    expect(changed.status).toBe(204);
    expect((await call("GET", "/me", { token: tv.token })).status).toBe(200);
    expect((await call("GET", "/me", { token: phone.token })).status).toBe(200);
    const pre = await call("POST", "/auth/prelogin", { body: { username: USER.username } });
    expect(pre.body.kdf.salt).toBe(salt);
    const login = await call("POST", "/auth/login", {
      body: { username: USER.username, authKey: await authKeyFor("changed-password", salt), client: "android", device },
    });
    expect(login.status).toBe(200);

    await call("POST", "/me/password", {
      token: phone.token,
      body: { currentAuthKey: await authKeyFor("changed-password", salt), password: await passwordSetup(USER.password) },
    });
  });
});

describe("own devices", () => {
  it("lists the caller's devices newest first, revoked included, and revokes only its own", async () => {
    const clock = useClock();
    const older = await loginAndroid(USER.username, USER.password, "android-phone", "Old phone");
    clock.advance(1000);
    const newer = await loginAndroid(USER.username, USER.password, "android-tv", "New TV");
    const revoke = await call("POST", `/me/devices/${older.deviceId}/revoke`, { token: newer.token });
    expect(revoke.status).toBe(204);
    expectError(await call("GET", "/me", { token: older.token }), 401, "unauthorized");

    const list = await call("GET", "/me/devices", { token: newer.token });
    expect(list.status).toBe(200);
    const ids = list.body.devices.map((d: { id: string }) => d.id);
    expect(ids.indexOf(newer.deviceId)).toBeLessThan(ids.indexOf(older.deviceId));
    expect(list.body.devices.every((d: { userId: string }) => d.userId === userId)).toBe(true);
    expect(list.body.devices.find((d: { id: string }) => d.id === older.deviceId).revokedAt).toEqual(expect.any(Number));
    expect(list.body.devices.filter((d: { current: boolean }) => d.current).map((d: { id: string }) => d.id)).toEqual([newer.deviceId]);

    expectError(await call("POST", `/me/devices/${admin.deviceId}/revoke`, { token: newer.token }), 404, "not_found");
    expect((await call("GET", "/me", { token: admin.token })).status).toBe(200);

    expect((await call("POST", `/me/devices/${newer.deviceId}/revoke`, { token: newer.token })).status).toBe(204);
    expectError(await call("GET", "/me", { token: newer.token }), 401, "unauthorized");
  });
});
