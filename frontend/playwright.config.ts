import { defineConfig, devices } from '@playwright/test';

export default defineConfig({
  testDir:'./tests/browser',
  timeout:120_000,
  expect:{timeout:15_000},
  workers:1,
  use:{...devices['Desktop Chrome'],baseURL:process.env.FLOWFORGE_E2E_URL ?? 'http://127.0.0.1:5173',
    channel:process.env.FLOWFORGE_BROWSER_CHANNEL, screenshot:'off'},
});
