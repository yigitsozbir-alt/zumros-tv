import { env } from "cloudflare:workers";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";
import {
  M3U_SOURCE,
  type Signed,
  XTREAM_SOURCE,
  call,
  createSource,
  expectError,
  twoAccounts,
} from "./helpers";

let admin: Signed;
let user: Signed;

beforeAll(async () => {
  ({ admin, user } = await twoAccounts());
});

// An account holds at most 10 sources (test/ownership.test.ts); each test starts without any.
beforeEach(async () => {
  await env.DB.batch(["source_access", "sources"].map((t) => env.DB.prepare(`DELETE FROM ${t}`)));
});

async function catalogOf(token: string) {
  const result = await call("GET", "/catalog", { token });
  expect(result.status).toBe(200);
  return result;
}

function sourceIn(catalog: { body: { sources: { id: string }[] } }, id: string) {
  return catalog.body.sources.find((s) => s.id === id) as any;
}

describe("creating and reading sources", () => {
  it("creates an M3U source for the account that adds it, without echoing the address", async () => {
    const result = await call("POST", "/me/sources", { token: user.token, body: M3U_SOURCE });
    expect(result.status).toBe(201);
    const source = result.body.source;
    expect(source).toEqual({
      id: expect.any(String),
      name: "Home playlist",
      kind: "m3u",
      enabled: true,
      position: expect.any(Number),
      version: 1,
      createdAt: expect.any(Number),
      updatedAt: expect.any(Number),
      refreshRequestedAt: null,
      display: { host: "example.com" },
      health: null,
      lastTest: null,
    });
    expect(result.text).not.toContain("list.m3u8");

    const catalog = await catalogOf(user.token);
    expect(sourceIn(catalog, source.id)).toEqual({
      id: source.id,
      name: "Home playlist",
      kind: "m3u",
      position: source.position,
      version: 1,
      updatedAt: source.updatedAt,
      m3u: { url: "https://example.com/list.m3u8" },
    });
  });

  it("creates an Xtream source and masks the username", async () => {
    const source = await createSource(user.token, {
      ...XTREAM_SOURCE,
      xtream: { ...XTREAM_SOURCE.xtream, server: "http://Example.COM:8080/panel/" },
    });
    expect(source.display).toEqual({ host: "example.com:8080", username: "de\u2022\u2022\u2022" });
    const catalog = await catalogOf(user.token);
    expect(sourceIn(catalog, source.id).xtream).toEqual({
      server: "http://example.com:8080/panel",
      username: "demo-user",
      password: "demo-pass",
    });
    const fetched = await call("GET", `/me/sources/${source.id}`, { token: user.token });
    expect(fetched.body.source).toEqual(source);
  });

  it("orders sources by position, then name, in the list and the catalog", async () => {
    const b = await createSource(user.token, { ...M3U_SOURCE, name: "B order" });
    const a = await createSource(user.token, { ...M3U_SOURCE, name: "A order" });
    await call("PATCH", `/me/sources/${a.id}`, { token: user.token, body: { position: 9000 } });
    await call("PATCH", `/me/sources/${b.id}`, { token: user.token, body: { position: 9000 } });
    const list = await call("GET", "/me/sources", { token: user.token });
    const names = list.body.sources.map((s: { name: string }) => s.name);
    expect(names.slice(-2)).toEqual(["A order", "B order"]);
    const catalog = await catalogOf(user.token);
    expect(catalog.body.sources.map((s: { name: string }) => s.name).slice(-2)).toEqual(["A order", "B order"]);
    const positions = catalog.body.sources.map((s: { position: number }) => s.position);
    expect([...positions].sort((x, y) => x - y)).toEqual(positions);
  });

  it("answers 404 for unknown sources", async () => {
    const id = crypto.randomUUID();
    expectError(await call("GET", `/me/sources/${id}`, { token: user.token }), 404, "not_found");
    expectError(await call("PATCH", `/me/sources/${id}`, { token: user.token, body: { name: "x" } }), 404, "not_found");
    expectError(await call("DELETE", `/me/sources/${id}`, { token: user.token }), 404, "not_found");
    expectError(await call("POST", `/me/sources/${id}/test`, { token: user.token }), 404, "not_found");
    expectError(await call("POST", `/me/sources/${id}/refresh`, { token: user.token }), 404, "not_found");
  });
});

