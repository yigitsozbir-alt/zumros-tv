import { env } from "cloudflare:workers";
import { describe, expect, it, vi } from "vitest";
import {
  ADMIN,
  USER,
  authKeyFor,
  call,
  createSource,
  loginAndroid,
  loginWeb,
  setupAdmin,
} from "./helpers";

// Distinctive fake secrets: none of them may leave the server except through /catalog.
const CANARY_URL = "https://example.com/canary-path?token=CANARY_TOKEN";
const CANARY_SERVER = "http://example.com:8080/canary-server-path";
const CANARY_USERNAME = "canary-username-value";
const CANARY_PASSWORD = "S3cr3t-Canary-Value";
const SOURCE_CANARIES = ["canary-path", "CANARY_TOKEN", "canary-server-path", CANARY_USERNAME, CANARY_PASSWORD];

describe("secret exposure", () => {
  it("never returns, logs, audits or stores in clear any address, credential, token, code or authKey", async () => {
    const logged: string[] = [];
    for (const method of ["log", "info", "warn", "error", "debug"] as const) {
      vi.spyOn(console, method).mockImplementation((...args: unknown[]) => {
        logged.push(args.map(String).join(" "));
      });
    }
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async () => new Response("#EXTM3U\n", { status: 200 }));

    const secrets: string[] = [...SOURCE_CANARIES];
    const exposed: { what: string; text: string }[] = [];
    const record = (what: string, text: string) => exposed.push({ what, text });

    await setupAdmin();
    secrets.push(await authKeyFor(ADMIN.password), await authKeyFor(USER.password));
    const admin = await loginAndroid(ADMIN.username, ADMIN.password);
    const web = await loginWeb(ADMIN.username, ADMIN.password);
    secrets.push(admin.token, web.cookie);

    const createdUser = await call("POST", "/admin/users", {
      token: admin.token,
      body: { username: USER.username, displayName: USER.displayName, role: "user" },
    });
    const inviteCode: string = createdUser.body.invite.code;
    secrets.push(inviteCode, inviteCode.replace("-", ""));
    const accept = await call("POST", "/auth/accept-invite", {
      body: { code: inviteCode, password: { salt: "c2FsdHNhbHRzYWx0c2FsdA==", iterations: 600000, authKey: await authKeyFor(USER.password) } },
    });
    record("accept-invite", accept.text);
    const user = await loginAndroid(USER.username, USER.password);
    secrets.push(user.token);

    const signin = await call("POST", "/me/signin-codes", { token: user.token });
    secrets.push(signin.body.code, signin.body.code.replace("-", ""));
    const adminSignin = await call("POST", `/admin/users/${user.userId}/signin-codes`, { token: admin.token });
    secrets.push(adminSignin.body.code, adminSignin.body.code.replace("-", ""));
    const tv = await call("POST", "/auth/code-login", {
      body: { code: signin.body.code, client: "android", device: { name: "TV", platform: "android-tv" } },
    });
    secrets.push(tv.body.token);

    const m3u = await createSource(admin.token, { name: "Canary M3U", kind: "m3u", m3u: { url: CANARY_URL } });
    const xtream = await createSource(admin.token, {
      name: "Canary Xtream",
      kind: "xtream",
      xtream: { server: CANARY_SERVER, username: CANARY_USERNAME, password: CANARY_PASSWORD },
    });
    record("create m3u", JSON.stringify(m3u));
    record("create xtream", JSON.stringify(xtream));

    const adminCalls: [string, string, unknown?][] = [
      ["GET", "/me/sources"],
      ["GET", `/me/sources/${m3u.id}`],
      ["GET", `/me/sources/${xtream.id}`],
      ["PATCH", `/me/sources/${xtream.id}`, { name: "Canary Xtream 2", xtream: { password: `${CANARY_PASSWORD}-2` } }],
      ["PATCH", `/me/sources/${m3u.id}`, { m3u: { url: `${CANARY_URL}&v=2` } }],
      // Invalid input that contains a secret is not echoed back either.
      ["PATCH", `/me/sources/${xtream.id}`, { xtream: { password: `${CANARY_PASSWORD}/slash` } }],
      ["PATCH", `/me/sources/${m3u.id}`, { m3u: { url: `ftp://example.com/canary-path?token=CANARY_TOKEN` } }],
      ["POST", "/me/sources", { name: "Bad", kind: "xtream", xtream: { server: `${CANARY_SERVER}?x=CANARY_TOKEN`, username: CANARY_USERNAME, password: CANARY_PASSWORD } }],
      ["POST", `/me/sources/${m3u.id}/refresh`],
      ["GET", "/admin/sources"],
      ["POST", `/me/sources/${m3u.id}/test`],
      ["POST", `/me/sources/${xtream.id}/test`],
      ["GET", "/admin/dashboard"],
      ["GET", "/admin/users"],
      ["GET", "/admin/devices?includeRevoked=true"],
      ["GET", `/admin/users/${admin.userId}/sources`],
      ["GET", `/admin/users/${admin.userId}/sources/${xtream.id}`],
      ["PATCH", `/admin/users/${admin.userId}/sources/${m3u.id}`, { name: "Canary M3U 2" }],
      ["POST", `/admin/users/${admin.userId}/sources/${m3u.id}/test`],
      ["GET", `/admin/diagnostics?userId=${admin.userId}`],
      ["GET", "/admin/audit?limit=200"],
    ];
    // Shown to the administrator who asks for it; what it leaves behind is checked with the rest.
    const revealed = await call("POST", `/admin/users/${admin.userId}/sources/${m3u.id}/reveal`, { cookie: web.cookie });
    expect(revealed.body).toEqual({ m3u: { url: CANARY_URL } });

    // Device reports that (against the rules) carry an address get it scrubbed.
    const reports = await call("POST", "/me/reports", {
      token: admin.token,
      body: {
        events: [
          { at: Date.now(), kind: "playlist_error", sourceId: m3u.id, code: "http_403", detail: `GET ${CANARY_URL} failed` },
          { at: Date.now(), kind: "playback_error", sourceId: xtream.id, detail: `${CANARY_SERVER}/live/x/y/1.ts timed out` },
        ],
      },
    });
    expect(reports.status).toBe(204);
    adminCalls.push(["GET", "/admin/diagnostics?limit=200"]);

    for (const [method, path, body] of adminCalls) {
      const viaToken = await call(method, path, { token: admin.token, body });
      expect(viaToken.status, `${method} ${path}`).toBeLessThan(path.includes("/test") || body ? 401 : 300);
      record(`${method} ${path}`, viaToken.text);
      if (method === "GET") record(`${method} ${path} (panel)`, (await call(method, path, { cookie: web.cookie })).text);
    }
    // Error answers to a non-admin.
    record("user GET /admin/sources", (await call("GET", "/admin/sources", { token: user.token })).text);
    // Another account learns nothing about these sources, not even their names.
    for (const path of ["/me/sources", "/catalog"]) {
      const other = await call("GET", path, { token: user.token });
      expect(other.status, path).toBe(200);
      expect(other.text, path).not.toContain("Canary");
      record(`user GET ${path}`, other.text);
    }
    record("user /me", (await call("GET", "/me", { token: user.token })).text);
    record("user /me/devices", (await call("GET", "/me/devices", { token: user.token })).text);

    // The catalog returns addresses to the owner's app, never to a browser. The only other place
    // is the administrator's reveal above.
    const browser = await call("GET", "/catalog", { cookie: web.cookie });
    expect(browser.status).toBe(403);
    record("panel GET /catalog", browser.text);
    const catalog = await call("GET", "/catalog", { token: admin.token });
    expect(catalog.text).toContain("canary-path");
    expect(catalog.text).toContain(CANARY_PASSWORD);

    // The connectivity test did contact the (mocked) sources, with their real addresses.
    const contacted = fetchMock.mock.calls.map(([input]) => String(input instanceof Request ? input.url : input));
    expect(contacted.some((url) => url.includes("canary-path"))).toBe(true);

    for (const { what, text } of exposed) {
      for (const secret of secrets) {
        expect(text.includes(secret), `${what} exposes ${secret.slice(0, 6)}…`).toBe(false);
      }
    }

    // Raw rows of every table.
    const tables = await env.DB.prepare(
      "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE '_cf_%'",
    ).all<{ name: string }>();
    expect(tables.results.map((t) => t.name)).toEqual(expect.arrayContaining(["sources", "audit", "events", "devices", "codes", "users"]));
    for (const { name } of tables.results) {
      const rows = await env.DB.prepare(`SELECT * FROM "${name}"`).all();
      const dump = JSON.stringify(rows.results);
      for (const secret of secrets) {
        expect(dump.includes(secret), `table ${name} holds ${secret.slice(0, 6)}…`).toBe(false);
      }
    }
    const configs = await env.DB.prepare("SELECT config FROM sources").all<{ config: string }>();
    for (const { config } of configs.results) expect(config).toMatch(/^v1:[A-Za-z0-9+/=]+:[A-Za-z0-9+/=]+$/);

    const scrubbed = await env.DB.prepare("SELECT detail FROM events ORDER BY id").all<{ detail: string }>();
    expect(scrubbed.results.map((r) => r.detail)).toEqual(["GET <url> failed", "<url> timed out"]);

    for (const line of logged) {
      for (const secret of secrets) expect(line.includes(secret), `log line exposes ${secret.slice(0, 6)}…`).toBe(false);
    }
  });

  it("answers 500 without details when a secret is missing or malformed", async () => {
    const errors: string[] = [];
    vi.spyOn(console, "error").mockImplementation((...args: unknown[]) => {
      errors.push(args.map(String).join(" "));
    });
    const brokenPepper = { ...env, PEPPER: "not-base64-of-32-bytes" };
    const result = await call("POST", "/auth/prelogin", { body: { username: "anyone" }, workerEnv: brokenPepper });
    expect(result.status).toBe(500);
    expect(result.body).toEqual({ error: { code: "internal", message: expect.any(String) } });
    expect(result.text).not.toContain("not-base64");
    expect(errors.join("\n")).toContain("PEPPER");
    expect(errors.join("\n")).not.toContain("not-base64-of-32-bytes");

    const admin = await loginAndroid(ADMIN.username, ADMIN.password);
    const noKey = { ...env, SOURCE_KEY: undefined };
    const catalog = await call("GET", "/catalog", { token: admin.token, workerEnv: noKey });
    expectInternal(catalog);
    const created = await call("POST", "/me/sources", {
      token: admin.token,
      workerEnv: noKey,
      body: { name: "No key", kind: "m3u", m3u: { url: CANARY_URL } },
    });
    expectInternal(created);
    expect(created.text).not.toContain("canary");
    expect(errors.join("\n")).toContain("SOURCE_KEY");

    // A different key cannot read what the real one wrote, and says nothing about it.
    const wrongKey = { ...env, SOURCE_KEY: btoa("another-key-another-key-another!") };
    expectInternal(await call("GET", "/catalog", { token: admin.token, workerEnv: wrongKey }));
  });
});

function expectInternal(result: { status: number; body: any }): void {
  expect(result.status).toBe(500);
  expect(result.body.error.code).toBe("internal");
}
