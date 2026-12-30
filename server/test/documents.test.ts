import { beforeAll, describe, expect, it } from "vitest";
import { type Signed, call, createSource, expectError, twoAccounts } from "./helpers";

let admin: Signed;
let user: Signed;
let sourceId: string;
let adminOnlySourceId: string;

beforeAll(async () => {
  ({ admin, user } = await twoAccounts());
  sourceId = (await createSource(user.token)).id;
  adminOnlySourceId = (await createSource(admin.token, {
    name: "Admin only",
    kind: "m3u",
    m3u: { url: "https://example.com/admin.m3u" },
  })).id;
});

const settings = (n: number) => ({ schema: 1, lastChannel: { at: n, sourceId: "s", key: "k", name: "Channel", number: n }, activeSource: null });

describe("synced documents", () => {
  it("creates, reads and replaces the settings document by revision", async () => {
    expectError(await call("GET", "/me/settings", { token: user.token }), 404, "not_found");

    const created = await call("PUT", "/me/settings", { token: user.token, headers: { "If-None-Match": "*" }, body: { doc: settings(1) } });
    expect(created.status).toBe(200);
    expect(created.body).toEqual({ rev: 1, updatedAt: expect.any(Number) });
    expect(created.headers.get("ETag")).toBe('"1"');

    const read = await call("GET", "/me/settings", { token: user.token });
    expect(read.status).toBe(200);
    expect(read.headers.get("ETag")).toBe('"1"');
    expect(read.body).toEqual({ rev: 1, updatedAt: created.body.updatedAt, doc: settings(1) });

    const notModified = await call("GET", "/me/settings", { token: user.token, headers: { "If-None-Match": '"1"' } });
    expect(notModified.status).toBe(304);
    expect(notModified.text).toBe("");

    const replaced = await call("PUT", "/me/settings", { token: user.token, headers: { "If-Match": '"1"' }, body: { doc: settings(2) } });
    expect(replaced.body.rev).toBe(2);
    expect(replaced.headers.get("ETag")).toBe('"2"');
    expect((await call("GET", "/me/settings", { token: user.token, headers: { "If-None-Match": '"1"' } })).status).toBe(200);
  });

  it("answers 412 with the stored document on a stale revision or a second create", async () => {
    const stale = await call("PUT", "/me/settings", { token: user.token, headers: { "If-Match": '"1"' }, body: { doc: settings(3) } });
    expect(stale.status).toBe(412);
    expect(stale.body).toEqual({
      error: { code: "precondition_failed", message: expect.any(String) },
      current: { rev: 2, updatedAt: expect.any(Number), doc: settings(2) },
    });
    const again = await call("PUT", "/me/settings", { token: user.token, headers: { "If-None-Match": "*" }, body: { doc: settings(3) } });
    expect(again.status).toBe(412);
    expect(again.body.current.rev).toBe(2);
    const missing = await call("PUT", `/me/lineups/${sourceId}`, { token: user.token, headers: { "If-Match": '"4"' }, body: { doc: { schema: 1 } } });
    expect(missing.status).toBe(412);
    expect(missing.body.current).toBeNull();
  });

  it("answers 428 without a precondition and 400 for a malformed one", async () => {
    expectError(await call("PUT", "/me/settings", { token: user.token, body: { doc: settings(1) } }), 428, "precondition_required");
    expectError(
      await call("PUT", "/me/settings", { token: user.token, headers: { "If-Match": '"2"', "If-None-Match": "*" }, body: { doc: settings(1) } }),
      400,
      "bad_request",
    );
    expectError(await call("PUT", "/me/settings", { token: user.token, headers: { "If-Match": "2" }, body: { doc: settings(1) } }), 400, "bad_request");
    expectError(await call("PUT", "/me/settings", { token: user.token, headers: { "If-None-Match": '"2"' }, body: { doc: settings(1) } }), 400, "bad_request");
  });

  it("checks the document's shape", async () => {
    const put = (body: unknown) => call("PUT", "/me/settings", { token: user.token, headers: { "If-Match": '"2"' }, body });
    const cases: [unknown, Record<string, string>][] = [
      [{}, { doc: "required" }],
      [{ doc: [1] }, { doc: "invalid" }],
      [{ doc: "text" }, { doc: "invalid" }],
      [{ doc: {} }, { "doc.schema": "required" }],
      [{ doc: { schema: 0 } }, { "doc.schema": "invalid" }],
      [{ doc: { schema: 1.5 } }, { "doc.schema": "invalid" }],
      [{ doc: { schema: "1" } }, { "doc.schema": "invalid" }],
    ];
    for (const [body, fields] of cases) {
      const result = await put(body);
      expectError(result, 400, "validation_failed");
      expect(result.body.error.fields).toEqual(fields);
    }
    expect((await call("GET", "/me/settings", { token: user.token })).body.rev).toBe(2);
  });

  it("limits settings to 64 KiB and a lineup to 1 000 000 bytes", async () => {
    const padded = (bytes: number) => {
      const base = JSON.stringify({ doc: { schema: 1, pad: "" } });
      return JSON.stringify({ doc: { schema: 1, pad: "x".repeat(bytes - base.length) } });
    };
    const headers = { "Content-Type": "application/json", "If-Match": '"2"' };
    expect(padded(65536)).toHaveLength(65536);
    expect((await call("PUT", "/me/settings", { token: user.token, headers, rawBody: padded(65536) })).status).toBe(200);
    expectError(
      await call("PUT", "/me/settings", { token: user.token, headers: { ...headers, "If-Match": '"3"' }, rawBody: padded(65537) }),
      413,
      "payload_too_large",
    );

    const create = { "Content-Type": "application/json", "If-None-Match": "*" };
    expectError(
      await call("PUT", `/me/lineups/${sourceId}`, { token: user.token, headers: create, rawBody: padded(1_000_001) }),
      413,
      "payload_too_large",
    );
    const ok = await call("PUT", `/me/lineups/${sourceId}`, { token: user.token, headers: create, rawBody: padded(1_000_000) });
    expect(ok.status).toBe(200);
    const read = await call("GET", `/me/lineups/${sourceId}`, { token: user.token });
    expect(read.body.doc.pad).toHaveLength(1_000_000 - JSON.stringify({ doc: { schema: 1, pad: "" } }).length);
  });

  it("counts the real body, not only Content-Length", async () => {
    const big = JSON.stringify({ doc: { schema: 1, pad: "y".repeat(70_000) } });
    const stream = new ReadableStream({
      start(controller) {
        controller.enqueue(new TextEncoder().encode(big));
        controller.close();
      },
    });
    const result = await call("PUT", "/me/settings", {
      token: admin.token,
      headers: { "Content-Type": "application/json", "If-None-Match": "*" },
      rawBody: stream,
    });
    expectError(result, 413, "payload_too_large");
  });

  it("keeps lineups per source and answers 404 for sources without access or that do not exist", async () => {
    const lineup = { schema: 1, numbering: null, favorites: { k1: { on: true, at: 5 } }, hidden: {}, backups: {} };
    const own = await call("PUT", `/me/lineups/${adminOnlySourceId}`, {
      token: admin.token,
      headers: { "If-None-Match": "*" },
      body: { doc: lineup },
    });
    expect(own.status).toBe(200);
    for (const method of ["GET", "PUT"]) {
      const denied = await call(method, `/me/lineups/${adminOnlySourceId}`, {
        token: user.token,
        headers: { "If-None-Match": "*" },
        body: method === "PUT" ? { doc: lineup } : undefined,
      });
      expectError(denied, 404, "not_found");
      const unknown = await call(method, `/me/lineups/${crypto.randomUUID()}`, {
        token: user.token,
        headers: { "If-None-Match": "*" },
        body: method === "PUT" ? { doc: lineup } : undefined,
      });
      expectError(unknown, 404, "not_found");
    }
  });

  it("keeps each user's documents apart", async () => {
    const adminSettings = await call("GET", "/me/settings", { token: admin.token });
    expectError(adminSettings, 404, "not_found");
    const adminDoc = { schema: 1, lastChannel: null, activeSource: { at: 1, id: "admin-source" } };
    await call("PUT", "/me/settings", { token: admin.token, headers: { "If-None-Match": "*" }, body: { doc: adminDoc } });
    expect((await call("GET", "/me/settings", { token: admin.token })).body.doc).toEqual(adminDoc);
    expect((await call("GET", "/me/settings", { token: user.token })).body.doc).not.toEqual(adminDoc);
    const shared = await call("GET", `/me/lineups/${sourceId}`, { token: admin.token });
    expectError(shared, 404, "not_found");
  });

  it("deletes a source's lineup with the source, and nothing else", async () => {
    const { env } = await import("cloudflare:workers");
    const [gone, stays] = [await createSource(user.token), await createSource(user.token)];
    for (const { id } of [gone, stays]) {
      const saved = await call("PUT", `/me/lineups/${id}`, { token: user.token, headers: { "If-None-Match": "*" }, body: { doc: { schema: 1 } } });
      expect(saved.status).toBe(200);
    }
    const names = async () =>
      (await env.DB.prepare("SELECT name FROM documents ORDER BY name").all<{ name: string }>()).results.map((d) => d.name);
    const before = await names();
    await call("DELETE", `/me/sources/${gone.id}`, { token: user.token });
    expectError(await call("GET", `/me/lineups/${gone.id}`, { token: user.token }), 404, "not_found");
    expect(before).toContain(`lineup:${gone.id}`);
    expect(await names()).toEqual(before.filter((name) => name !== `lineup:${gone.id}`));
  });
});
