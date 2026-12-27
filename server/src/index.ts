import { authenticate, isSafeMethod, originAllowed } from "./auth";
import { now } from "./clock";
import type { Env } from "./env";
import { ApiError, applyApiHeaders, errorResponse, forbidden, notFound } from "./http";
import { RULES, clientIp, consume } from "./ratelimit";
import { type AuthedContext, type Context, Router } from "./router";
import { registerAdminRoutes } from "./routes/admin";
import { registerAdminSourceRoutes } from "./routes/admin-sources";
import { registerAdminUserRoutes } from "./routes/admin-users";
import { registerAuthRoutes } from "./routes/auth";
import { registerCatalogRoutes } from "./routes/catalog";
import { registerDocumentRoutes } from "./routes/documents";
import { registerFriendRoutes } from "./routes/friends";
import { registerHistoryRoutes } from "./routes/history";
import { registerMeRoutes } from "./routes/me";
import { registerMySourceRoutes } from "./routes/my-sources";
import { registerPairingRoutes } from "./routes/pairing";
import { registerRoomRoutes } from "./routes/rooms";
import { registerSetupRoutes } from "./routes/setup";

export { InboxObject } from "./inbox-object";
export { RoomObject } from "./room-object";

const API_PREFIX = "/api/v1";

const router = new Router();
registerSetupRoutes(router);
registerAuthRoutes(router);
registerPairingRoutes(router);
registerMeRoutes(router);
registerMySourceRoutes(router);
registerCatalogRoutes(router);
registerDocumentRoutes(router);
registerHistoryRoutes(router);
registerFriendRoutes(router);
registerRoomRoutes(router);
registerAdminRoutes(router);
registerAdminUserRoutes(router);
registerAdminSourceRoutes(router);

/** `'self'` does not cover this host's WebSocket in older Safari versions, so it is named. */
const contentSecurityPolicy = (url: URL): string =>
  "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; " +
  `connect-src 'self' ${url.protocol === "http:" ? "ws" : "wss"}://${url.host}; ` +
  "font-src 'self'; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'";

const ASSET_HEADERS: Record<string, string> = {
  "X-Content-Type-Options": "nosniff",
  "Referrer-Policy": "no-referrer",
  "X-Frame-Options": "DENY",
  "Strict-Transport-Security": "max-age=31536000",
  "Permissions-Policy": "camera=(), microphone=(), geolocation=()",
};

async function handleApi(request: Request, env: Env, url: URL): Promise<Response> {
  const path = url.pathname.slice(API_PREFIX.length);
  const match = url.pathname.startsWith(`${API_PREFIX}/`) ? router.match(request.method, path) : null;
  if (match === null) throw notFound();
  // Browsers send Origin on cross-site writes; this API is same-origin only.
  if (!isSafeMethod(request.method) && !originAllowed(request, url)) throw forbidden();

  const ctx: Context = { request, env, url, params: match.params, ip: clientIp(request), now: now() };
  const { route } = match;
  if (route.access === "public") return (route.handler as (c: Context) => Promise<Response>)(ctx);

  const auth = await authenticate(request, env, url, ctx.now);
  if (route.access === "admin" && auth.user.role !== "admin") throw forbidden();
  if (route.options.limit) {
    const rule = route.options.limit;
    await consume(env.DB, rule, rule.scope === "user" ? auth.user.id : auth.device.id, ctx.now);
  }
  if (!isSafeMethod(request.method) && !route.options.ownWriteLimit) {
    await consume(env.DB, RULES.writes, auth.device.id, ctx.now);
  }
  const authed: AuthedContext = { ...ctx, auth };
  return (route.handler as (c: AuthedContext) => Promise<Response>)(authed);
}

async function api(request: Request, env: Env, url: URL): Promise<Response> {
  let response: Response;
  try {
    response = await handleApi(request, env, url);
  } catch (error) {
    if (error instanceof ApiError) {
      response = errorResponse(error);
    } else {
      // Only the error's type and message: no request data, and messages never carry secrets.
      const description = error instanceof Error ? `${error.name}: ${error.message}` : "non-Error value thrown";
      console.error(`Unhandled error on ${request.method} ${url.pathname}: ${description}`);
      response = errorResponse(new ApiError(500, "internal"));
    }
  }
  // A WebSocket cannot be rebuilt around new headers, and none of them mean anything for it.
  if (response.webSocket) return response;
  const headers = new Headers(response.headers);
  applyApiHeaders(headers);
  return new Response(response.body, { status: response.status, statusText: response.statusText, headers });
}

async function asset(request: Request, env: Env, url: URL): Promise<Response> {
  const response = await env.ASSETS.fetch(request);
  const headers = new Headers(response.headers);
  headers.set("Content-Security-Policy", contentSecurityPolicy(url));
  for (const [name, value] of Object.entries(ASSET_HEADERS)) headers.set(name, value);
  return new Response(response.body, { status: response.status, statusText: response.statusText, headers });
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const url = new URL(request.url);
    if (url.pathname === "/api" || url.pathname.startsWith("/api/")) return api(request, env, url);
    return asset(request, env, url);
  },
} satisfies ExportedHandler<Env>;
