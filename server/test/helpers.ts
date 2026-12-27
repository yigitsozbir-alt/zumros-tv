import { env } from "cloudflare:workers";
import { expect } from "vitest";
import { setClock } from "../src/clock";
import worker from "../src/index";
import { type SourceConfig, displayOf, encryptConfig } from "../src/sources";

export const ORIGIN = "https://tv.example.com";
export const BOOTSTRAP_TOKEN = env.BOOTSTRAP_TOKEN as string;
export const MINUTE = 60_000;
export const HOUR = 60 * MINUTE;
export const DAY = 24 * HOUR;

let ipCounter = 0;
/** A new client address per call, so unrelated requests never share an IP rate limit. */
export function freshIp(): string {
  ipCounter++;
  return `10.${(ipCounter >> 16) & 255}.${(ipCounter >> 8) & 255}.${ipCounter & 255}`;
}

export interface CallOptions {
  body?: unknown;
  rawBody?: BodyInit;
  token?: string;
  cookie?: string;
  /** Adds X-Zumros-Csrf: 1 (default for cookie calls that are not GET). */
  csrf?: boolean;
  headers?: Record<string, string>;
  ip?: string;
  workerEnv?: typeof env;
}

export interface ApiResult<T = any> {
  status: number;
  headers: Headers;
  body: T;
  text: string;
}

/** Calls the Worker's fetch handler directly, as the runtime would. */
export async function call<T = any>(method: string, path: string, options: CallOptions = {}): Promise<ApiResult<T>> {
  const headers = new Headers(options.headers);
  headers.set("CF-Connecting-IP", options.ip ?? freshIp());
  let body: BodyInit | undefined = options.rawBody;
  if (options.body !== undefined) {
    body = JSON.stringify(options.body);
    if (!headers.has("Content-Type")) headers.set("Content-Type", "application/json");
  }
  if (options.token !== undefined) headers.set("Authorization", `Bearer ${options.token}`);
  if (options.cookie !== undefined) {
    headers.set("Cookie", `__Host-zumros_session=${options.cookie}`);
    if ((options.csrf ?? true) && method !== "GET" && method !== "HEAD") headers.set("X-Zumros-Csrf", "1");
  }
  const url = path.startsWith("http") ? path : `${ORIGIN}${path.startsWith("/api") || !path.startsWith("/") ? path : `/api/v1${path}`}`;
  const response = await worker.fetch(new Request(url, { method, headers, body }), options.workerEnv ?? env);
  const text = await response.text();
  let parsed: unknown = undefined;
  if (text.length > 0 && (response.headers.get("Content-Type") ?? "").includes("application/json")) {
    parsed = JSON.parse(text);
  }
  return { status: response.status, headers: response.headers, body: parsed as T, text };
}

export function expectError(result: ApiResult, status: number, code: string): void {
  expect({ status: result.status, code: result.body?.error?.code }).toEqual({ status, code });
}

// ---- Clock ----

export interface TestClock {
  now(): number;
  advance(ms: number): void;
  set(ms: number): void;
}

/** Fixes the API's clock at the current time; the setup file restores it after each test. */
export function useClock(start = Date.now()): TestClock {
  let current = start;
  setClock(() => current);
  return {
    now: () => current,
    advance: (ms) => {
      current += ms;
    },
    set: (ms) => {
      current = ms;
    },
  };
}

// ---- Client-side key derivation stand-in ----

function toBase64(bytes: Uint8Array): string {
  let binary = "";
  for (const b of bytes) binary += String.fromCharCode(b);
  return btoa(binary);
}

/**
 * Stands in for the client's PBKDF2 (600 000 iterations is too slow for tests and the server
 * never sees the password anyway): a deterministic 32-byte key per password and salt.
 */
export async function authKeyFor(password: string, salt = "c2FsdHNhbHRzYWx0c2FsdA=="): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(`${salt}|${password}`));
  return toBase64(new Uint8Array(digest));
}

export const TEST_SALT = "c2FsdHNhbHRzYWx0c2FsdA=="; // base64 of "saltsaltsaltsalt", 16 bytes

export async function passwordSetup(password: string, salt = TEST_SALT) {
  return { salt, iterations: 600_000, authKey: await authKeyFor(password, salt) };
}

// ---- Accounts ----

export const ADMIN = { username: "admin-test", displayName: "Admin Test", password: "admin-password-1" };
export const USER = { username: "user-test", displayName: "User Test", password: "user-password-12" };

export interface Signed {
  token: string;
  deviceId: string;
  userId: string;
}

