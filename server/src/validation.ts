import { fromBase64 } from "./crypto";
import { type FieldErrors, type FieldReason, type JsonObject, isObject, validationFailed } from "./http";

/** Collects field errors so one response can name every invalid field. */
export class Fields {
  private readonly errors: FieldErrors = {};

  add(path: string, reason: FieldReason): void {
    if (!(path in this.errors)) this.errors[path] = reason;
  }

  get failed(): boolean {
    return Object.keys(this.errors).length > 0;
  }

  /** Throws `validation_failed` naming every collected field, if there is any. */
  check(): void {
    if (this.failed) throw validationFailed({ ...this.errors });
  }

  /** After `check()`, a validated value is only missing if a validator forgot to record why. */
  unreachable(): never {
    throw new Error("A validator returned no value without recording an error");
  }
}

// C0/C1 controls, line/paragraph separators and bidi overrides, which can disguise text in the panel.
const CONTROL = /[\p{Cc}\u2028\u2029\u202A-\u202E\u2066-\u2069]/u;

/** Free text from devices is kept but cannot carry line breaks or bidi tricks into the panel. */
export function replaceControls(text: string): string {
  return text.replace(new RegExp(CONTROL.source, "gu"), " ");
}

export function codePointLength(text: string): number {
  let length = 0;
  for (const _ of text) length++;
  return length;
}

export interface TextRule {
  min?: number;
  max: number;
  /** Refuse control characters (default true). */
  noControl?: boolean;
  pattern?: RegExp;
}

/** Validates a present value as text; returns `undefined` after recording an error. */
export function checkText(value: unknown, path: string, fields: Fields, rule: TextRule): string | undefined {
  if (typeof value !== "string") {
    fields.add(path, "invalid");
    return undefined;
  }
  const min = rule.min ?? 1;
  const length = codePointLength(value);
  if (length === 0 && min > 0) {
    fields.add(path, "required");
    return undefined;
  }
  if (length < min) {
    fields.add(path, "too_short");
    return undefined;
  }
  if (length > rule.max) {
    fields.add(path, "too_long");
    return undefined;
  }
  if ((rule.noControl ?? true) && CONTROL.test(value)) {
    fields.add(path, "invalid");
    return undefined;
  }
  if (rule.pattern && !rule.pattern.test(value)) {
    fields.add(path, "invalid");
    return undefined;
  }
  return value;
}

export function requiredText(body: JsonObject, key: string, fields: Fields, rule: TextRule, path = key): string | undefined {
  const value = body[key];
  if (value === undefined || value === null) {
    fields.add(path, "required");
    return undefined;
  }
  return checkText(value, path, fields, rule);
}

/** `undefined` when absent; an explicit `null` is invalid (a field cannot be cleared this way). */
export function optionalText(body: JsonObject, key: string, fields: Fields, rule: TextRule, path = key): string | undefined {
  const value = body[key];
  if (value === undefined) return undefined;
  return checkText(value, path, fields, rule);
}

export function checkInteger(value: unknown, path: string, fields: Fields, min: number, max: number): number | undefined {
  if (typeof value !== "number" || !Number.isSafeInteger(value) || value < min || value > max) {
    fields.add(path, "invalid");
    return undefined;
  }
  return value;
}

export function requiredInteger(body: JsonObject, key: string, fields: Fields, min: number, max: number, path = key): number | undefined {
  const value = body[key];
  if (value === undefined || value === null) {
    fields.add(path, "required");
    return undefined;
  }
  return checkInteger(value, path, fields, min, max);
}

export function optionalInteger(body: JsonObject, key: string, fields: Fields, min: number, max: number, path = key): number | undefined {
  const value = body[key];
  if (value === undefined) return undefined;
  return checkInteger(value, path, fields, min, max);
}

export function optionalBoolean(body: JsonObject, key: string, fields: Fields, path = key): boolean | undefined {
  const value = body[key];
  if (value === undefined) return undefined;
  if (typeof value !== "boolean") {
    fields.add(path, "invalid");
    return undefined;
  }
  return value;
}

export function requiredEnum<T extends string>(
  body: JsonObject,
  key: string,
  allowed: readonly T[],
  fields: Fields,
  path = key,
): T | undefined {
  const value = body[key];
  if (value === undefined || value === null) {
    fields.add(path, "required");
    return undefined;
  }
  if (typeof value !== "string" || !(allowed as readonly string[]).includes(value)) {
    fields.add(path, "invalid");
    return undefined;
  }
  return value as T;
}

export function optionalEnum<T extends string>(
  body: JsonObject,
  key: string,
  allowed: readonly T[],
  fields: Fields,
  path = key,
): T | undefined {
  if (body[key] === undefined) return undefined;
  return requiredEnum(body, key, allowed, fields, path);
}

