import { isBlockedHost } from "./address";
import type { SourceConfig } from "./sources";

export type TestOutcome =
  | "ok"
  | "auth_failed"
  | "http_error"
  | "unreachable"
  | "timeout"
  | "invalid_content"
  | "blocked_address";

export interface TestResult {
  at: number;
  outcome: TestOutcome;
  httpStatus?: number;
  latencyMs: number;
  detail?: string;
}

const TIMEOUT_MS = 8000;
const M3U_READ_LIMIT = 4 * 1024;
const XTREAM_READ_LIMIT = 64 * 1024;
const MAX_REDIRECTS = 3;

// Generic on purpose: a detail never repeats an address, a credential or the server's answer.
const DETAILS: Record<Exclude<TestOutcome, "ok">, string> = {
  auth_failed: "The server refused the username or password.",
  http_error: "The server answered with an HTTP error.",
  unreachable: "The server could not be reached.",
  timeout: "The server did not answer within 8 seconds.",
  invalid_content: "The server's answer is not what this kind of source sends.",
  blocked_address: "The address is local, private or reserved, so the server does not contact it.",
};

class Outcome {
  constructor(
    readonly outcome: Exclude<TestOutcome, "ok">,
    readonly httpStatus?: number,
  ) {}
}

function blocked(url: URL): boolean {
  return isBlockedHost(url.hostname);
}

/** Follows at most MAX_REDIRECTS redirects itself, refusing any that lead to a blocked host. */
async function get(url: URL, headers: Record<string, string>, signal: AbortSignal): Promise<Response> {
  let current = url;
  for (let hop = 0; ; hop++) {
    if (blocked(current)) throw new Outcome("blocked_address");
    let response: Response;
    try {
      response = await fetch(current.toString(), { method: "GET", headers, redirect: "manual", signal });
    } catch (error) {
      throw new Outcome(signal.aborted || isTimeout(error) ? "timeout" : "unreachable");
    }
    const location = response.headers.get("Location");
    if (response.status < 300 || response.status >= 400 || location === null) return response;
    await response.body?.cancel();
    if (hop >= MAX_REDIRECTS) throw new Outcome("http_error", response.status);
    let next: URL;
    try {
      next = new URL(location, current);
    } catch {
      throw new Outcome("http_error", response.status);
    }
    if (next.protocol !== "http:" && next.protocol !== "https:") throw new Outcome("http_error", response.status);
    current = next;
  }
}

function isTimeout(error: unknown): boolean {
  return error instanceof Error && (error.name === "TimeoutError" || error.name === "AbortError");
}

/** Reads at most `limit` bytes of the body, then stops the download. */
async function readPrefix(response: Response, limit: number, signal: AbortSignal): Promise<Uint8Array> {
  if (response.body === null) return new Uint8Array(0);
  const reader = response.body.getReader();
  const buffer = new Uint8Array(limit);
  let length = 0;
  try {
    while (length < limit) {
      const { done, value } = await reader.read();
      if (done) break;
      const take = Math.min(value.byteLength, limit - length);
      buffer.set(value.subarray(0, take), length);
      length += take;
    }
  } catch (error) {
    throw new Outcome(signal.aborted || isTimeout(error) ? "timeout" : "unreachable");
  } finally {
    await reader.cancel().catch(() => undefined);
  }
  return buffer.subarray(0, length);
}

async function checkM3u(url: string, signal: AbortSignal): Promise<number> {
  const response = await get(new URL(url), { Range: "bytes=0-4095" }, signal);
  if (!response.ok) {
    await response.body?.cancel();
    throw new Outcome("http_error", response.status);
  }
  const text = new TextDecoder().decode(await readPrefix(response, M3U_READ_LIMIT, signal));
  if (!text.replace(/^\uFEFF/, "").trimStart().startsWith("#EXTM3U")) {
    throw new Outcome("invalid_content", response.status);
  }
  return response.status;
}

async function checkXtream(server: string, username: string, password: string, signal: AbortSignal): Promise<number> {
  const url = new URL(`${server}/player_api.php`);
  url.searchParams.set("username", username);
  url.searchParams.set("password", password);
  const response = await get(url, { Accept: "application/json" }, signal);
  if (!response.ok) {
    await response.body?.cancel();
    throw new Outcome("http_error", response.status);
  }
  const bytes = await readPrefix(response, XTREAM_READ_LIMIT, signal);
  let auth: unknown;
  try {
    auth = (JSON.parse(new TextDecoder().decode(bytes)) as { user_info?: { auth?: unknown } })?.user_info?.auth;
  } catch {
    throw new Outcome("invalid_content", response.status);
  }
  if (auth === 1 || auth === "1") return response.status;
  if (auth === 0 || auth === "0") throw new Outcome("auth_failed", response.status);
  throw new Outcome("invalid_content", response.status);
}

/** Contacts the source once (docs/backend.md §6). Never throws. */
export async function testSource(config: SourceConfig, at: number): Promise<TestResult> {
  const started = Date.now();
  const signal = AbortSignal.timeout(TIMEOUT_MS);
  try {
    const status =
      "url" in config
        ? await checkM3u(config.url, signal)
        : await checkXtream(config.server, config.username, config.password, signal);
    return { at, outcome: "ok", httpStatus: status, latencyMs: Date.now() - started };
  } catch (error) {
    const result = error instanceof Outcome ? error : new Outcome(signal.aborted ? "timeout" : "unreachable");
    return {
      at,
      outcome: result.outcome,
      ...(result.httpStatus === undefined ? {} : { httpStatus: result.httpStatus }),
      latencyMs: result.outcome === "blocked_address" ? 0 : Date.now() - started,
      detail: DETAILS[result.outcome],
    };
  }
}
