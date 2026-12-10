import { vi } from 'vitest';

/** One request the panel made, as the fake server saw it. */
export interface RecordedRequest {
  method: string;
  /** Path below /api/v1, without the query. */
  path: string;
  query: URLSearchParams;
  headers: Headers;
  body: unknown;
  credentials: RequestCredentials | undefined;
}

export interface Reply {
  status?: number;
  body?: unknown;
  headers?: Record<string, string>;
}

export type Handler = Reply | ((request: RecordedRequest, params: Record<string, string>) => Reply | Promise<Reply>);

interface Route {
  method: string;
  pattern: string;
  handlers: Handler[];
  /** The last handler stays in place; earlier ones are used once each. */
}

const PREFIX = '/api/v1';

function match(pattern: string, path: string): Record<string, string> | null {
  const a = pattern.split('/');
  const b = path.split('/');
  if (a.length !== b.length) return null;
  const params: Record<string, string> = {};
  for (let i = 0; i < a.length; i++) {
    const p = a[i] as string;
    const v = b[i] as string;
    if (p.startsWith(':')) params[p.slice(1)] = decodeURIComponent(v);
    else if (p !== v) return null;
  }
  return params;
}

export const error = (status: number, code: string, extra: Record<string, unknown> = {}, headers?: Record<string, string>): Reply => ({
  status,
  body: { error: { code, message: `Fake ${code}.`, ...extra } },
  headers,
});

/**
 * A tiny in-test API server keyed by method and path. Every request is recorded, so tests
 * can assert exact bodies and headers; requests nobody answers are collected as failures.
 */
export class FakeApi {
  readonly requests: RecordedRequest[] = [];
  readonly unhandled: string[] = [];
  private routes: Route[] = [];

  /** Answers every matching request (replacing an earlier `on` for the same route). */
  on(method: string, pattern: string, handler: Handler): this {
    this.routes = this.routes.filter((r) => !(r.method === method && r.pattern === pattern));
    this.routes.push({ method, pattern, handlers: [handler] });
    return this;
  }

  /** Answers the next matching request once, before the route's standing answer. */
  once(method: string, pattern: string, handler: Handler): this {
    const route = this.routes.find((r) => r.method === method && r.pattern === pattern);
    if (route) route.handlers.splice(route.handlers.length - 1, 0, handler);
    else this.routes.push({ method, pattern, handlers: [handler] });
    return this;
  }

  to(method: string, path: string): RecordedRequest[] {
    return this.requests.filter((r) => r.method === method && (match(path, r.path) !== null || r.path === path));
  }

  last(method: string, path: string): RecordedRequest {
    const list = this.to(method, path);
    const request = list[list.length - 1];
    if (!request) throw new Error(`No ${method} ${path} request was made`);
    return request;
  }

  readonly fetch = vi.fn(async (input: RequestInfo | URL, init: RequestInit = {}): Promise<Response> => {
    const url = new URL(String(input), 'http://panel.invalid');
    const method = (init.method ?? 'GET').toUpperCase();
    const headers = new Headers(init.headers);
    const body = typeof init.body === 'string' ? (JSON.parse(init.body) as unknown) : init.body ?? undefined;
    if (!url.pathname.startsWith(PREFIX)) throw new Error(`Request outside the API: ${url.pathname}`);
    const request: RecordedRequest = {
      method,
      path: url.pathname.slice(PREFIX.length),
      query: url.searchParams,
      headers,
      body,
      credentials: init.credentials,
    };
    this.requests.push(request);

    for (const route of this.routes) {
      if (route.method !== method) continue;
      const params = match(route.pattern, request.path);
      if (!params) continue;
      const handler = route.handlers.length > 1 ? (route.handlers.shift() as Handler) : (route.handlers[0] as Handler);
      const reply = typeof handler === 'function' ? await handler(request, params) : handler;
      const status = reply.status ?? 200;
      const responseHeaders = new Headers(reply.headers);
      if (reply.body !== undefined) responseHeaders.set('Content-Type', 'application/json');
      return new Response(status === 204 || reply.body === undefined ? null : JSON.stringify(reply.body), {
        status,
        headers: responseHeaders,
      });
    }
    this.unhandled.push(`${method} ${request.path}`);
    return new Response(JSON.stringify({ error: { code: 'internal', message: 'Unhandled in test.' } }), {
      status: 500,
      headers: { 'Content-Type': 'application/json' },
    });
  });
}

const installed: FakeApi[] = [];

export function installFakeApi(api: FakeApi = new FakeApi()): FakeApi {
  installed.push(api);
  vi.stubGlobal('fetch', api.fetch);
  return api;
}

/** Every fake installed since the last call; the setup file checks and clears them after each test. */
export function takeInstalledFakes(): FakeApi[] {
  return installed.splice(0, installed.length);
}
