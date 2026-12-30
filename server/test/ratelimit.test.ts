import { env } from "cloudflare:workers";
import { afterEach, beforeAll, describe, expect, it, vi } from "vitest";
import {
  ADMIN,
  BOOTSTRAP_TOKEN,
  HOUR,
  MINUTE,
  type Signed,
  USER,
  authKeyFor,
  call,
  createSource,
  createUser,
  expectError,
  loginAndroid,
  passwordSetup,
  setupAdmin,
  useClock,
} from "./helpers";
import { RULES, consume } from "../src/ratelimit";

/** A clock at the start of an hour, so every fixed window starts with the test. */
function alignedClock() {
  return useClock(Math.ceil(Date.now() / HOUR) * HOUR + HOUR);
}

function expectLimited(result: { status: number; headers: Headers; body: any }, maxSeconds: number): void {
  expectError(result as never, 429, "rate_limited");
  const retryAfter = Number(result.headers.get("Retry-After"));
  expect(retryAfter).toBeGreaterThan(0);
  expect(retryAfter).toBeLessThanOrEqual(maxSeconds);
}

afterEach(async () => {
  await env.DB.prepare("DELETE FROM rate_limits").run();
});

describe("first-run setup", () => {
  it("allows 5 attempts per hour per IP", async () => {
    const clock = alignedClock();
    const ip = "192.0.2.10";
    const body = { bootstrapToken: "wrong-token", username: ADMIN.username, displayName: "A", password: await passwordSetup("x") };
    for (let i = 0; i < 5; i++) expectError(await call("POST", "/setup", { ip, body }), 401, "invalid_credentials");
    expectLimited(await call("POST", "/setup", { ip, body }), 3600);
    expectError(await call("POST", "/setup", { ip: "192.0.2.11", body }), 401, "invalid_credentials");
    clock.advance(HOUR);
    expectError(await call("POST", "/setup", { ip, body }), 401, "invalid_credentials");
  });
});

