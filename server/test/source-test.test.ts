import { env } from "cloudflare:workers";
import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { isBlockedHost, parseIpv6 } from "../src/address";
import { type Signed, call, createSource, twoAccounts } from "./helpers";

let admin: Signed;

beforeAll(async () => {
  ({ admin } = await twoAccounts());
});

// An account holds at most 10 sources; one test may add them all.
beforeEach(async () => {
  await env.DB.batch(["source_access", "sources"].map((t) => env.DB.prepare(`DELETE FROM ${t}`)));
});

type Handler = (url: URL, init: RequestInit | undefined) => Response | Promise<Response>;

/** Replaces the network: no test ever reaches the internet. */
function mockFetch(handler: Handler) {
  return vi.spyOn(globalThis, "fetch").mockImplementation(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = new URL(input instanceof Request ? input.url : String(input));
    return handler(url, init);
  });
}

async function runTest(source: { id: string }) {
  // The per-admin limit (10 per 10 minutes) is covered in ratelimit.test.ts.
  await env.DB.prepare("DELETE FROM rate_limits").run();
  const result = await call("POST", `/me/sources/${source.id}/test`, { token: admin.token });
  expect(result.status).toBe(200);
  return result.body.result;
}

function m3u(url: string) {
  return createSource(admin.token, { name: "Test M3U", kind: "m3u", m3u: { url } });
}

function xtream(server = "http://example.com:8080", username = "demo-user", password = "p&ss word") {
  return createSource(admin.token, { name: "Test Xtream", kind: "xtream", xtream: { server, username, password } });
}

describe("M3U connectivity test", () => {
  it("is ok when the first 4 KiB start with #EXTM3U, and asks for that range only", async () => {
    const fetch = mockFetch(() => new Response("\uFEFF  \n#EXTM3U x-tvg-url=\"\"\n#EXTINF:-1,One\n", { status: 206 }));
    const source = await m3u("https://example.com/list.m3u8");
    const result = await runTest(source);
    expect(result).toEqual({ at: expect.any(Number), outcome: "ok", httpStatus: 206, latencyMs: expect.any(Number) });
    const init = fetch.mock.calls[0]?.[1] as RequestInit;
    expect(new Headers(init.headers).get("Range")).toBe("bytes=0-4095");
    expect(init.redirect).toBe("manual");
    expect(init.signal).toBeInstanceOf(AbortSignal);

    const stored = await call("GET", `/me/sources/${source.id}`, { token: admin.token });
    expect(stored.body.source.lastTest).toEqual({ at: result.at, outcome: "ok", httpStatus: 206, latencyMs: result.latencyMs });
    expect(stored.body.source.version).toBe(1);
  });

  it("reads at most 4 KiB", async () => {
    let pulled = 0;
    mockFetch(
      () =>
        new Response(
          new ReadableStream({
            pull(controller) {
              pulled += 1024;
              controller.enqueue(new TextEncoder().encode("x".repeat(1024)));
              if (pulled > 1_000_000) controller.close();
            },
          }),
        ),
    );
    const result = await runTest(await m3u("https://example.com/huge.m3u"));
    expect(result.outcome).toBe("invalid_content");
    expect(pulled).toBeLessThan(64 * 1024);
  });

  it("reports HTTP errors, wrong content, unreachable and timeouts", async () => {
    const source = await m3u("https://example.com/list.m3u8");
    mockFetch(() => new Response("forbidden", { status: 403 }));
    expect(await runTest(source)).toMatchObject({ outcome: "http_error", httpStatus: 403, detail: expect.any(String) });
    vi.restoreAllMocks();
    mockFetch(() => new Response("<html>login</html>", { status: 200 }));
    expect(await runTest(source)).toMatchObject({ outcome: "invalid_content", httpStatus: 200 });
    vi.restoreAllMocks();
    mockFetch(() => {
      throw new TypeError("Network connection lost.");
    });
    expect(await runTest(source)).toMatchObject({ outcome: "unreachable" });
    vi.restoreAllMocks();
    mockFetch(() => {
      throw new DOMException("The operation was aborted due to timeout", "TimeoutError");
    });
    expect(await runTest(source)).toMatchObject({ outcome: "timeout" });
  });

  it("follows a few redirects, never to a blocked address", async () => {
    const source = await m3u("https://example.com/start.m3u");
    const visited: string[] = [];
    mockFetch((url) => {
      visited.push(url.pathname);
      if (url.pathname === "/start.m3u") return new Response(null, { status: 302, headers: { Location: "/next.m3u" } });
      return new Response("#EXTM3U\n", { status: 200 });
    });
    expect((await runTest(source)).outcome).toBe("ok");
    expect(visited).toEqual(["/start.m3u", "/next.m3u"]);

    vi.restoreAllMocks();
    const internal = mockFetch(() => new Response(null, { status: 301, headers: { Location: "http://169.254.169.254/latest" } }));
    expect(await runTest(source)).toMatchObject({ outcome: "blocked_address" });
    expect(internal).toHaveBeenCalledTimes(1);

    vi.restoreAllMocks();
    mockFetch((url) => new Response(null, { status: 302, headers: { Location: `${url.pathname}x` } }));
    expect(await runTest(source)).toMatchObject({ outcome: "http_error", httpStatus: 302 });
  });

  it("refuses blocked addresses without any request", async () => {
    const fetch = mockFetch(() => new Response("#EXTM3U"));
    for (const url of [
      "http://localhost/list.m3u",
      "http://router.local/list.m3u",
      "http://box.internal/list.m3u",
      "http://app.localhost:8080/x",
      "http://127.0.0.1/x",
      "http://10.1.2.3/x",
      "http://172.20.0.1/x",
      "http://192.168.1.1/x",
      "http://100.64.0.1/x",
      "http://169.254.169.254/x",
      "http://0.0.0.0/x",
      "http://255.255.255.255/x",
      "http://224.0.0.1/x",
      "http://2130706433/x",
      "http://0x7f.1/x",
      "http://[::1]/x",
      "http://[fd00::1]/x",
      "http://[fe80::1]/x",
      "http://[::ffff:192.168.0.1]/x",
      "http://[::ffff:127.0.0.1]/x",
    ]) {
      await env.DB.batch(["source_access", "sources"].map((t) => env.DB.prepare(`DELETE FROM ${t}`)));
      const result = await runTest(await m3u(url));
      expect(result, url).toEqual({ at: expect.any(Number), outcome: "blocked_address", latencyMs: 0, detail: expect.any(String) });
    }
    expect(fetch).not.toHaveBeenCalled();
  });
});

