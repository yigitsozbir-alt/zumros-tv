import type { Kdf, PasswordSetup } from './types';

/** docs/api.md §2.1: clients use exactly this today. */
export const PASSWORD_ITERATIONS = 600_000;
export const SALT_BYTES = 16;
export const KEY_BYTES = 32;
export const KDF_ALGORITHM = 'PBKDF2-HMAC-SHA256';

export function bytesToBase64(bytes: Uint8Array): string {
  let binary = '';
  for (let i = 0; i < bytes.length; i += 0x8000) {
    binary += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
  }
  return btoa(binary);
}

export function base64ToBytes(base64: string): Uint8Array<ArrayBuffer> {
  const binary = atob(base64);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes;
}

function subtle(): SubtleCrypto {
  const value = globalThis.crypto?.subtle;
  if (!value) {
    const error = new Error('Web Crypto is not available.');
    error.name = 'CryptoUnavailable';
    throw error;
  }
  return value;
}

/** `PBKDF2-HMAC-SHA256(password UTF-8, salt, iterations, 32 bytes)`, base64 with padding. */
export async function deriveAuthKey(
  password: string,
  salt: Uint8Array<ArrayBuffer> | string,
  iterations: number,
): Promise<string> {
  const saltBytes = typeof salt === 'string' ? base64ToBytes(salt) : salt;
  const crypto = subtle();
  const key = await crypto.importKey('raw', new TextEncoder().encode(password), 'PBKDF2', false, ['deriveBits']);
  const bits = await crypto.deriveBits(
    { name: 'PBKDF2', hash: 'SHA-256', salt: saltBytes, iterations },
    key,
    KEY_BYTES * 8,
  );
  return bytesToBase64(new Uint8Array(bits));
}

/** The key for signing in, with the parameters `/auth/prelogin` returned. */
export function deriveForLogin(password: string, kdf: Kdf): Promise<string> {
  if (kdf.algorithm !== KDF_ALGORITHM || !Number.isInteger(kdf.iterations) || kdf.iterations < 1) {
    const error = new Error(`Unsupported KDF ${kdf.algorithm}`);
    error.name = 'UnsupportedKdf';
    return Promise.reject(error);
  }
  return deriveAuthKey(password, kdf.salt, kdf.iterations);
}

/** A new `PasswordSetup` with a fresh random salt, for setup, invites and password changes. */
export async function createPasswordSetup(password: string): Promise<PasswordSetup> {
  const salt = new Uint8Array(SALT_BYTES);
  globalThis.crypto.getRandomValues(salt);
  const authKey = await deriveAuthKey(password, salt, PASSWORD_ITERATIONS);
  return { salt: bytesToBase64(salt), iterations: PASSWORD_ITERATIONS, authKey };
}
