import { env } from "cloudflare:workers";
import { afterEach, beforeAll, describe, expect, it } from "vitest";
import {
  ADMIN,
  MINUTE,
  type Signed,
  USER,
  call,
  createUser,
  expectError,
  freshIp,
  loginAndroid,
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

afterEach(async () => {
  await env.DB.prepare("DELETE FROM rate_limits").run();
  await env.DB.prepare("DELETE FROM pairings").run();
});

const tv = { name: "Zümra's TV", platform: "android-tv", appVersion: "0.3.0" };

function newSecret(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(32));
  return btoa(String.fromCharCode(...bytes));
}

async function startPairing(secret = newSecret(), ip = freshIp()) {
  const result = await call("POST", "/pairing", { body: { secret, client: "android", device: tv }, ip });
  return { result, secret, ip };
}

const approve = (code: string, user = userId, token = admin.token) =>
  call("POST", "/admin/pairings", { token, body: { code, userId: user } });

const claim = (id: string, secret: string) => call("POST", `/pairing/${id}/claim`, { body: { secret } });

describe("pairing a TV from the panel", () => {
  it("lets one of two approvals that arrive together win, and records only that one", async () => {
    const { result } = await startPairing();
    const entries = () =>
      env.DB.prepare("SELECT target_id FROM audit WHERE action = 'pairing.approve' ORDER BY id DESC LIMIT 2").all<{ target_id: string }>();
    const before = (await env.DB.prepare("SELECT COUNT(*) AS n FROM audit WHERE action = 'pairing.approve'").first<{ n: number }>())?.n ?? 0;
    const code = result.body.pairing.code;
    const answers = await Promise.all([approve(code, userId), approve(code, admin.userId)]);
    expect(answers.map((a) => a.status).sort()).toEqual([200, 404]);
    const winner = answers[0]?.status === 200 ? userId : admin.userId;
    const after = await env.DB.prepare("SELECT COUNT(*) AS n FROM audit WHERE action = 'pairing.approve'").first<{ n: number }>();
    expect(after?.n).toBe(before + 1);
    expect((await entries()).results[0]?.target_id).toBe(winner);
    expect((await env.DB.prepare("SELECT user_id FROM pairings WHERE id = ?1").bind(result.body.pairing.id).first())).toEqual({ user_id: winner });
  });

  it("signs the TV in once the admin enters its code, with no password on the TV", async () => {
    const clock = useClock();
    const { result, secret } = await startPairing();
    expect(result.status, result.text).toBe(201);
    const { id, code, expiresAt, interval } = result.body.pairing;
    expect(code).toMatch(/^[ABCDEFGHJKMNPQRSTVWXYZ23456789]{4}-[ABCDEFGHJKMNPQRSTVWXYZ23456789]{4}$/);
    expect(expiresAt).toBe(clock.now() + 15 * MINUTE);
    expect(interval).toBe(5);

    const early = await claim(id, secret);
    expect(early.status).toBe(200);
    expect(early.body).toEqual({ status: "pending" });

    const typed = ` ${code.replace("-", "").toLowerCase().slice(0, 4)} ${code.slice(5).toLowerCase()} `;
    const approved = await approve(typed);
    expect(approved.status, approved.text).toBe(200);
    expect(approved.body.device).toEqual({ name: tv.name, platform: "android-tv" });
    expect(approved.body.user.username).toBe(USER.username);

    const wrong = await claim(id, newSecret());
    expectError(wrong, 410, "pairing_expired");

    const signed = await claim(id, secret);
    expect(signed.status, signed.text).toBe(200);
    expect(signed.body.status).toBe("approved");
    expect(signed.body.token).toMatch(/^zt1_/);
    expect(signed.body.session.user.id).toBe(userId);
    expect(signed.body.session.device.platform).toBe("android-tv");
    expect(signed.body.session.device.name).toBe(tv.name);
    expect((await call("GET", "/me", { token: signed.body.token })).status).toBe(200);

    expectError(await claim(id, secret), 410, "pairing_expired");
    expectError(await approve(code), 404, "pairing_not_found");
  });

  it("is revoked from the panel like any device", async () => {
    const { result, secret } = await startPairing();
    await approve(result.body.pairing.code);
    const signed = await claim(result.body.pairing.id, secret);

    const revoked = await call("POST", `/admin/devices/${signed.body.session.device.id}/revoke`, { token: admin.token });
    expect(revoked.status).toBe(204);

    expectError(await call("GET", "/me", { token: signed.body.token }), 401, "unauthorized");
  });

  it("keeps neither the code nor the TV's secret in clear, and audits names only", async () => {
    const { result, secret } = await startPairing();
    const { id, code } = result.body.pairing;
    await approve(code);
    const row = await env.DB.prepare("SELECT * FROM pairings WHERE id = ?1").bind(id).first<Record<string, unknown>>();
    const stored = JSON.stringify(row);
    expect(stored).not.toContain(code.replace("-", ""));
    expect(stored).not.toContain(secret);
    await claim(id, secret);

    const audit = await env.DB.prepare(
      "SELECT action, detail FROM audit WHERE action IN ('pairing.approve', 'auth.pairing_login') ORDER BY id DESC LIMIT 2",
    ).all<{ action: string; detail: string | null }>();
    expect(audit.results.map((r) => r.action).sort()).toEqual(["auth.pairing_login", "pairing.approve"]);
    for (const entry of audit.results) {
      expect(entry.detail ?? "").not.toContain(code.replace("-", ""));
      expect(entry.detail ?? "").not.toContain(secret);
    }
  });

  it("forgets a code after 15 minutes", async () => {
    const clock = useClock();
    const { result, secret } = await startPairing();
    clock.advance(15 * MINUTE);

    expectError(await approve(result.body.pairing.code), 404, "pairing_not_found");
    expectError(await claim(result.body.pairing.id, secret), 410, "pairing_expired");
  });

  it("an approved code not yet claimed still expires", async () => {
    const clock = useClock();
    const { result, secret } = await startPairing();
    await approve(result.body.pairing.code);
    clock.advance(15 * MINUTE);

    expectError(await claim(result.body.pairing.id, secret), 410, "pairing_expired");
  });

  it("refuses an unknown code, an unknown user and a disabled one", async () => {
    const { result } = await startPairing();
    expectError(await approve("AAAA-BBBB"), 404, "pairing_not_found");
    expectError(await approve(result.body.pairing.code, "no-such-user"), 404, "not_found");

    await call("PATCH", `/admin/users/${userId}`, { token: admin.token, body: { disabled: true } });
    try {
      expectError(await approve(result.body.pairing.code), 409, "account_disabled");
    } finally {
      await call("PATCH", `/admin/users/${userId}`, { token: admin.token, body: { disabled: false } });
    }
    expect((await approve(result.body.pairing.code)).status).toBe(200);
  });

  it("does not sign in a TV whose account was disabled after the approval", async () => {
    const { result, secret } = await startPairing();
    await approve(result.body.pairing.code);
    await call("PATCH", `/admin/users/${userId}`, { token: admin.token, body: { disabled: true } });
    try {
      expectError(await claim(result.body.pairing.id, secret), 403, "account_disabled");
      expectError(await claim(result.body.pairing.id, secret), 410, "pairing_expired");
    } finally {
      await call("PATCH", `/admin/users/${userId}`, { token: admin.token, body: { disabled: false } });
    }
  });

  it("only an admin approves a code", async () => {
    const user = await loginAndroid(USER.username, USER.password);
    const { result } = await startPairing();

    expectError(await approve(result.body.pairing.code, userId, user.token), 403, "forbidden");
    expectError(await call("POST", "/admin/pairings", { body: { code: result.body.pairing.code, userId } }), 401, "unauthorized");
  });

  it("validates what the TV sends", async () => {
    const bad = await call("POST", "/pairing", { body: { secret: "short", client: "web", device: { name: "" } } });
    expectError(bad, 400, "validation_failed");
    expect(Object.keys(bad.body.error.fields).sort()).toEqual(["client", "device.name", "device.platform", "secret"]);
    expectError(await call("POST", "/pairing/not-an-id/claim", { body: { secret: "short" } }), 400, "validation_failed");
  });

  it("limits new codes per address and in all", async () => {
    const ip = freshIp();
    for (let i = 0; i < 10; i++) expect((await startPairing(newSecret(), ip)).result.status).toBe(201);
    expectError((await startPairing(newSecret(), ip)).result, 429, "rate_limited");

    for (let i = 0; i < 10; i++) expect((await startPairing()).result.status).toBe(201);
    expectError((await startPairing()).result, 429, "too_many_pairings");
  });
});
