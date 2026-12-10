import { env } from "cloudflare:workers";
import { describe, expect, it } from "vitest";
import { ADMIN, BOOTSTRAP_TOKEN, call, expectError, passwordSetup } from "./helpers";

async function setupBody(overrides: Record<string, unknown> = {}) {
  return {
    bootstrapToken: BOOTSTRAP_TOKEN,
    username: ADMIN.username,
    displayName: ADMIN.displayName,
    password: await passwordSetup(ADMIN.password),
    ...overrides,
  };
}

describe("health and first-run setup", () => {
  it("answers /health without auth", async () => {
    const result = await call("GET", "/health");
    expect(result.status).toBe(200);
    expect(result.body).toEqual({ ok: true, apiVersion: 1, serverTime: expect.any(Number) });
    expect(result.headers.get("Cache-Control")).toBe("no-store");
  });

  it("reports that setup is required while no user exists", async () => {
    const result = await call("GET", "/setup");
    expect(result.body).toEqual({ setupRequired: true });
  });

  it("is disabled without a bootstrap token, or with one shorter than 32 characters", async () => {
    const missing = await call("POST", "/setup", { body: await setupBody(), workerEnv: { ...env, BOOTSTRAP_TOKEN: undefined } });
    expectError(missing, 503, "setup_disabled");
    const short = await call("POST", "/setup", {
      body: await setupBody({ bootstrapToken: "too-short" }),
      workerEnv: { ...env, BOOTSTRAP_TOKEN: "too-short" },
    });
    expectError(short, 503, "setup_disabled");
  });

  it("refuses a wrong bootstrap token", async () => {
    const result = await call("POST", "/setup", { body: await setupBody({ bootstrapToken: `${BOOTSTRAP_TOKEN}x` }) });
    expectError(result, 401, "invalid_credentials");
    const missing = await call("POST", "/setup", { body: await setupBody({ bootstrapToken: undefined }) });
    expectError(missing, 401, "invalid_credentials");
  });

  it("validates the account fields", async () => {
    const result = await call("POST", "/setup", {
      body: await setupBody({
        username: "A",
        displayName: "",
        password: { salt: "c2hvcnQ=", iterations: 1000, authKey: "not base64" },
      }),
    });
    expectError(result, 400, "validation_failed");
    expect(result.body.error.fields).toEqual({
      username: "too_short",
      displayName: "required",
      "password.salt": "invalid",
      "password.iterations": "invalid",
      "password.authKey": "invalid",
    });
  });

  it("refuses iteration counts above 10 000 000 and salts or keys of the wrong size", async () => {
    const good = await passwordSetup(ADMIN.password);
    const tooMany = await call("POST", "/setup", { body: await setupBody({ password: { ...good, iterations: 10_000_001 } }) });
    expect(tooMany.body.error.fields).toEqual({ "password.iterations": "invalid" });
    const shortKey = await call("POST", "/setup", {
      body: await setupBody({ password: { ...good, authKey: btoa("x".repeat(31)) } }),
    });
    expect(shortKey.body.error.fields).toEqual({ "password.authKey": "invalid" });
  });

  it("refuses a body that is not a JSON object, or not JSON", async () => {
    expectError(await call("POST", "/setup", { body: [1, 2] }), 400, "bad_request");
    expectError(
      await call("POST", "/setup", { rawBody: "{nope", headers: { "Content-Type": "application/json" } }),
      400,
      "bad_request",
    );
    expectError(
      await call("POST", "/setup", { rawBody: JSON.stringify(await setupBody()), headers: { "Content-Type": "text/plain" } }),
      400,
      "bad_request",
    );
  });

  it("creates the first account as an admin, once", async () => {
    const created = await call("POST", "/setup", { body: await setupBody({ username: "Admin-Test" }) });
    expect(created.status).toBe(201);
    expect(created.body.user).toEqual({
      id: expect.any(String),
      username: "admin-test",
      displayName: ADMIN.displayName,
      role: "admin",
      disabled: false,
      hasPassword: true,
      createdAt: expect.any(Number),
    });

    expect((await call("GET", "/setup")).body).toEqual({ setupRequired: false });
    const again = await call("POST", "/setup", { body: await setupBody({ username: "another" }) });
    expectError(again, 409, "setup_complete");

    const audit = await env.DB.prepare("SELECT action FROM audit WHERE action = 'setup.complete'").all();
    expect(audit.results).toHaveLength(1);
  });

  it("answers JSON 404 for unknown API paths and methods", async () => {
    expectError(await call("GET", "/nope"), 404, "not_found");
    expectError(await call("DELETE", "/health"), 404, "not_found");
    expectError(await call("GET", "/api/v2/health"), 404, "not_found");
    expectError(await call("GET", "/api"), 404, "not_found");
  });
});
