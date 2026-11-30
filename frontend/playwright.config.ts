import { defineConfig } from '@playwright/test';

/**
 * E2E against the running dev stack (Vite :5173 → Spring Boot :8080 proxy).
 * Start both before running; or set BASE_URL to point elsewhere.
 * Run: npm run test:e2e
 */
export default defineConfig({
  testDir: './e2e',
  timeout: 120_000,
  retries: 0,
  workers: 1, // shared DB/backend — serialize to avoid cross-test job interference
  reporter: [['list'], ['html', { open: 'never' }]],
  use: {
    baseURL: process.env.BASE_URL ?? 'http://localhost:5173',
    screenshot: 'only-on-failure',
    trace: 'retain-on-failure',
  },
});