describe("source validation", () => {
  async function invalid(body: unknown) {
    const result = await call("POST", "/me/sources", { token: user.token, body });
    expectError(result, 400, "validation_failed");
    return result.body.error.fields;
  }

  it("requires a name, a known kind and exactly the matching object", async () => {
    expect(await invalid({})).toEqual({ name: "required", kind: "required" });
    expect(await invalid({ name: "x".repeat(81), kind: "dash" })).toEqual({ name: "too_long", kind: "invalid" });
    expect(await invalid({ name: "N", kind: "m3u" })).toEqual({ m3u: "required" });
    expect(await invalid({ name: "N", kind: "m3u", m3u: { url: "https://example.com/a" }, xtream: XTREAM_SOURCE.xtream })).toEqual({
      xtream: "not_allowed",
    });
    expect(await invalid({ name: "N", kind: "xtream", xtream: {} })).toEqual({
      "xtream.server": "required",
      "xtream.username": "required",
      "xtream.password": "required",
    });
    expect(await invalid({ name: "Tab\tname", kind: "m3u", m3u: { url: "https://example.com/a" } })).toEqual({ name: "invalid" });
  });

  it("checks M3U addresses", async () => {
    for (const url of ["ftp://example.com/a.m3u", "example.com/a.m3u", "https://", "https://exa mple.com/", `https://example.com/${"a".repeat(2040)}`]) {
      const fields = await invalid({ name: "N", kind: "m3u", m3u: { url } });
      expect(fields["m3u.url"], url).toMatch(/^(invalid|too_long)$/);
    }
  });

  it("checks Xtream servers and credentials", async () => {
    const base = { name: "N", kind: "xtream" };
    for (const server of ["http://example.com/?a=1", "http://example.com/#x", "http://user:pw@example.com", "ftp://example.com"]) {
      expect(await invalid({ ...base, xtream: { ...XTREAM_SOURCE.xtream, server } }), server).toEqual({ "xtream.server": "invalid" });
    }
    expect(await invalid({ ...base, xtream: { ...XTREAM_SOURCE.xtream, username: "a/b", password: "x".repeat(129) } })).toEqual({
      "xtream.username": "invalid",
      "xtream.password": "too_long",
    });
  });

  it("refuses a position out of range", async () => {
    const source = await createSource(user.token);
    const result = await call("PATCH", `/me/sources/${source.id}`, { token: user.token, body: { position: 10000 } });
    expect(result.body.error.fields).toEqual({ position: "invalid" });
  });
});

describe("updating sources", () => {
  it("keeps the version on a rename and increments it when the address changes", async () => {
    const source = await createSource(user.token);
    const renamed = await call("PATCH", `/me/sources/${source.id}`, { token: user.token, body: { name: "Renamed" } });
    expect(renamed.status).toBe(200);
    expect(renamed.body.source).toMatchObject({ name: "Renamed", version: 1 });

    const sameUrl = await call("PATCH", `/me/sources/${source.id}`, { token: user.token, body: { m3u: M3U_SOURCE.m3u } });
    expect(sameUrl.body.source.version).toBe(1);

    const moved = await call("PATCH", `/me/sources/${source.id}`, {
      token: user.token,
      body: { m3u: { url: "https://example.com/other.m3u" } },
    });
    expect(moved.body.source.version).toBe(2);
    expect(sourceIn(await catalogOf(user.token), source.id)).toMatchObject({
      name: "Renamed",
      version: 2,
      m3u: { url: "https://example.com/other.m3u" },
    });
  });

  it("keeps omitted Xtream credential fields on a partial update", async () => {
    const source = await createSource(user.token, XTREAM_SOURCE);
    const result = await call("PATCH", `/me/sources/${source.id}`, {
      token: user.token,
      body: { xtream: { password: "new-pass" } },
    });
    expect(result.status).toBe(200);
    expect(result.body.source.version).toBe(2);
    expect(result.body.source.display).toEqual({ host: "example.com:8080", username: "de\u2022\u2022\u2022" });
    expect(sourceIn(await catalogOf(user.token), source.id).xtream).toEqual({
      server: "http://example.com:8080",
      username: "demo-user",
      password: "new-pass",
    });
    const renamed = await call("PATCH", `/me/sources/${source.id}`, { token: user.token, body: { xtream: { username: "zz-other" } } });
    expect(renamed.body.source.version).toBe(3);
    expect(renamed.body.source.display).toEqual({ host: "example.com:8080", username: "zz\u2022\u2022\u2022" });
  });

  it("never sends stored credentials to a new server: both are typed again", async () => {
    const source = await createSource(user.token, XTREAM_SOURCE);
    const patch = (xtream: Record<string, unknown>) =>
      call("PATCH", `/me/sources/${source.id}`, { token: user.token, body: { xtream } });
    const server = "https://other.example.com";
    expect((await patch({ server })).body.error.fields).toEqual({ "xtream.username": "required", "xtream.password": "required" });
    expect((await patch({ server, username: "demo-user" })).body.error.fields).toEqual({ "xtream.password": "required" });
    expect(sourceIn(await catalogOf(user.token), source.id)).toMatchObject({ version: 1, xtream: XTREAM_SOURCE.xtream });
    // The same server written again is no new server.
    expect((await patch({ server: "http://EXAMPLE.com:8080/", password: "p2" })).status).toBe(200);
    expect((await patch({ server, username: "u3", password: "p3" })).status).toBe(200);
    expect(sourceIn(await catalogOf(user.token), source.id).xtream).toEqual({ server, username: "u3", password: "p3" });
  });

  it("never changes a source's kind", async () => {
    const source = await createSource(user.token, XTREAM_SOURCE);
    const kind = await call("PATCH", `/me/sources/${source.id}`, { token: user.token, body: { kind: "m3u" } });
    expect(kind.body.error.fields).toEqual({ kind: "not_allowed" });
    const other = await call("PATCH", `/me/sources/${source.id}`, {
      token: user.token,
      body: { m3u: { url: "https://example.com/a.m3u" } },
    });
    expect(other.body.error.fields).toEqual({ m3u: "not_allowed" });
    const nulled = await call("PATCH", `/me/sources/${source.id}`, { token: user.token, body: { xtream: { password: null } } });
    expect(nulled.body.error.fields).toEqual({ "xtream.password": "invalid" });
    const same = await call("PATCH", `/me/sources/${source.id}`, { token: user.token, body: { kind: "xtream", name: "Same kind" } });
    expect(same.body.source).toMatchObject({ kind: "xtream", name: "Same kind" });
  });

  it("increments the version on refresh and records when", async () => {
    const source = await createSource(user.token);
    const result = await call("POST", `/me/sources/${source.id}/refresh`, { token: user.token });
    expect(result.status).toBe(200);
    expect(result.body.source.version).toBe(2);
    expect(result.body.source.refreshRequestedAt).toEqual(expect.any(Number));
    expect(sourceIn(await catalogOf(user.token), source.id).version).toBe(2);
  });

  it("deletes a source", async () => {
    const source = await createSource(user.token);
    expect((await call("DELETE", `/me/sources/${source.id}`, { token: user.token })).status).toBe(204);
    expectError(await call("GET", `/me/sources/${source.id}`, { token: user.token }), 404, "not_found");
    expect(sourceIn(await catalogOf(user.token), source.id)).toBeUndefined();
    const access = await env.DB.prepare("SELECT COUNT(*) AS n FROM source_access WHERE source_id = ?1").bind(source.id).first();
    expect(access).toEqual({ n: 0 });
  });
});

