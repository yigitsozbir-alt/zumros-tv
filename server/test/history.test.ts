import { env } from "cloudflare:workers";
import { afterEach, beforeAll, describe, expect, it } from "vitest";
import { MINUTE, type Signed, call, createSource, expectError, loginAndroid, twoAccounts, USER } from "./helpers";
import { scrubUrls } from "../src/routes/history";

let admin: Signed;
let user: Signed;
let sourceId: string;
let adminSourceId: string;

beforeAll(async () => {
  ({ admin, user } = await twoAccounts());
  sourceId = (await createSource(user.token)).id;
  adminSourceId = (await createSource(admin.token, { name: "Admin's", kind: "m3u", m3u: { url: "https://example.com/admin.m3u" } })).id;
});

// Bulk inserts below would otherwise run into the per-device limit, which has its own tests.
afterEach(async () => {
  await env.DB.prepare("DELETE FROM rate_limits").run();
});

function entry(overrides: Record<string, unknown> = {}) {
  return { sourceId, channelKey: "tvg:news", channelName: "News", startedAt: Date.now() - 60_000, watchedSeconds: 60, ...overrides };
}

describe("playback history", () => {
  it("stores entries and lists them newest first with the device", async () => {
    const now = Date.now();
    const posted = await call("POST", "/me/history", {
      token: user.token,
      body: { entries: [entry({ startedAt: now - 3000, channelKey: "a" }), entry({ startedAt: now - 1000, channelKey: "b" })] },
    });
    expect(posted.status).toBe(204);
    const list = await call("GET", "/me/history", { token: user.token });
    expect(list.status).toBe(200);
    expect(list.body.entries.slice(0, 2)).toEqual([
      { sourceId, channelKey: "b", channelName: "News", startedAt: now - 1000, watchedSeconds: 60, deviceId: user.deviceId },
      { sourceId, channelKey: "a", channelName: "News", startedAt: now - 3000, watchedSeconds: 60, deviceId: user.deviceId },
    ]);
    const one = await call("GET", "/me/history?limit=1", { token: user.token });
    expect(one.body.entries).toHaveLength(1);
  });

  it("validates batch size and every field", async () => {
    const post = (body: unknown) => call("POST", "/me/history", { token: user.token, body });
    expect((await post({ entries: [] })).body.error.fields).toEqual({ entries: "too_short" });
    expect((await post({ entries: Array.from({ length: 51 }, () => entry()) })).body.error.fields).toEqual({ entries: "too_long" });
    expect((await post({})).body.error.fields).toEqual({ entries: "required" });
    expect((await post({ entries: "x" })).body.error.fields).toEqual({ entries: "invalid" });
    const result = await post({
      entries: [
        entry(),
        entry({
          channelKey: "k".repeat(513),
          channelName: "n".repeat(201),
          startedAt: Date.now() + 6 * MINUTE,
          watchedSeconds: 86_401,
          sourceId: undefined,
        }),
        "not an object",
      ],
    });
    expectError(result, 400, "validation_failed");
    expect(result.body.error.fields).toEqual({
      "entries.1.sourceId": "required",
      "entries.1.channelKey": "too_long",
      "entries.1.channelName": "too_long",
      "entries.1.startedAt": "invalid",
      "entries.1.watchedSeconds": "invalid",
      "entries.2": "invalid",
    });
    // Nothing of a rejected batch is stored.
    const count = await env.DB.prepare("SELECT COUNT(*) AS n FROM history WHERE channel_key = ?1").bind("k".repeat(513)).first();
    expect(count).toEqual({ n: 0 });
    expect((await post({ entries: [entry({ startedAt: Date.now() + 4 * MINUTE, watchedSeconds: 86_400 })] })).status).toBe(204);
    expectError(await call("GET", "/me/history?limit=201", { token: user.token }), 400, "validation_failed");
    expectError(await call("GET", "/me/history?limit=abc", { token: user.token }), 400, "validation_failed");
  });

  it("keeps each user's newest 500 entries", async () => {
    const phone = await loginAndroid(USER.username, USER.password);
    const base = Date.now() - 10 * 24 * 60 * MINUTE;
    for (let batch = 0; batch < 12; batch++) {
      const entries = Array.from({ length: 50 }, (_, i) => entry({ startedAt: base + batch * 50 + i, channelKey: `bulk-${batch * 50 + i}` }));
      expect((await call("POST", "/me/history", { token: phone.token, body: { entries } })).status).toBe(204);
    }
    await call("POST", "/me/history", { token: admin.token, body: { entries: [entry({ sourceId: adminSourceId, channelKey: "admin-entry" })] } });
    const counts = await env.DB.prepare("SELECT user_id, COUNT(*) AS n FROM history GROUP BY user_id").all<{ user_id: string; n: number }>();
    const mine = counts.results.find((c) => c.user_id === user.userId)?.n ?? 0;
    expect(mine).toBeGreaterThanOrEqual(500);
    expect(mine).toBeLessThan(550);
    // Inserting up to the next trim point brings the count back to exactly 500.
    const lastId = (await env.DB.prepare("SELECT MAX(id) AS id FROM history").first<{ id: number }>())?.id ?? 0;
    const toBoundary = 50 - (lastId % 50);
    const entries = Array.from({ length: toBoundary }, (_, i) => entry({ startedAt: Date.now() - i, channelKey: `newest-${i}` }));
    await call("POST", "/me/history", { token: phone.token, body: { entries } });
    const after = await env.DB.prepare("SELECT COUNT(*) AS n FROM history WHERE user_id = ?1").bind(user.userId).first<{ n: number }>();
    expect(after?.n).toBe(500);
    const oldest = await env.DB.prepare("SELECT MIN(started_at) AS t FROM history WHERE user_id = ?1").bind(user.userId).first<{ t: number }>();
    expect(oldest?.t).toBeGreaterThan(base + 99);
    const adminKept = await env.DB.prepare("SELECT COUNT(*) AS n FROM history WHERE user_id = ?1").bind(admin.userId).first();
    expect(adminKept).toEqual({ n: 1 });
  });
});

