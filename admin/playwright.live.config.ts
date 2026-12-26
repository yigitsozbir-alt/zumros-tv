import { defineConfig } from '@playwright/test';

/**
 * Two people in two browsers against a real local Worker, started with
 * tools/integration/local-server.sh (its output gives the two variables). Nothing is faked:
 * accounts, sources, friends, invitations and the room's WebSocket are the server's own.
 */
export default defineConfig({
  testDir: 'e2e-live',
  outputDir: 'test-results-live',
  workers: 1,
  forbidOnly: true,
  reporter: 'list',
  timeout: 240_000,
  expect: { timeout: 15_000 },
  use: {
    // `localhost` rather than an address: browsers keep a Secure cookie there without TLS.
    baseURL: (process.env.ZUMROS_IT_BASE_URL ?? '').replace('127.0.0.1', 'localhost'),
    browserName: 'chromium',
    colorScheme: 'dark',
    locale: 'tr-TR',
    timezoneId: 'Europe/Istanbul',
    trace: 'off',
  },
});
