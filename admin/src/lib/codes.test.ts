import { describe, expect, it } from 'vitest';
import { formatCode, isValidCode, normalizeCode } from './codes';

describe('codes', () => {
  it('accepts any case, with or without the dash or spaces', () => {
    for (const input of ['7KQ4-MZ2P', '7kq4mz2p', ' 7kq4 mz2p ', '7KQ4 - MZ2P', '7kq4–mz2p']) {
      expect(normalizeCode(input)).toBe('7KQ4MZ2P');
      expect(isValidCode(input)).toBe(true);
      expect(formatCode(input)).toBe('7KQ4-MZ2P');
    }
  });

  it('rejects characters outside the alphabet', () => {
    // I, L, O, U, 0 and 1 are left out because they are easy to misread.
    for (const input of ['7KQ4-MZ2I', 'OKQ4-MZ2P', '0KQ4-MZ2P', '1KQ4-MZ2P', 'LKQ4-MZ2P', 'UKQ4-MZ2P', '7KQ4-MZ2!']) {
      expect(isValidCode(input)).toBe(false);
    }
  });

  it('rejects the wrong length', () => {
    expect(isValidCode('7KQ4-MZ2')).toBe(false);
    expect(isValidCode('7KQ4-MZ2PA')).toBe(false);
    expect(isValidCode('')).toBe(false);
  });

  it('leaves incomplete input normalized but unformatted', () => {
    expect(formatCode('7kq4-m')).toBe('7KQ4M');
  });
});