describe("with accounts", () => {
  let admin: Signed;
  let userId: string;

  beforeAll(async () => {
    await setupAdmin();
    admin = await loginAndroid(ADMIN.username, ADMIN.password);
    userId = await createUser(admin.token);
    expect(BOOTSTRAP_TOKEN.length).toBeGreaterThanOrEqual(32);
  });

  const device = { name: "Phone", platform: "android-phone" };
  const login = async (ip: string, username: string, password: string) =>
    call("POST", "/auth/login", { ip, body: { username, authKey: await authKeyFor(password), client: "android", device } });

  it("prelogin: 30 per 15 minutes per IP", async () => {
    const clock = alignedClock();
    const ip = "192.0.2.20";
    for (let i = 0; i < 30; i++) expect((await call("POST", "/auth/prelogin", { ip, body: { username: `name-${i}` } })).status).toBe(200);
    expectLimited(await call("POST", "/auth/prelogin", { ip, body: { username: "one-more" } }), 900);
    clock.advance(15 * MINUTE);
    expect((await call("POST", "/auth/prelogin", { ip, body: { username: "one-more" } })).status).toBe(200);
  });

  it("login: 10 failures per 15 minutes per IP, then 429 even for the right key", async () => {
    const clock = alignedClock();
    const ip = "192.0.2.30";
    for (let i = 0; i < 10; i++) expectError(await login(ip, `ghost-${i}`, "nope"), 401, "invalid_credentials");
    expectLimited(await login(ip, USER.username, USER.password), 900);
    expect((await login("192.0.2.31", USER.username, USER.password)).status).toBe(200);
    clock.advance(15 * MINUTE);
    expect((await login(ip, USER.username, USER.password)).status).toBe(200);
  });

  it("login: 5 failures per 15 minutes per username, from any IP", async () => {
    const clock = alignedClock();
    for (let i = 0; i < 5; i++) expectError(await login(`192.0.2.${40 + i}`, USER.username, "nope"), 401, "invalid_credentials");
    expectLimited(await login("192.0.2.50", USER.username, USER.password), 900);
    expect((await login("192.0.2.50", ADMIN.username, ADMIN.password)).status).toBe(200);
    clock.advance(15 * MINUTE);
    expect((await login("192.0.2.50", USER.username, USER.password)).status).toBe(200);
  });

  it("login: successful sign-ins are not counted", async () => {
    alignedClock();
    for (let i = 0; i < 12; i++) expect((await login("192.0.2.60", USER.username, USER.password)).status).toBe(200);
  });

  it("a wrong current password counts as a login failure", async () => {
    const clock = alignedClock();
    const phone = await loginAndroid(USER.username, USER.password);
    for (let i = 0; i < 5; i++) {
      const wrong = await call("POST", "/me/password", {
        ip: `192.0.2.${70 + i}`,
        token: phone.token,
        body: { currentAuthKey: await authKeyFor("nope"), password: await passwordSetup("new-password-1") },
      });
      expectError(wrong, 401, "invalid_credentials");
    }
    expectLimited(await login("192.0.2.80", USER.username, USER.password), 900);
    clock.advance(15 * MINUTE);
    expect((await login("192.0.2.80", USER.username, USER.password)).status).toBe(200);
  });

  it("code login: 10 attempts per 15 minutes per IP", async () => {
    const clock = alignedClock();
    const ip = "192.0.2.90";
    const body = { code: "AAAA-AAAA", client: "android", device };
    for (let i = 0; i < 10; i++) expectError(await call("POST", "/auth/code-login", { ip, body }), 401, "invalid_credentials");
    const code = (await call("POST", `/admin/users/${userId}/signin-codes`, { token: admin.token })).body.code;
    expectLimited(await call("POST", "/auth/code-login", { ip, body: { ...body, code } }), 900);
    clock.advance(15 * MINUTE);
    const late = await call("POST", `/admin/users/${userId}/signin-codes`, { token: admin.token });
    expect((await call("POST", "/auth/code-login", { ip, body: { ...body, code: late.body.code } })).status).toBe(200);
  });

  it("accept invite: 10 per 15 minutes per IP", async () => {
    const clock = alignedClock();
    const ip = "192.0.2.100";
    const body = { code: "AAAA-AAAA", password: await passwordSetup(USER.password) };
    for (let i = 0; i < 10; i++) expectError(await call("POST", "/auth/accept-invite", { ip, body }), 401, "invalid_credentials");
    expectLimited(await call("POST", "/auth/accept-invite", { ip, body }), 900);
    clock.advance(15 * MINUTE);
    expectError(await call("POST", "/auth/accept-invite", { ip, body }), 401, "invalid_credentials");
  });

  it("source test: 10 per 10 minutes per account", async () => {
    const clock = alignedClock();
    vi.spyOn(globalThis, "fetch").mockImplementation(async () => new Response("#EXTM3U\n"));
    const source = await createSource(admin.token);
    for (let i = 0; i < 10; i++) {
      expect((await call("POST", `/me/sources/${source.id}/test`, { token: admin.token })).status).toBe(200);
    }
    const otherDevice = await loginAndroid(ADMIN.username, ADMIN.password);
    expectLimited(await call("POST", `/me/sources/${source.id}/test`, { token: otherDevice.token }), 600);
    clock.advance(10 * MINUTE);
    expect((await call("POST", `/me/sources/${source.id}/test`, { token: admin.token })).status).toBe(200);
  });

  it("source test: 40 per 10 minutes for all accounts together", async () => {
    const clock = alignedClock();
    const fetched = vi.spyOn(globalThis, "fetch").mockImplementation(async () => new Response("#EXTM3U\n"));
    const source = await createSource(admin.token);
    for (let i = 0; i < 40; i++) await consume(env.DB, RULES.sourceTestGlobal, "all", clock.now());
    expectLimited(await call("POST", `/me/sources/${source.id}/test`, { token: admin.token }), 600);
    expect(fetched).not.toHaveBeenCalled();
  });

  it("history and reports: 60 per 10 minutes per device, each", async () => {
    const clock = alignedClock();
    const phone = await loginAndroid(USER.username, USER.password);
    const tv = await loginAndroid(USER.username, USER.password, "android-tv");
    const history = { entries: [{ sourceId: "s", channelKey: "k", channelName: "n", startedAt: clock.now(), watchedSeconds: 1 }] };
    const reports = { events: [{ at: clock.now(), kind: "playlist_error" }] };
    for (let i = 0; i < 60; i++) {
      expect((await call("POST", "/me/history", { token: phone.token, body: history })).status).toBe(204);
      expect((await call("POST", "/me/reports", { token: phone.token, body: reports })).status).toBe(204);
    }
    expectLimited(await call("POST", "/me/history", { token: phone.token, body: history }), 600);
    expectLimited(await call("POST", "/me/reports", { token: phone.token, body: reports }), 600);
    expect((await call("POST", "/me/history", { token: tv.token, body: history })).status).toBe(204);
    // These have their own limit and do not use up the general one.
    expect((await call("POST", "/me/signin-codes", { token: phone.token })).status).toBe(201);
    clock.advance(10 * MINUTE);
    expect((await call("POST", "/me/history", { token: phone.token, body: history })).status).toBe(204);
  });

  it("other authenticated writes: 300 per 10 minutes per device", async () => {
    const clock = alignedClock();
    const phone = await loginAndroid(USER.username, USER.password);
    const put = () =>
      call("PUT", "/me/settings", { token: phone.token, headers: { "If-None-Match": "*" }, body: { doc: { schema: 1 } } });
    for (let i = 0; i < 300; i++) expect([200, 412]).toContain((await put()).status);
    expectLimited(await put(), 600);
    // Reads are not limited.
    expect((await call("GET", "/me", { token: phone.token })).status).toBe(200);
    clock.advance(10 * MINUTE);
    expect((await put()).status).toBe(412);
  });
});