export async function setupAdmin(): Promise<string> {
  const result = await call("POST", "/setup", {
    body: {
      bootstrapToken: BOOTSTRAP_TOKEN,
      username: ADMIN.username,
      displayName: ADMIN.displayName,
      password: await passwordSetup(ADMIN.password),
    },
  });
  expect(result.status).toBe(201);
  return result.body.user.id as string;
}

export async function loginAndroid(
  username: string,
  password: string,
  platform: "android-tv" | "android-phone" = "android-phone",
  name = "Test phone",
): Promise<Signed> {
  const result = await call("POST", "/auth/login", {
    body: {
      username,
      authKey: await authKeyFor(password),
      client: "android",
      device: { name, platform, appVersion: "0.2.0" },
    },
  });
  expect(result.status, result.text).toBe(200);
  return { token: result.body.token, deviceId: result.body.session.device.id, userId: result.body.session.user.id };
}

/** Signs in to the panel and returns the session cookie's token. */
export async function loginWeb(username: string, password: string): Promise<{ cookie: string; deviceId: string }> {
  const result = await call("POST", "/auth/login", {
    body: { username, authKey: await authKeyFor(password), client: "web", device: { name: "Browser" } },
  });
  expect(result.status, result.text).toBe(200);
  const setCookie = result.headers.get("Set-Cookie") ?? "";
  const match = /__Host-zumros_session=([^;]+)/.exec(setCookie);
  expect(match).not.toBeNull();
  return { cookie: (match as RegExpExecArray)[1] as string, deviceId: result.body.session.device.id };
}

/** Creates a user through the admin API and sets their password with the invite. */
export async function createUser(
  adminToken: string,
  account: { username: string; displayName: string; password: string } = USER,
  role: "admin" | "user" = "user",
): Promise<string> {
  const created = await call("POST", "/admin/users", {
    token: adminToken,
    body: { username: account.username, displayName: account.displayName, role },
  });
  expect(created.status, created.text).toBe(201);
  const accepted = await call("POST", "/auth/accept-invite", {
    body: { code: created.body.invite.code, password: await passwordSetup(account.password) },
  });
  expect(accepted.status, accepted.text).toBe(200);
  return created.body.user.id as string;
}

/** Admin signed in on Android, and a normal user signed in on Android. */
export async function twoAccounts(): Promise<{ admin: Signed; user: Signed }> {
  await setupAdmin();
  const admin = await loginAndroid(ADMIN.username, ADMIN.password);
  await createUser(admin.token);
  const user = await loginAndroid(USER.username, USER.password);
  return { admin, user };
}

export const M3U_SOURCE = { name: "Home playlist", kind: "m3u", m3u: { url: "https://example.com/list.m3u8" } };
export const XTREAM_SOURCE = {
  name: "Provider",
  kind: "xtream",
  xtream: { server: "http://example.com:8080", username: "demo-user", password: "demo-pass" },
};

/** Adds a source to the account `token` belongs to. */
export async function createSource(token: string, body: Record<string, unknown> = M3U_SOURCE): Promise<any> {
  const result = await call("POST", "/me/sources", { token, body });
  expect(result.status, result.text).toBe(201);
  return result.body.source;
}

/** A source from before ownership: no owner, no fingerprint, shared through the access list. */
export async function sharedSource(
  userIds: string[],
  body: { name: string; kind: string; m3u?: { url: string }; xtream?: { server: string; username: string; password: string } } = M3U_SOURCE,
): Promise<string> {
  const id = crypto.randomUUID();
  const config = (body.m3u ?? body.xtream) as SourceConfig;
  const display = displayOf(config);
  await env.DB.batch([
    env.DB.prepare(
      `INSERT INTO sources (id, name, kind, enabled, position, version, config, display_host, display_username, created_at, updated_at)
       VALUES (?1, ?2, ?3, 1, 0, 1, ?4, ?5, ?6, 1000, 1000)`,
    ).bind(id, body.name, body.kind, await encryptConfig(env, id, config), display.host, display.username),
    ...userIds.map((userId) => env.DB.prepare("INSERT INTO source_access (source_id, user_id) VALUES (?1, ?2)").bind(id, userId)),
  ]);
  return id;
}

// ---- Friends and rooms ----

/** Makes two people friends the way they would: a code, a request, a yes. */
export async function befriend(a: Signed, b: Signed): Promise<void> {
  const code = (await call("POST", "/friends/code", { token: a.token })).body.code as string;
  const asked = await call("POST", "/friends/requests", { token: b.token, body: { code } });
  expect(asked.status, asked.text).toBe(201);
  expect((await call("POST", `/friends/${b.userId}/accept`, { token: a.token })).status).toBe(204);
}

