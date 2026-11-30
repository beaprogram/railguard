import { defineConfig } from '@playwright/test';

export default defineConfig({
  testDir: './e2e',
  workers: 1,
  retries: 0,
  reporter: 'list',
  use: {
    baseURL: process.env['RAILGUARD_URL'] ?? 'http://127.0.0.1:8093',
    browserName: 'chromium',
    trace: 'retain-on-failure',
  },
});
