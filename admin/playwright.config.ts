import { defineConfig } from '@playwright/test';

const PORT = 4173;

/**
 * Responsive checks against the production build, served by `vite preview` with the
 * panel's Content-Security-Policy. The API is faked in the spec with `page.route`.
 * Uses the browsers already installed on the machine (PLAYWRIGHT_BROWSERS_PATH).
 */
export default defineConfig({
  testDir: 'e2e',
  outputDir: 'test-results',
  fullyParallel: true,
  forbidOnly: true,
  reporter: 'list',
  use: {
    baseURL: `http://127.0.0.1:${PORT}`,
    browserName: 'chromium',
    colorScheme: 'dark',
    locale: 'en-GB',
    trace: 'off',
  },
  projects: [
    { name: 'mobile', use: { viewport: { width: 375, height: 812 }, hasTouch: true } },
    { name: 'desktop', use: { viewport: { width: 1440, height: 900 } } },
  ],
  webServer: {
    command: `npx vite preview --host 127.0.0.1 --port ${PORT} --strictPort`,
    url: `http://127.0.0.1:${PORT}`,
    reuseExistingServer: false,
    timeout: 30_000,
  },
});
