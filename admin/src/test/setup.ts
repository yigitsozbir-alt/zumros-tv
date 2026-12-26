import '@testing-library/jest-dom/vitest';
import { cleanup } from '@testing-library/react';
import { webcrypto } from 'node:crypto';
import { afterEach, expect, vi } from 'vitest';
import { takeInstalledFakes } from './fakeApi';

if (!globalThis.crypto?.subtle) {
  Object.defineProperty(globalThis, 'crypto', { value: webcrypto, configurable: true });
}

// jsdom has no media queries: none matches, as on a computer with a mouse.
if (!window.matchMedia) {
  window.matchMedia = (query) => ({ matches: false, media: query }) as MediaQueryList;
}

afterEach(() => {
  cleanup();
  for (const fake of takeInstalledFakes()) {
    // The CSRF rule of docs/api.md §2.2: no state-changing request may go without the header.
    for (const request of fake.requests) {
      if (request.method !== 'GET' && request.method !== 'HEAD') {
        expect(request.headers.get('X-Zumros-Csrf'), `${request.method} ${request.path} without CSRF header`).toBe('1');
      }
      expect(request.credentials, `${request.method} ${request.path} credentials`).toBe('same-origin');
    }
    expect(fake.unhandled, 'requests the test did not expect').toEqual([]);
  }
  vi.unstubAllGlobals();
  window.history.replaceState(null, '', '/');
  document.body.classList.remove('is-scroll-locked');
});
