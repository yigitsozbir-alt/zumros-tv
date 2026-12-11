import { describe, expect, it } from 'vitest';
import { formatCountdown, formatRelative, formatSkew, initial } from './format';
import {
  checkCredential,
  checkNewPassword,
  checkPlaylistUrl,
  checkPosition,
  checkSourceName,
  checkUsername,
  checkXtreamServer,
  trimServer,
} from './validation';

describe('client-side checks mirror the server', () => {
  it('usernames: 3–32 of a-z 0-9 . _ -', () => {
    expect(checkUsername('ada')).toBeNull();
    expect(checkUsername('a.b_c-9')).toBeNull();
    expect(checkUsername('ab')).not.toBeNull();
    expect(checkUsername('Ada')).not.toBeNull();
    expect(checkUsername('a'.repeat(33))).not.toBeNull();
    expect(checkUsername('ada lovelace')).not.toBeNull();
  });

  it('passwords: 10–128 characters and a matching confirmation', () => {
    expect(checkNewPassword('0123456789', '0123456789')).toEqual({});
    expect(checkNewPassword('012345678', '012345678').password).toMatch(/En az 10/);
    expect(checkNewPassword('x'.repeat(129), 'x'.repeat(129)).password).toMatch(/En fazla 128/);
    expect(checkNewPassword('0123456789', '0123456780').confirm).toMatch(/eşleşmiyor/);
    // Characters, not UTF-16 units: ten emoji are ten characters.
    expect(checkNewPassword('🔒'.repeat(10), '🔒'.repeat(10))).toEqual({});
  });

  it('source names: 1–80 characters without control characters', () => {
    expect(checkSourceName('Home playlist')).toBeNull();
    expect(checkSourceName('   ')).not.toBeNull();
    expect(checkSourceName('x'.repeat(81))).not.toBeNull();
    expect(checkSourceName('two\nlines')).not.toBeNull();
  });

  it('playlist URLs: absolute http(s) with a host, at most 2048 characters', () => {
    expect(checkPlaylistUrl('https://example.com/list.m3u8?token=abc')).toBeNull();
    expect(checkPlaylistUrl('http://example.com:8080/get.php')).toBeNull();
    expect(checkPlaylistUrl('ftp://example.com/list.m3u')).not.toBeNull();
    expect(checkPlaylistUrl('example.com/list.m3u')).not.toBeNull();
    expect(checkPlaylistUrl(`https://example.com/${'a'.repeat(2048)}`)).not.toBeNull();
  });

  it('Xtream servers: no query, fragment or user info', () => {
    expect(checkXtreamServer('http://example.com:8080')).toBeNull();
    expect(checkXtreamServer('https://example.com/panel')).toBeNull();
    expect(checkXtreamServer('http://example.com:8080/?x=1')).not.toBeNull();
    expect(checkXtreamServer('http://example.com#top')).not.toBeNull();
    expect(checkXtreamServer('http://user:pass@example.com')).not.toBeNull();
    expect(trimServer(' http://example.com:8080/ ')).toBe('http://example.com:8080');
  });

  it('Xtream credentials: 1–128 characters, no slash', () => {
    expect(checkCredential('demo')).toBeNull();
    expect(checkCredential('')).not.toBeNull();
    expect(checkCredential('a/b')).not.toBeNull();
    expect(checkCredential('x'.repeat(129))).not.toBeNull();
  });

  it('positions: 0–9999', () => {
    expect(checkPosition('0')).toBeNull();
    expect(checkPosition('9999')).toBeNull();
    expect(checkPosition('10000')).not.toBeNull();
    expect(checkPosition('-1')).not.toBeNull();
    expect(checkPosition('1.5')).not.toBeNull();
  });
});

describe('time formatting', () => {
  const now = Date.parse('2026-12-09T12:00:00Z');
  it('says relative times in words', () => {
    expect(formatRelative(now - 10_000, now)).toBe('az önce');
    expect(formatRelative(now - 5 * 60_000, now)).toBe('5 dakika önce');
    expect(formatRelative(now - 3 * 3_600_000, now)).toBe('3 saat önce');
    expect(formatRelative(now - 24 * 3_600_000, now)).toBe('dün');
    expect(formatRelative(now + 10 * 60_000, now)).toBe('10 dakika sonra');
  });

  it('counts down in minutes and seconds', () => {
    expect(formatCountdown(600_000)).toBe('10:00');
    expect(formatCountdown(61_500)).toBe('1:02');
    expect(formatCountdown(-5)).toBe('0:00');
  });

  it('names clock differences with Turkish units', () => {
    expect(formatSkew(2_400)).toBe('2 sn');
    expect(formatSkew(-3 * 60_000)).toBe('3 dk');
    expect(formatSkew(2 * 3_600_000)).toBe('2 sa');
  });
});

describe('initials', () => {
  it('capitalises the Turkish way, so a name starting with i gets İ', () => {
    expect(initial('ipek')).toBe('İ');
    expect(initial('ılgın')).toBe('I');
    expect(initial('Zümra')).toBe('Z');
    expect(initial('')).toBe('?');
  });
});