describe("the catalog", () => {
  it("leaves disabled sources out of the catalog", async () => {
    const source = await createSource(user.token, { ...M3U_SOURCE, enabled: false });
    expect(source.enabled).toBe(false);
    expect(sourceIn(await catalogOf(user.token), source.id)).toBeUndefined();
    await call("PATCH", `/me/sources/${source.id}`, { token: user.token, body: { enabled: true } });
    expect(sourceIn(await catalogOf(user.token), source.id)).toBeDefined();
  });

  it("answers 304 to the current ETag and changes the ETag on every catalog change", async () => {
    const first = await catalogOf(user.token);
    const etag = first.headers.get("ETag") as string;
    expect(etag).toBe(`W/"${first.body.revision}"`);
    expect(first.body.revision).toMatch(/^c\d+$/);
    expect(first.body.serverTime).toEqual(expect.any(Number));

    const cached = await call("GET", "/catalog", { token: user.token, headers: { "If-None-Match": etag } });
    expect(cached.status).toBe(304);
    expect(cached.text).toBe("");
    expect(cached.headers.get("ETag")).toBe(etag);
    expect(cached.headers.get("Cache-Control")).toBe("no-store");

    const source = await createSource(user.token);
    const changes: [string, () => Promise<unknown>][] = [
      ["create", async () => undefined],
      ["rename", () => call("PATCH", `/me/sources/${source.id}`, { token: user.token, body: { name: "Another name" } })],
      ["refresh", () => call("POST", `/me/sources/${source.id}/refresh`, { token: user.token })],
      ["user role", () => call("PATCH", `/admin/users/${user.userId}`, { token: admin.token, body: { role: "admin" } })],
      ["user role back", () => call("PATCH", `/admin/users/${user.userId}`, { token: admin.token, body: { role: "user" } })],
      ["delete", () => call("DELETE", `/me/sources/${source.id}`, { token: user.token })],
    ];
    let previous = etag;
    for (const [what, change] of changes) {
      await change();
      const next = await call("GET", "/catalog", { token: user.token, headers: { "If-None-Match": previous } });
      expect(next.status, what).toBe(200);
      expect(next.headers.get("ETag"), what).not.toBe(previous);
      previous = next.headers.get("ETag") as string;
    }
    const unchanged = await call("GET", "/catalog", { token: user.token, headers: { "If-None-Match": previous } });
    expect(unchanged.status).toBe(304);
  });

  it("does not change the revision for updates that change nothing in the catalog", async () => {
    const source = await createSource(user.token);
    const before = (await catalogOf(user.token)).headers.get("ETag");
    await call("PATCH", `/me/sources/${source.id}`, { token: user.token, body: { name: source.name } });
    await call("PATCH", `/admin/users/${user.userId}`, { token: admin.token, body: { displayName: "User Test" } });
    expect((await catalogOf(user.token)).headers.get("ETag")).toBe(before);
  });
});
