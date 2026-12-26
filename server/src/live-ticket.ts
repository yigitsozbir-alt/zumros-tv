import { bytesEqual, fromHex, hmac, toHex } from "./crypto";
import type { Env } from "./env";
import { pepperKey } from "./secrets";

/**
 * A page's way into a room's WebSocket. Safari can leave the session cookie out of a WebSocket
 * request, so the page fetches a ticket over HTTP first and offers it as a subprotocol, which
 * keeps it out of addresses and logs. A ticket names one room and one signed-in browser and
 * lasts half a minute; the session and the seat are still looked up when it is used.
 */
export const LIVE_PROTOCOL = "zumros.room.v1";

const TICKET_MS = 30_000;
const TICKET = /^ticket\.([0-9a-f-]{36})\.([0-9a-f-]{36})\.(\d{13})\.([0-9a-f]{64})$/;

async function sign(env: Env, claim: string): Promise<Uint8Array> {
  return hmac(await pepperKey(env), `live-ticket:${claim}`);
}

export async function newLiveTicket(env: Env, roomId: string, deviceId: string, now: number) {
  const expiresAt = now + TICKET_MS;
  const claim = `${roomId}.${deviceId}.${expiresAt}`;
  return { ticket: `ticket.${claim}.${toHex(await sign(env, claim))}`, expiresAt };
}

/** What a page offered beside the protocol's name, or null when the request offers no protocol. */
export function offeredTicket(request: Request): string | null {
  const offered = request.headers.get("Sec-WebSocket-Protocol")?.split(",").map((p) => p.trim());
  if (offered === undefined) return null;
  return offered.find((p) => p !== LIVE_PROTOCOL) ?? "";
}

/** The device a ticket was made for, or null when it is not good for this room now. */
export async function ticketDevice(env: Env, ticket: string, roomId: string, now: number): Promise<string | null> {
  const match = TICKET.exec(ticket);
  if (match === null) return null;
  const [, room, device, expiresAt, mac] = match as unknown as [string, string, string, string, string];
  if (!bytesEqual(await sign(env, `${room}.${device}.${expiresAt}`), fromHex(mac))) return null;
  return room === roomId && now < Number(expiresAt) ? device : null;
}
