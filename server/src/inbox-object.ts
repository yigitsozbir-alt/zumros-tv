import { DurableObject } from "cloudflare:workers";
import { now } from "./clock";
import type { Env } from "./env";
import { CLOSE, openSockets, send, signedInDevices } from "./live";

const MAX_DEVICES = 8;

interface Line {
  deviceId: string;
  at: number;
}

/**
 * One account's devices while the app is on their screens. It tells them that something is new and
 * never what: each asks for that over the API, whose checks decide what it gets. Nothing is stored.
 */
export class InboxObject extends DurableObject<Env> {
  constructor(ctx: DurableObjectState, env: Env) {
    super(ctx, env);
    // Answered without waking the object: a device that only listens costs nothing.
    ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair("ping", "pong"));
  }

  /** Only the Worker can call this, with a device whose session it has checked. */
  override async fetch(request: Request): Promise<Response> {
    const deviceId = request.headers.get("X-Inbox-Device") ?? "";
    const others = openSockets(this.ctx).sort((a, b) => lineOf(a).at - lineOf(b).at);
    const { 0: client, 1: server } = new WebSocketPair();
    this.ctx.acceptWebSocket(server);
    server.serializeAttachment({ deviceId, at: now() } satisfies Line);
    // A device's earlier connection is one that its network lost; then the oldest make way.
    const kept = others.filter((ws) => lineOf(ws).deviceId !== deviceId);
    const oldest = kept.slice(0, Math.max(0, kept.length - MAX_DEVICES + 1));
    for (const ws of others) if (!kept.includes(ws) || oldest.includes(ws)) ws.close(CLOSE.replaced, "replaced");
    send(server, { type: "hello" });
    return new Response(null, { status: 101, webSocket: client });
  }

  /** What this account would be answered has changed; the device that changed it knows already. */
  async changed(by: string): Promise<void> {
    await this.check();
    for (const ws of openSockets(this.ctx)) if (lineOf(ws).deviceId !== by) send(ws, { type: "changed" });
  }

  /** Ends the connections of devices that are signed out by now. */
  async check(): Promise<void> {
    const sockets = openSockets(this.ctx);
    const signedIn = await signedInDevices(this.env.DB, sockets.map((ws) => lineOf(ws).deviceId), now());
    for (const ws of sockets) if (!signedIn.has(lineOf(ws).deviceId)) ws.close(CLOSE.session, "unauthorized");
  }

  override async webSocketMessage(ws: WebSocket): Promise<void> {
    ws.close(1003, "nothing_to_say");
  }
}

function lineOf(ws: WebSocket): Line {
  return ws.deserializeAttachment() as Line;
}