describe("Xtream connectivity test", () => {
  it("calls player_api.php with encoded credentials and checks user_info.auth", async () => {
    const urls: URL[] = [];
    mockFetch((url) => {
      urls.push(url);
      return Response.json({ user_info: { auth: 1, status: "Active" }, server_info: {} });
    });
    const source = await xtream("http://example.com:8080/sub");
    expect(await runTest(source)).toMatchObject({ outcome: "ok", httpStatus: 200 });
    expect(urls[0]?.origin + (urls[0]?.pathname ?? "")).toBe("http://example.com:8080/sub/player_api.php");
    expect(urls[0]?.searchParams.get("username")).toBe("demo-user");
    expect(urls[0]?.searchParams.get("password")).toBe("p&ss word");
  });

  it("maps auth 0 to auth_failed and other answers to invalid_content", async () => {
    const source = await xtream();
    mockFetch(() => Response.json({ user_info: { auth: 0 } }));
    expect(await runTest(source)).toMatchObject({ outcome: "auth_failed", httpStatus: 200 });
    vi.restoreAllMocks();
    mockFetch(() => Response.json({ user_info: { auth: "1" } }));
    expect((await runTest(source)).outcome).toBe("ok");
    vi.restoreAllMocks();
    mockFetch(() => new Response("not json"));
    expect((await runTest(source)).outcome).toBe("invalid_content");
    vi.restoreAllMocks();
    mockFetch(() => new Response(JSON.stringify({ user_info: { auth: 1 }, pad: "x".repeat(70_000) })));
    expect((await runTest(source)).outcome).toBe("invalid_content");
    vi.restoreAllMocks();
    mockFetch(() => new Response("", { status: 512 }));
    expect(await runTest(source)).toMatchObject({ outcome: "http_error", httpStatus: 512 });
  });

  it("audits the test without changing the catalog", async () => {
    const source = await xtream();
    const before = await env.DB.prepare("SELECT value FROM meta WHERE key = 'catalog_rev'").first();
    mockFetch(() => Response.json({ user_info: { auth: 1 } }));
    await runTest(source);
    expect(await env.DB.prepare("SELECT value FROM meta WHERE key = 'catalog_rev'").first()).toEqual(before);
    const audit = await call("GET", "/admin/audit?limit=1", { token: admin.token });
    expect(audit.body.entries[0]).toMatchObject({
      action: "source.test",
      targetType: "source",
      targetId: source.id,
      detail: { outcome: "ok" },
    });
  });
});

describe("blocked hosts", () => {
  it("accepts public names and addresses", () => {
    for (const host of ["example.com", "93.184.215.14", "[2606:4700::1111]", "localhost.example.com", "internal.example.com"]) {
      expect(isBlockedHost(host), host).toBe(false);
    }
  });

  it("refuses local names, private, reserved and special addresses", () => {
    for (const host of [
      "localhost",
      "LOCALHOST.",
      "printer.local",
      "db.internal",
      "x.localhost",
      "nas.home.arpa",
      "0.0.0.0",
      "10.0.0.1",
      "100.127.255.255",
      "127.255.255.254",
      "169.254.0.1",
      "172.31.255.255",
      "192.0.0.8",
      "192.0.2.1",
      "192.168.0.1",
      "198.18.0.1",
      "198.51.100.7",
      "203.0.113.9",
      "224.0.0.251",
      "239.255.255.250",
      "240.0.0.1",
      "255.255.255.255",
      "[::]",
      "[::1]",
      "[fc00::1]",
      "[fdff:ffff::1]",
      "[fe80::abcd]",
      "[febf::1]",
      "[ff02::1]",
      "[2001:db8::1]",
      "[::ffff:a00:1]",
      "[64:ff9b::7f00:1]",
      "[2002:c0a8:101::1]",
      "[::127.0.0.1]",
    ]) {
      expect(isBlockedHost(host), host).toBe(true);
    }
    expect(isBlockedHost("172.15.255.255")).toBe(false);
    expect(isBlockedHost("100.63.255.255")).toBe(false);
    expect(isBlockedHost("[::ffff:808:808]")).toBe(false);
  });

  it("parses IPv6 forms", () => {
    expect(parseIpv6("::1")).toEqual([0, 0, 0, 0, 0, 0, 0, 1]);
    expect(parseIpv6("::ffff:1.2.3.4")).toEqual([0, 0, 0, 0, 0, 0xffff, 0x0102, 0x0304]);
    expect(parseIpv6("1:2:3:4:5:6:7:8")).toEqual([1, 2, 3, 4, 5, 6, 7, 8]);
    expect(parseIpv6("1::2::3")).toBeNull();
    expect(parseIpv6("12345::")).toBeNull();
  });
});