/** One side of a room's WebSocket, with everything it has received. */
export class LiveSocket {
  readonly received: any[] = [];
  closed: { code: number; reason: string } | null = null;
  private wake: (() => void)[] = [];

  constructor(private readonly ws: WebSocket) {
    ws.addEventListener("message", (event) => {
      this.received.push(event.data === "pong" ? "pong" : JSON.parse(event.data as string));
      this.stir();
    });
    ws.addEventListener("close", (event) => {
      this.closed = { code: event.code, reason: event.reason };
      this.stir();
    });
    ws.accept();
  }

  private stir(): void {
    for (const resolve of this.wake.splice(0)) resolve();
  }

  send(message: unknown): void {
    this.ws.send(typeof message === "string" ? message : JSON.stringify(message));
  }

  close(): void {
    this.ws.close(1000);
  }

  private async until<T>(find: () => T | undefined | null, what: string): Promise<T> {
    const end = performance.now() + 3000;
    for (;;) {
      const found = find();
      if (found !== undefined && found !== null) return found;
      if (performance.now() > end) throw new Error(`No ${what}; closed: ${JSON.stringify(this.closed)}, got ${JSON.stringify(this.received)}`);
      await Promise.race([new Promise<void>((resolve) => this.wake.push(resolve)), scheduler.wait(50)]);
    }
  }

  /** Takes the first message of this type, and drops what came before it. */
  async next(type: string, matches: (message: any) => boolean = () => true): Promise<any> {
    const at = await this.until(() => {
      const index = this.received.findIndex((m) => (m === "pong" ? "pong" : m.type) === type && matches(m));
      return index < 0 ? undefined : index + 1;
    }, `"${type}" message`);
    return this.received.splice(0, at)[at - 1];
  }

  /** Every message up to the answer to a ping: nothing else is on its way. */
  async settle(): Promise<any[]> {
    this.send("ping");
    await this.until(() => (this.received.includes("pong") ? true : undefined), "pong");
    return this.received.splice(0, this.received.indexOf("pong") + 1).slice(0, -1);
  }

  async end(): Promise<number> {
    return (await this.until(() => this.closed, "close")).code;
  }
}

/** What a page fetches before it opens a room's WebSocket. */
export async function liveTicket(room: string, cookie: string): Promise<string> {
  const result = await call("POST", `/rooms/${room}/live-ticket`, { cookie });
  expect(result.status).toBe(201);
  return result.body.ticket;
}

interface LiveSession {
  token?: string;
  cookie?: string;
  ticket?: string;
  origin?: string | null;
  headers?: Record<string, string>;
}

function openSocket(path: string, session: LiveSession): Promise<Response> {
  const headers = new Headers({ ...session.headers, Upgrade: "websocket", "CF-Connecting-IP": freshIp() });
  if (session.token !== undefined) headers.set("Authorization", `Bearer ${session.token}`);
  if (session.cookie !== undefined) headers.set("Cookie", `__Host-zumros_session=${session.cookie}`);
  if (session.ticket !== undefined) headers.set("Sec-WebSocket-Protocol", `zumros.room.v1, ${session.ticket}`);
  const origin = session.origin === undefined && session.token === undefined ? ORIGIN : session.origin;
  if (origin) headers.set("Origin", origin);
  return worker.fetch(new Request(`${ORIGIN}/api/v1${path}`, { headers }), env);
}

export const openLive = (room: string, session: LiveSession) => openSocket(`/rooms/${room}/live`, session);

export const openInbox = (session: LiveSession) => openSocket("/me/live", session);

export async function enterInbox(token: string): Promise<LiveSocket> {
  const response = await openInbox({ token });
  expect(response.status).toBe(101);
  return new LiveSocket(response.webSocket as WebSocket);
}

export async function enterLive(room: string, session: { token?: string; cookie?: string }): Promise<LiveSocket> {
  // A page's request as Safari may send it: with the ticket and without the cookie.
  const way = session.cookie === undefined ? session : { ticket: await liveTicket(room, session.cookie) };
  const response = await openLive(room, way);
  expect(response.status).toBe(101);
  expect(response.headers.get("Sec-WebSocket-Protocol")).toBe(session.cookie === undefined ? null : "zumros.room.v1");
  return new LiveSocket(response.webSocket as WebSocket);
}
