import { pbkdf2Sync } from 'node:crypto';
import { describe, expect, it } from 'vitest';
import {
  base64ToBytes,
  bytesToBase64,
  createPasswordSetup,
  deriveAuthKey,
  deriveForLogin,
  PASSWORD_ITERATIONS,
} from './crypto';

/** Node's own PBKDF2, computed independently of the Web Crypto code under test. */
const reference = (password: string, salt: Buffer, iterations: number) =>
  pbkdf2Sync(Buffer.from(password, 'utf8'), salt, iterations, 32, 'sha256').toString('base64');

describe('deriveAuthKey', () => {
  it('matches PBKDF2-HMAC-SHA256 with the contract parameters (600 000 iterations, 32 bytes)', async () => {
    const salt = Buffer.from('000102030405060708090a0b0c0d0e0f', 'hex');
    const password = 'correct horse battery staple';
    const expected = reference(password, salt, 600_000);

    const key = await deriveAuthKey(password, salt.toString('base64'), 600_000);

    expect(key).toBe(expected);
    expect(key).toHaveLength(44);
    expect(key.endsWith('=')).toBe(true);
    expect(base64ToBytes(key)).toHaveLength(32);
  });

  it('encodes the password as UTF-8', async () => {
    const salt = Buffer.from('ffeeddccbbaa99887766554433221100', 'hex');
    const password = 'Şifre ğüç 密码 🔒';
    expect(await deriveAuthKey(password, new Uint8Array(salt), 1000)).toBe(reference(password, salt, 1000));
  });

  it('takes the salt as bytes or base64 alike', async () => {
    const salt = Buffer.from('0f0e0d0c0b0a09080706050403020100', 'hex');
    const fromBytes = await deriveAuthKey('a password', new Uint8Array(salt), 1000);
    const fromBase64 = await deriveAuthKey('a password', salt.toString('base64'), 1000);
    expect(fromBytes).toBe(fromBase64);
  });
});

describe('createPasswordSetup', () => {
  it('uses a fresh 16-byte salt, exactly 600 000 iterations and a key derived from that salt', async () => {
    const setup = await createPasswordSetup('a long enough password');

    expect(setup.iterations).toBe(600_000);
    expect(PASSWORD_ITERATIONS).toBe(600_000);
    expect(base64ToBytes(setup.salt)).toHaveLength(16);
    expect(setup.salt).toHaveLength(24);
    expect(setup.authKey).toBe(reference('a long enough password', Buffer.from(setup.salt, 'base64'), 600_000));
  });

  it('never reuses a salt', async () => {
    const salts = new Set<string>();
    for (let i = 0; i < 3; i++) salts.add((await createPasswordSetup('another password!')).salt);
    expect(salts.size).toBe(3);
  });
});

describe('deriveForLogin', () => {
  it('uses the parameters prelogin returned', async () => {
    const kdf = { algorithm: 'PBKDF2-HMAC-SHA256', iterations: 1000, salt: 'AAECAwQFBgcICQoLDA0ODw==' };
    expect(await deriveForLogin('pw-for-login', kdf)).toBe(
      reference('pw-for-login', Buffer.from(kdf.salt, 'base64'), 1000),
    );
  });

  it('refuses an algorithm it does not implement', async () => {
    await expect(deriveForLogin('pw', { algorithm: 'argon2id', iterations: 3, salt: 'AAAA' })).rejects.toMatchObject({
      name: 'UnsupportedKdf',
    });
  });
});

describe('base64', () => {
  it('round-trips every byte value with padding', () => {
    const bytes = new Uint8Array(256).map((_, i) => i);
    const text = bytesToBase64(bytes);
    expect(text).toBe(Buffer.from(bytes).toString('base64'));
    expect(base64ToBytes(text)).toEqual(bytes);
  });
});
