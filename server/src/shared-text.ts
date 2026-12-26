import type { JsonObject } from "./http";
import { type Fields, codePointLength, replaceControls } from "./validation";

// What people write is shown to others, so it may carry no address and no credential: a stream
// address with its account in it would hand somebody's subscription to the whole room.
const ADDRESS =
  /:\/\/|\bwww\.|\b(?:user(?:name)?|pass(?:word)?|token)\s*=|\b[a-z0-9-]+(?:\.[a-z0-9-]+)+(?::\d+|\/)|\b\d{1,3}(?:\.\d{1,3}){3}\b/i;
/** In a channel's name or id, a long number is an account or stream number. */
const LONG_NUMBER = /\d{8}/;
const TVG_ID = /^[A-Za-z0-9._+-]{1,64}(?:@[A-Za-z0-9]{1,32})?$/;

export const REACTIONS: readonly string[] = ["👍", "❤️", "😂", "😮", "😢", "👏", "🔥", "⚽"];

export interface RoomChannel {
  name: string;
  tvgId?: string;
}

function sharedText(body: JsonObject, key: string, max: number, fields: Fields): string | undefined {
  const value = body[key];
  if (value === undefined || value === null) return void fields.add(key, "required");
  if (typeof value !== "string" || !value.isWellFormed()) return void fields.add(key, "invalid");
  const text = replaceControls(value).normalize("NFC").trim();
  if (text === "") return void fields.add(key, "required");
  if (codePointLength(text) > max) return void fields.add(key, "too_long");
  if (ADDRESS.test(text)) return void fields.add(key, "not_allowed");
  return text;
}

/** Names are stored, and the database refuses "www." inside a word too (migrations/0004_social.sql). */
const STORED_ADDRESS = /www\./i;

function storedName(body: JsonObject, max: number, fields: Fields): string | undefined {
  const name = sharedText(body, "name", max, fields);
  if (name !== undefined && STORED_ADDRESS.test(name)) return void fields.add("name", "not_allowed");
  return name;
}

export const roomName = (body: JsonObject, fields: Fields) => storedName(body, 40, fields);
export const chatText = (body: JsonObject, fields: Fields) => sharedText(body, "text", 500, fields);

/** A channel as a room may know it: its name and, optionally, its tvg-id. Nothing else. */
export function roomChannel(body: JsonObject, fields: Fields): RoomChannel | undefined {
  const name = storedName(body, 80, fields);
  if (name !== undefined && LONG_NUMBER.test(name)) return void fields.add("name", "not_allowed");
  const tvgId = body.tvgId;
  if (tvgId !== undefined) {
    if (typeof tvgId !== "string" || !TVG_ID.test(tvgId)) return void fields.add("tvgId", "invalid");
    if (ADDRESS.test(tvgId) || STORED_ADDRESS.test(tvgId) || LONG_NUMBER.test(tvgId)) return void fields.add("tvgId", "not_allowed");
  }
  return name === undefined ? undefined : { name, ...(tvgId === undefined ? {} : { tvgId }) };
}

/** Refuses every key a message does not know, so a client that sends an address is noticed. */
export function onlyKeys(body: JsonObject, allowed: readonly string[], fields: Fields): void {
  for (const key of Object.keys(body)) if (!allowed.includes(key)) fields.add(key.slice(0, 40), "not_allowed");
}
