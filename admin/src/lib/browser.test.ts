import { describe, expect, it } from 'vitest';
import { browserDeviceName } from './browser';

describe('this browser’s name in the device list', () => {
  it('puts the system first, the way Turkish says it', () => {
    expect(browserDeviceName('Mozilla/5.0 (X11; Linux x86_64; rv:140.0) Gecko/20100101 Firefox/140.0')).toBe(
      'Linux üzerinde Firefox',
    );
    expect(
      browserDeviceName(
        'Mozilla/5.0 (iPhone; CPU iPhone OS 18_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.5 Mobile/15E148 Safari/604.1',
      ),
    ).toBe('iOS üzerinde Safari');
  });

  it('falls back to a plain name', () => {
    expect(browserDeviceName('SomeAgent/1.0')).toBe('Web tarayıcısı');
  });
});