describe("device reports", () => {
  it("stores events and shows them to the admin with device and user", async () => {
    const at = Date.now();
    const result = await call("POST", "/me/reports", {
      token: user.token,
      body: {
        events: [
          { at, kind: "playlist_loaded", sourceId, stats: { channels: 1200, categories: 30, skipped: 2, truncated: false } },
          { at: at + 1, kind: "playback_error", sourceId, channelKey: "tvg:news", code: "network_timeout", detail: "Timed out" },
        ],
      },
    });
    expect(result.status).toBe(204);
    const diagnostics = await call("GET", "/admin/diagnostics", { token: admin.token });
    expect(diagnostics.body.events[0]).toEqual({
      id: expect.stringMatching(/^\d+$/),
      at: at + 1,
      // The source belongs to someone else: the administrator sees that something failed, and how.
      kind: "playback_error",
      code: "network_timeout",
      deviceId: user.deviceId,
      deviceName: "Test phone",
      userId: user.userId,
      username: USER.username,
    });
    expect(diagnostics.body.events[1].kind).toBe("playlist_loaded");
    expect(diagnostics.body.events[1]).not.toHaveProperty("stats");
    const loadedOnly = await call("GET", "/admin/diagnostics?kind=playlist_loaded", { token: admin.token });
    expect(loadedOnly.body.events.every((e: { kind: string }) => e.kind === "playlist_loaded")).toBe(true);
    expectError(await call("GET", "/admin/diagnostics?kind=nope", { token: admin.token }), 400, "validation_failed");

    const source = await call("GET", `/me/sources/${sourceId}`, { token: user.token });
    expect(source.body.source.health).toEqual({
      lastLoadedAt: at,
      channels: 1200,
      categories: 30,
      skipped: 2,
      truncated: false,
      lastErrorAt: at + 1,
      lastErrorCode: "network_timeout",
      reports: 2,
    });
  });

  it("shows the administrator everything about a source of their own", async () => {
    const stats = { channels: 7, categories: 2, skipped: 0, truncated: false };
    await call("POST", "/me/reports", {
      token: admin.token,
      body: { events: [{ at: Date.now(), kind: "playlist_loaded", sourceId: adminSourceId, detail: "A note", stats }] },
    });
    const [event] = (await call("GET", `/admin/diagnostics?sourceId=${adminSourceId}`, { token: admin.token })).body.events;
    expect(event).toMatchObject({ kind: "playlist_loaded", sourceId: adminSourceId, detail: "A note", stats });
  });

  it("replaces anything that looks like a URL in detail", async () => {
    const details = [
      "failed at http://example.com/live/user/pass/1.ts now",
      "HTTPS://Example.com/a?b=c and rtmp://example.invalid/x",
      "custom+scheme.v1://host/path",
      "no address here: just text",
      "two\nlines and a\u202Eoverride",
    ];
    await call("POST", "/me/reports", {
      token: user.token,
      body: { events: details.map((detail, i) => ({ at: 1000 + i, kind: "playlist_error", detail })) },
    });
    const rows = await env.DB.prepare("SELECT detail FROM events WHERE at BETWEEN 1000 AND 1004 ORDER BY at").all<{ detail: string }>();
    expect(rows.results.map((r) => r.detail)).toEqual([
      "failed at <url> now",
      "<url> and <url>",
      "<url>",
      "no address here: just text",
      "two lines and a override",
    ]);
    expect(scrubUrls("see ftp://a.b/c")).toBe("see <url>");
  });

  it("validates events", async () => {
    const result = await call("POST", "/me/reports", {
      token: user.token,
      body: {
        events: [
          { kind: "crash" },
          { at: 1, kind: "playback_error", code: "Bad Code", channelKey: "", detail: "d".repeat(201), stats: { channels: 1, categories: 1, skipped: 0, truncated: false } },
          { at: 1, kind: "playlist_loaded", stats: { channels: -1, categories: 1, skipped: 0 } },
        ],
      },
    });
    expectError(result, 400, "validation_failed");
    expect(result.body.error.fields).toEqual({
      "events.0.at": "required",
      "events.0.kind": "invalid",
      "events.1.code": "invalid",
      "events.1.channelKey": "required",
      "events.1.detail": "too_long",
      "events.1.stats": "not_allowed",
      "events.2.stats.channels": "invalid",
      "events.2.stats.truncated": "required",
    });
    expect((await call("POST", "/me/reports", { token: user.token, body: { events: [] } })).body.error.fields).toEqual({ events: "too_short" });
  });

  it("keeps the newest 2 000 events in total", async () => {
    const phone = await loginAndroid(USER.username, USER.password);
    for (let batch = 0; batch < 41; batch++) {
      const events = Array.from({ length: 50 }, (_, i) => ({ at: 5_000_000 + batch * 50 + i, kind: "playlist_error", code: "bulk" }));
      expect((await call("POST", "/me/reports", { token: phone.token, body: { events } })).status).toBe(204);
    }
    const count = await env.DB.prepare("SELECT COUNT(*) AS n FROM events").first<{ n: number }>();
    expect(count?.n).toBeGreaterThanOrEqual(2000);
    expect(count?.n).toBeLessThan(2050);
    const newest = await env.DB.prepare("SELECT MAX(at) AS at FROM events").first<{ at: number }>();
    expect(newest?.at).toBe(5_000_000 + 41 * 50 - 1);
  });

  it("pages diagnostics newest first with a before cursor", async () => {
    const first = await call("GET", "/admin/diagnostics?limit=3", { token: admin.token });
    expect(first.body.events).toHaveLength(3);
    expect(first.body.nextBefore).toBe(first.body.events[2].id);
    const second = await call("GET", `/admin/diagnostics?limit=3&before=${first.body.nextBefore}`, { token: admin.token });
    expect(Number(second.body.events[0].id)).toBe(Number(first.body.nextBefore) - 1);
    const oldest = (await env.DB.prepare("SELECT MIN(id) AS id FROM events").first<{ id: number }>())?.id ?? 0;
    const last = await call("GET", `/admin/diagnostics?limit=200&before=${oldest + 1}`, { token: admin.token });
    expect(last.body.events.map((e: { id: string }) => e.id)).toEqual([String(oldest)]);
    expect(last.body.nextBefore).toBeNull();
  });
});
