import { S } from '../strings';

/** Client-side checks that mirror the server's (docs/api.md §2.3, §5.4). Each returns a message or null. */

export type Errors = Record<string, string>;

const CONTROL = /[\u0000-\u001F\u007F-\u009F]/;

export const hasControlCharacters = (value: string): boolean => CONTROL.test(value);

export function checkUsername(value: string): string | null {
  if (!value) return S.validation.required;
  return /^[a-z0-9._-]{3,32}$/.test(value) ? null : S.validation.username;
}

export function checkDisplayName(value: string): string | null {
  if (!value.trim()) return S.validation.required;
  if (value.length > 60 || hasControlCharacters(value)) return S.validation.displayName;
  return null;
}

export function checkSourceName(value: string): string | null {
  if (!value.trim()) return S.validation.required;
  if (value.length > 80 || hasControlCharacters(value)) return S.validation.sourceName;
  return null;
}

/** Password length counts characters (code points); the server never sees the password. */
export function checkNewPassword(password: string, confirm: string): { password?: string; confirm?: string } {
  const length = [...password].length;
  if (!password) return { password: S.validation.required };
  if (length < 10) return { password: S.validation.passwordTooShort };
  if (length > 128) return { password: S.validation.passwordTooLong };
  if (!confirm) return { confirm: S.validation.required };
  if (password !== confirm) return { confirm: S.validation.passwordMismatch };
  return {};
}

function parseHttpUrl(value: string): URL | null {
  if (!/^https?:\/\//i.test(value)) return null;
  try {
    const url = new URL(value);
    if ((url.protocol !== 'http:' && url.protocol !== 'https:') || !url.hostname) return null;
    return url;
  } catch {
    return null;
  }
}

export function checkPlaylistUrl(value: string): string | null {
  if (!value) return S.validation.required;
  if (value.length > 2048) return S.validation.tooLongMax(2048);
  if (hasControlCharacters(value) || /\s/.test(value)) return S.validation.url;
  return parseHttpUrl(value) ? null : S.validation.url;
}

export function checkXtreamServer(value: string): string | null {
  if (!value) return S.validation.required;
  if (value.length > 512) return S.validation.tooLongMax(512);
  if (hasControlCharacters(value) || /[\s?#]/.test(value)) return S.validation.xtreamServer;
  const url = parseHttpUrl(value);
  if (!url || url.username || url.password || /^[a-z]+:\/\/[^/]*@/i.test(value)) return S.validation.xtreamServer;
  return null;
}

/** The server stores the address without a trailing slash. */
export function trimServer(value: string): string {
  return value.trim().replace(/\/+$/, '');
}

export function checkCredential(value: string): string | null {
  if (!value) return S.validation.required;
  if (value.length > 128 || value.includes('/') || hasControlCharacters(value)) return S.validation.credential;
  return null;
}

export function checkPosition(value: string): string | null {
  if (!/^\d{1,4}$/.test(value.trim())) return S.validation.position;
  return null;
}

/** Drops fields without an error. */
export function compact(errors: Record<string, string | null | undefined>): Errors {
  const result: Errors = {};
  for (const [key, value] of Object.entries(errors)) if (value) result[key] = value;
  return result;
}
