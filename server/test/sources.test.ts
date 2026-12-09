import { env } from "cloudflare:workers";
import { beforeAll, describe, expect, it } from "vitest";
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

async function catalogOf(token: string) {
  const result = await call("GET", "/catalog", { token });
  expect(result.status).toBe(200);
  return result;
}

function sourceIn(catalog: { body: { sources: { id: string }[] } }, id: string) {
  return catalog.body.sources.find((s) => s.id === id) as any;
}

describe("creating and reading sources", () => {
  it("creates an M3U source with access for every enabled user, without echoing the address", async () => {
    const result = await call("POST", "/admin/sources", { token: admin.token, body: M3U_SOURCE });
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
      accessUserIds: [admin.userId, user.userId].sort(),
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
    const source = await createSource(admin.token, {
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
    const fetched = await call("GET", `/admin/sources/${source.id}`, { token: admin.token });
    expect(fetched.body.source).toEqual(source);
  });

  it("orders sources by position, then name, in the admin list and the catalog", async () => {
    const b = await createSource(admin.token, { ...M3U_SOURCE, name: "B order" });
    const a = await createSource(admin.token, { ...M3U_SOURCE, name: "A order" });
    await call("PATCH", `/admin/sources/${a.id}`, { token: admin.token, body: { position: 9000 } });
    await call("PATCH", `/admin/sources/${b.id}`, { token: admin.token, body: { position: 9000 } });
    const list = await call("GET", "/admin/sources", { token: admin.token });
    const names = list.body.sources.map((s: { name: string }) => s.name);
    expect(names.slice(-2)).toEqual(["A order", "B order"]);
    const catalog = await catalogOf(admin.token);
    expect(catalog.body.sources.map((s: { name: string }) => s.name).slice(-2)).toEqual(["A order", "B order"]);
    const positions = catalog.body.sources.map((s: { position: number }) => s.position);
    expect([...positions].sort((x, y) => x - y)).toEqual(positions);
  });

  it("restricts access to the listed users when accessUserIds is given", async () => {
    const source = await createSource(admin.token, { ...M3U_SOURCE, name: "Admin only", accessUserIds: [admin.userId] });
    expect(source.accessUserIds).toEqual([admin.userId]);
    expect(sourceIn(await catalogOf(user.token), source.id)).toBeUndefined();
    expect(sourceIn(await catalogOf(admin.token), source.id)).toBeDefined();
  });

  it("answers 404 for unknown sources", async () => {
    const id = crypto.randomUUID();
    expectError(await call("GET", `/admin/sources/${id}`, { token: admin.token }), 404, "not_found");
    expectError(await call("PATCH", `/admin/sources/${id}`, { token: admin.token, body: { name: "x" } }), 404, "not_found");
    expectError(await call("DELETE", `/admin/sources/${id}`, { token: admin.token }), 404, "not_found");
    expectError(await call("PUT", `/admin/sources/${id}/access`, { token: admin.token, body: { userIds: [] } }), 404, "not_found");
    expectError(await call("POST", `/admin/sources/${id}/refresh`, { token: admin.token }), 404, "not_found");
  });
});

describe("source validation", () => {
  async function invalid(body: unknown) {
    const result = await call("POST", "/admin/sources", { token: admin.token, body });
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

  it("refuses unknown user ids in accessUserIds and a position out of range", async () => {
    expect(await invalid({ ...M3U_SOURCE, accessUserIds: [crypto.randomUUID()] })).toEqual({ accessUserIds: "invalid" });
    expect(await invalid({ ...M3U_SOURCE, accessUserIds: "all" })).toEqual({ accessUserIds: "invalid" });
    const source = await createSource(admin.token);
    const result = await call("PATCH", `/admin/sources/${source.id}`, { token: admin.token, body: { position: 10000 } });
    expect(result.body.error.fields).toEqual({ position: "invalid" });
  });
});

describe("updating sources", () => {
  it("keeps the version on a rename and increments it when the address changes", async () => {
    const source = await createSource(admin.token);
    const renamed = await call("PATCH", `/admin/sources/${source.id}`, { token: admin.token, body: { name: "Renamed" } });
    expect(renamed.status).toBe(200);
    expect(renamed.body.source).toMatchObject({ name: "Renamed", version: 1 });

    const sameUrl = await call("PATCH", `/admin/sources/${source.id}`, { token: admin.token, body: { m3u: M3U_SOURCE.m3u } });
    expect(sameUrl.body.source.version).toBe(1);

    const moved = await call("PATCH", `/admin/sources/${source.id}`, {
      token: admin.token,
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
    const source = await createSource(admin.token, XTREAM_SOURCE);
    const result = await call("PATCH", `/admin/sources/${source.id}`, {
      token: admin.token,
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
    const user2 = await call("PATCH", `/admin/sources/${source.id}`, {
      token: admin.token,
      body: { xtream: { username: "zz-other", server: "https://example.com" } },
    });
    expect(user2.body.source.version).toBe(3);
    expect(user2.body.source.display).toEqual({ host: "example.com", username: "zz\u2022\u2022\u2022" });
    expect(sourceIn(await catalogOf(user.token), source.id).xtream).toEqual({
      server: "https://example.com",
      username: "zz-other",
      password: "new-pass",
    });
  });

  it("never changes a source's kind", async () => {
    const source = await createSource(admin.token, XTREAM_SOURCE);
    const kind = await call("PATCH", `/admin/sources/${source.id}`, { token: admin.token, body: { kind: "m3u" } });
    expect(kind.body.error.fields).toEqual({ kind: "not_allowed" });
    const other = await call("PATCH", `/admin/sources/${source.id}`, {
      token: admin.token,
      body: { m3u: { url: "https://example.com/a.m3u" } },
    });
    expect(other.body.error.fields).toEqual({ m3u: "not_allowed" });
    const nulled = await call("PATCH", `/admin/sources/${source.id}`, { token: admin.token, body: { xtream: { password: null } } });
    expect(nulled.body.error.fields).toEqual({ "xtream.password": "invalid" });
    const same = await call("PATCH", `/admin/sources/${source.id}`, { token: admin.token, body: { kind: "xtream", name: "Same kind" } });
    expect(same.body.source).toMatchObject({ kind: "xtream", name: "Same kind" });
  });

  it("increments the version on refresh and records when", async () => {
    const source = await createSource(admin.token);
    const result = await call("POST", `/admin/sources/${source.id}/refresh`, { token: admin.token });
    expect(result.status).toBe(200);
    expect(result.body.source.version).toBe(2);
    expect(result.body.source.refreshRequestedAt).toEqual(expect.any(Number));
    expect(sourceIn(await catalogOf(user.token), source.id).version).toBe(2);
  });

  it("deletes a source", async () => {
    const source = await createSource(admin.token);
    expect((await call("DELETE", `/admin/sources/${source.id}`, { token: admin.token })).status).toBe(204);
    expectError(await call("GET", `/admin/sources/${source.id}`, { token: admin.token }), 404, "not_found");
    expect(sourceIn(await catalogOf(user.token), source.id)).toBeUndefined();
    const access = await env.DB.prepare("SELECT COUNT(*) AS n FROM source_access WHERE source_id = ?1").bind(source.id).first();
    expect(access).toEqual({ n: 0 });
  });
});

describe("access and the catalog", () => {
  it("replaces the access list; a source without access leaves the user's catalog", async () => {
    const source = await createSource(admin.token);
    const updated = await call("PUT", `/admin/sources/${source.id}/access`, {
      token: admin.token,
      body: { userIds: [admin.userId, admin.userId] },
    });
    expect(updated.status).toBe(200);
    expect(updated.body.source.accessUserIds).toEqual([admin.userId]);
    expect(sourceIn(await catalogOf(user.token), source.id)).toBeUndefined();
    const unknown = await call("PUT", `/admin/sources/${source.id}/access`, {
      token: admin.token,
      body: { userIds: [crypto.randomUUID()] },
    });
    expect(unknown.body.error.fields).toEqual({ userIds: "invalid" });
    expect((await call("PUT", `/admin/sources/${source.id}/access`, { token: admin.token, body: {} })).body.error.fields).toEqual({
      userIds: "required",
    });
    await call("PUT", `/admin/sources/${source.id}/access`, { token: admin.token, body: { userIds: [user.userId] } });
    expect(sourceIn(await catalogOf(user.token), source.id)).toBeDefined();
    expect(sourceIn(await catalogOf(admin.token), source.id)).toBeUndefined();
  });

  it("leaves disabled sources out of the catalog", async () => {
    const source = await createSource(admin.token, { ...M3U_SOURCE, enabled: false });
    expect(source.enabled).toBe(false);
    expect(sourceIn(await catalogOf(user.token), source.id)).toBeUndefined();
    await call("PATCH", `/admin/sources/${source.id}`, { token: admin.token, body: { enabled: true } });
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

    const source = await createSource(admin.token);
    const changes: [string, () => Promise<unknown>][] = [
      ["create", async () => undefined],
      ["rename", () => call("PATCH", `/admin/sources/${source.id}`, { token: admin.token, body: { name: "Another name" } })],
      ["refresh", () => call("POST", `/admin/sources/${source.id}/refresh`, { token: admin.token })],
      ["access", () => call("PUT", `/admin/sources/${source.id}/access`, { token: admin.token, body: { userIds: [admin.userId] } })],
      ["user role", () => call("PATCH", `/admin/users/${user.userId}`, { token: admin.token, body: { role: "admin" } })],
      ["user role back", () => call("PATCH", `/admin/users/${user.userId}`, { token: admin.token, body: { role: "user" } })],
      ["delete", () => call("DELETE", `/admin/sources/${source.id}`, { token: admin.token })],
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
    const source = await createSource(admin.token);
    const before = (await catalogOf(user.token)).headers.get("ETag");
    await call("PATCH", `/admin/sources/${source.id}`, { token: admin.token, body: { name: source.name } });
    await call("PATCH", `/admin/users/${user.userId}`, { token: admin.token, body: { displayName: "User Test" } });
    expect((await catalogOf(user.token)).headers.get("ETag")).toBe(before);
  });
});
