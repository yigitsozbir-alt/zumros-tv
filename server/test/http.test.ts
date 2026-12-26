import { describe, expect, it } from "vitest";
import { generateCode, normalizeCode } from "../src/codes";
import { fromBase64 } from "../src/crypto";
import { maskUsername } from "../src/sources";
import { ORIGIN, call } from "./helpers";

const ASSET_HEADERS = {
  // The room's WebSocket goes to this very host: named, as older Safari versions do not count it as 'self'.
  "content-security-policy":
    "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src 'self' wss://tv.example.com; font-src 'self'; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'",
  "x-content-type-options": "nosniff",
  "referrer-policy": "no-referrer",
  "x-frame-options": "DENY",
  "strict-transport-security": "max-age=31536000",
  "permissions-policy": "camera=(), microphone=(), geolocation=()",
};

describe("admin panel files", () => {
  it("are served with the security headers", async () => {
    const result = await call("GET", `${ORIGIN}/`);
    expect(result.status).toBe(200);
    expect(result.text).toContain("<title>");
    for (const [name, value] of Object.entries(ASSET_HEADERS)) expect(result.headers.get(name), name).toBe(value);
  });

  it("fall back to the single-page app for unknown paths", async () => {
    const result = await call("GET", `${ORIGIN}/sources/123`);
    expect(result.status).toBe(200);
    expect(result.text).toContain("<title>");
    expect(result.headers.get("x-frame-options")).toBe("DENY");
  });
});

describe("API responses", () => {
  it("carry no-store, nosniff, no-referrer and HSTS, and no CORS headers", async () => {
    for (const result of [
      await call("GET", "/health"),
      await call("GET", "/me"),
      await call("OPTIONS", "/auth/login", { headers: { Origin: "https://evil.example.net", "Access-Control-Request-Method": "POST" } }),
    ]) {
      expect(result.headers.get("cache-control")).toBe("no-store");
      expect(result.headers.get("x-content-type-options")).toBe("nosniff");
      expect(result.headers.get("referrer-policy")).toBe("no-referrer");
      expect(result.headers.get("strict-transport-security")).toBe("max-age=31536000");
      for (const [name] of result.headers) expect(name.startsWith("access-control-"), name).toBe(false);
    }
  });

  it("answer errors with the documented shape", async () => {
    const result = await call("GET", "/me");
    expect(result.status).toBe(401);
    expect(result.headers.get("content-type")).toBe("application/json; charset=utf-8");
    expect(result.body).toEqual({ error: { code: "unauthorized", message: expect.any(String) } });
  });

  it("refuse bodies over 64 KiB by default", async () => {
    const big = JSON.stringify({ username: "x".repeat(70_000) });
    const result = await call("POST", "/auth/prelogin", { rawBody: big, headers: { "Content-Type": "application/json" } });
    expect(result.status).toBe(413);
    expect(result.body.error.code).toBe("payload_too_large");
  });
});

describe("helpers", () => {
  it("generates codes from the documented alphabet and normalizes input", () => {
    const seen = new Set<string>();
    for (let i = 0; i < 200; i++) {
      const code = generateCode();
      expect(code).toMatch(/^[ABCDEFGHJKMNPQRSTVWXYZ23456789]{4}-[ABCDEFGHJKMNPQRSTVWXYZ23456789]{4}$/);
      seen.add(code);
    }
    expect(seen.size).toBe(200);
    expect(normalizeCode(" 7kq4-mz2p ")).toBe("7KQ4MZ2P");
    expect(normalizeCode("7KQ4 MZ2P")).toBe("7KQ4MZ2P");
    expect(normalizeCode("7KQ4MZ2")).toBeNull();
    expect(normalizeCode("7KQ4-MZ2O")).toBeNull();
  });

  it("decodes only canonical padded base64", () => {
    expect(fromBase64("AAAA")).toEqual(new Uint8Array([0, 0, 0]));
    expect(fromBase64("AA==")).toEqual(new Uint8Array([0]));
    expect(fromBase64("AA")).toBeNull();
    expect(fromBase64("A-_A")).toBeNull();
    expect(fromBase64("AA AA")).toBeNull();
  });

  it("masks Xtream usernames without ever showing a short one whole", () => {
    const dots = "\u2022\u2022\u2022";
    expect(maskUsername("demo")).toBe(`de${dots}`);
    expect(maskUsername("abc")).toBe(`a${dots}`);
    expect(maskUsername("ab")).toBe(`a${dots}`);
    expect(maskUsername("a")).toBe(dots);
  });
});