/** A nested object field; `undefined` when absent, after recording `invalid` when not an object. */
export function optionalObject(body: JsonObject, key: string, fields: Fields, path = key): JsonObject | undefined {
  const value = body[key];
  if (value === undefined) return undefined;
  if (!isObject(value)) {
    fields.add(path, "invalid");
    return undefined;
  }
  return value;
}

export function requiredObject(body: JsonObject, key: string, fields: Fields, path = key): JsonObject | undefined {
  if (body[key] === undefined || body[key] === null) {
    fields.add(path, "required");
    return undefined;
  }
  return optionalObject(body, key, fields, path);
}

// ---- Domain rules (docs/api.md) ----

export const USERNAME = /^[a-z0-9._-]{3,32}$/;

/** Usernames are compared lowercase; returns the normalized name. */
export function requiredUsername(body: JsonObject, fields: Fields, key = "username"): string | undefined {
  const value = body[key];
  if (value === undefined || value === null) {
    fields.add(key, "required");
    return undefined;
  }
  if (typeof value !== "string") {
    fields.add(key, "invalid");
    return undefined;
  }
  const name = value.toLowerCase();
  if (name.length === 0) fields.add(key, "required");
  else if (name.length < 3) fields.add(key, "too_short");
  else if (name.length > 32) fields.add(key, "too_long");
  else if (!USERNAME.test(name)) fields.add(key, "invalid");
  else return name;
  return undefined;
}

export const DISPLAY_NAME: TextRule = { min: 1, max: 60 };
export const DEVICE_NAME: TextRule = { min: 1, max: 60 };
export const APP_VERSION: TextRule = { min: 1, max: 32 };

export const MIN_ITERATIONS = 600_000;
export const MAX_ITERATIONS = 10_000_000;

export interface PasswordSetup {
  salt: string;
  iterations: number;
  authKey: Uint8Array;
}

/** A base64 field that must decode to exactly `length` bytes. */
export function checkKeyBytes(value: unknown, path: string, fields: Fields, length: number): Uint8Array | undefined {
  if (value === undefined || value === null) {
    fields.add(path, "required");
    return undefined;
  }
  const bytes = typeof value === "string" ? fromBase64(value) : null;
  if (bytes === null || bytes.byteLength !== length) {
    fields.add(path, "invalid");
    return undefined;
  }
  return bytes;
}

export function requiredPasswordSetup(body: JsonObject, key: string, fields: Fields): PasswordSetup | undefined {
  const setup = requiredObject(body, key, fields);
  if (setup === undefined) return undefined;
  const salt = checkKeyBytes(setup.salt, `${key}.salt`, fields, 16);
  const iterations = requiredInteger(setup, "iterations", fields, MIN_ITERATIONS, MAX_ITERATIONS, `${key}.iterations`);
  const authKey = checkKeyBytes(setup.authKey, `${key}.authKey`, fields, 32);
  if (salt === undefined || iterations === undefined || authKey === undefined) return undefined;
  return { salt: setup.salt as string, iterations, authKey };
}

export type Platform = "android-tv" | "android-phone" | "web";
export type Client = "android" | "web";

export interface DeviceInfo {
  name: string;
  platform: Platform;
  appVersion: string | null;
}

/** DeviceInfo; an Android client must say which kind of device it is, a web client is always `web`. */
export function requiredDeviceInfo(body: JsonObject, fields: Fields, client: Client | undefined): DeviceInfo | undefined {
  const device = requiredObject(body, "device", fields);
  if (device === undefined) return undefined;
  const name = requiredText(device, "name", fields, DEVICE_NAME, "device.name");
  const appVersion = optionalText(device, "appVersion", fields, APP_VERSION, "device.appVersion");
  let platform: Platform | undefined = "web";
  if (client !== "web") {
    platform = requiredEnum(device, "platform", ["android-tv", "android-phone"] as const, fields, "device.platform");
  }
  if (name === undefined || platform === undefined) return undefined;
  return { name, platform, appVersion: appVersion ?? null };
}

/** Query parameter `limit`: 1–`max`, default `fallback`. */
export function queryLimit(url: URL, fields: Fields, fallback: number, max: number): number {
  const raw = url.searchParams.get("limit");
  if (raw === null || raw === "") return fallback;
  if (!/^\d{1,4}$/.test(raw) || Number(raw) < 1 || Number(raw) > max) {
    fields.add("limit", "invalid");
    return fallback;
  }
  return Number(raw);
}

/** Query parameter `before`: a positive integer id, as returned in `nextBefore`. */
export function queryBefore(url: URL, fields: Fields): number | undefined {
  const raw = url.searchParams.get("before");
  if (raw === null || raw === "") return undefined;
  if (!/^[1-9]\d{0,15}$/.test(raw) || !Number.isSafeInteger(Number(raw))) {
    fields.add("before", "invalid");
    return undefined;
  }
  return Number(raw);
}
