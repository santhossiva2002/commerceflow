import { defineConfig } from '@playwright/test';
export default defineConfig({
  testDir: './tests',
  timeout: 60000,
  expect: { timeout: 10000 },
  fullyParallel: false,
  workers: 1,
  retries: 0,
  reporter: 'list',
  use: { baseURL: 'http://localhost:18081', channel: process.env.PLAYWRIGHT_CHANNEL || undefined, headless: true, screenshot: 'off', trace: 'off', video: 'off' },
});
