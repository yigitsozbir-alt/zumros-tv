import type { Auth } from "./auth";
import type { Env } from "./env";
import type { RateRule } from "./ratelimit";

export interface Context {
  request: Request;
  env: Env;
  url: URL;
  params: Record<string, string>;
  ip: string;
  now: number;
}

export interface AuthedContext extends Context {
  auth: Auth;
}

export type Access = "public" | "user" | "admin";

export interface RouteOptions {
  /** A route-specific limit, counted before the handler runs. */
  limit?: RateRule;
  /** Exempt from the general limit on authenticated writes (it has its own). */
  ownWriteLimit?: boolean;
}

type PublicHandler = (ctx: Context) => Promise<Response>;
type AuthedHandler = (ctx: AuthedContext) => Promise<Response>;

export interface Route {
  method: string;
  segments: string[];
  access: Access;
  options: RouteOptions;
  handler: PublicHandler | AuthedHandler;
}

export interface Match {
  route: Route;
  params: Record<string, string>;
}

/** Path patterns are literal segments and `:name` parameters, matched exactly. */
export class Router {
  private readonly routes: Route[] = [];

  public(method: string, path: string, handler: PublicHandler, options: RouteOptions = {}): this {
    return this.add(method, path, "public", handler, options);
  }

  user(method: string, path: string, handler: AuthedHandler, options: RouteOptions = {}): this {
    return this.add(method, path, "user", handler, options);
  }

  admin(method: string, path: string, handler: AuthedHandler, options: RouteOptions = {}): this {
    return this.add(method, path, "admin", handler, options);
  }

  private add(method: string, path: string, access: Access, handler: PublicHandler | AuthedHandler, options: RouteOptions): this {
    this.routes.push({ method, segments: path.split("/").filter(Boolean), access, options, handler });
    return this;
  }

  match(method: string, path: string): Match | null {
    const segments = path.split("/").filter(Boolean);
    for (const route of this.routes) {
      if (route.method !== method || route.segments.length !== segments.length) continue;
      const params: Record<string, string> = {};
      let ok = true;
      for (let i = 0; i < segments.length; i++) {
        const pattern = route.segments[i] as string;
        const actual = segments[i] as string;
        if (pattern.startsWith(":")) {
          let value: string;
          try {
            value = decodeURIComponent(actual);
          } catch {
            ok = false;
            break;
          }
          params[pattern.slice(1)] = value;
        } else if (pattern !== actual) {
          ok = false;
          break;
        }
      }
      if (ok) return { route, params };
    }
    return null;
  }
}
