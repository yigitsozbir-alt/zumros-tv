import { ApiError } from "./http";
import { ANDROID_IDLE_MS } from "./model";

/** Why the server ended a live connection; the clients act on these (docs/api.md §4.5 and §4.6). */
export const CLOSE = { session: 4401, notMember: 4404, replaced: 4408, closed: 4409, tooMany: 4429 } as const;

/** Those of these devices whose session still stands. */
export async function signedInDevices(db: D1Database, deviceIds: Iterable<string>, at: number): Promise<Set<string>> {
  const ids = [...new Set(deviceIds)];
  if (ids.length === 0) return new Set();
  const { results } = await db
    .prepare(
      `SELECT d.id FROM devices d JOIN users u ON u.id = d.user_id
       WHERE d.id IN (${ids.map((_, i) => `?${i + 3}`).join(", ")}) AND d.revoked_at IS NULL AND u.disabled = 0
         AND ((d.platform = 'web' AND d.expires_at > ?1) OR (d.platform <> 'web' AND d.last_seen_at > ?2))`,
    )
    .bind(at, at - ANDROID_IDLE_MS, ...ids)
    .all<{ id: string }>();
  return new Set(results.map((row) => row.id));
}

export function openSockets(ctx: DurableObjectState): WebSocket[] {
  return ctx.getWebSockets().filter((ws) => ws.readyState === WebSocket.OPEN);
}

export function send(ws: WebSocket, message: unknown): void {
  try {
    ws.send(JSON.stringify(message));
  } catch {
    // Closed meanwhile; its close event follows.
  }
}

export function requireWebSocket(request: Request): void {
  if (request.headers.get("Upgrade")?.toLowerCase() === "websocket") return;
  throw new ApiError(426, "upgrade_required", undefined, undefined, undefined, { Upgrade: "websocket" });
}

/** A missed notice only delays what it is about, so the request it belongs to goes on. */
export async function notice(whom: string, telling: () => Promise<void>): Promise<void> {
  try {
    await telling();
  } catch (error) {
    console.error(`${whom} was not told about a change: ${error instanceof Error ? error.name : "unknown error"}`);
  }
}
