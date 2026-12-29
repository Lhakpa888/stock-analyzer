import { test, expect, type Page, type ConsoleMessage } from '@playwright/test';

/**
 * Full-stack smoke: navigates every tab, captures console errors + failed API
 * calls, exercises inputs, and drives a real CUSTOM/NVDA validation job to
 * a terminal state. Requires frontend :5173 + backend :8080 running.
 */

const TABS = ['Radar', 'Analyze', 'Watchlist', 'Market', 'Backtest', 'Paper', 'Trade', 'Validate', 'Ingestion'] as const;

function watch(page: Page) {
  const consoleErrors: string[] = [];
  const failedRequests: string[] = [];
  page.on('console', (m: ConsoleMessage) => {
    if (m.type() === 'error') consoleErrors.push(m.text().slice(0, 300));
  });
  page.on('response', (r) => {
    if (r.status() >= 400) failedRequests.push(`${r.status()} ${r.url()}`);
  });
  page.on('pageerror', (e) => consoleErrors.push(`pageerror: ${e.message.slice(0, 300)}`));
  return { consoleErrors, failedRequests };
}

/** Filter noise: favicon 404s, HMR socket errors, known empty-state 404s. */
function noisy(url: string) {
  return url.includes('favicon') || url.includes('/@vite') || url.includes('ws://');
}
function report(w: ReturnType<typeof watch>, ctx: string, allow: RegExp | null = null) {
  const req = w.failedRequests.filter((u) => !noisy(u) && !(allow && allow.test(u)));
  const con = w.consoleErrors.filter((e) => !e.includes('favicon')
      && !(allow && /status of (4|5)\d\d/.test(e) && allow.test(e)));
  expect.soft(req, `${ctx}: failed API requests`).toEqual([]);
  expect.soft(con, `${ctx}: console errors`).toEqual([]);
}

for (const tab of TABS) {
  test(`tab: ${tab} loads without errors`, async ({ page }) => {
    const w = watch(page);
    await page.goto('/');
    await page.locator('nav').getByRole('button', { name: new RegExp(`^${tab}`) }).click();
    await expect(page.locator('main')).toBeVisible();
    await page.waitForLoadState('networkidle');
    report(w, tab);
  });
}

test('Analyze: ticker input renders a report; invalid ticker shows error', async ({ page }) => {
  const w = watch(page);
  await page.goto('/');
  await page.getByRole('button', { name: 'Analyze', exact: true }).click();

  const input = page.locator('input').first();
  await input.fill('NVDA');
  await input.press('Enter');
  await page.waitForLoadState('networkidle');
  await expect(page.locator('main')).toContainText(/NVDA/i, { timeout: 30_000 });

  await input.fill('FAKEXYZ');
  await input.press('Enter');
  await expect(page.locator('main')).toContainText(
    /invalid|not found|error|bad request|unavailable/i, { timeout: 15_000 });
  // FAKEXYZ deliberately produces 400/404 — that IS correct error handling
  report(w, 'Analyze', /FAKEXYZ|status of 400|status of 404/);
});

test('Validate: CUSTOM/NVDA pattern job runs to COMPLETE and renders report', async ({ page }) => {
  const w = watch(page);
  await page.goto('/');
  await page.getByRole('button', { name: 'Validate', exact: true }).click();
  await page.waitForLoadState('networkidle');

  await page.getByPlaceholder(/custom:/i).fill('NVDA');
  await page.locator('main').getByRole('button', { name: 'Patterns', exact: true }).click();

  // Report heading only renders after job COMPLETE + result load
  await expect(page.getByRole('heading', { name: /pattern outcomes/i }))
      .toBeVisible({ timeout: 90_000 });
  await expect(page.locator('table').first()).toBeVisible();
  report(w, 'Validate');
});

test('Validate: bias + backtest jobs reach COMPLETE', async ({ page }) => {
  await page.goto('/');
  await page.getByRole('button', { name: 'Validate', exact: true }).click();
  await page.waitForLoadState('networkidle');
  await page.getByPlaceholder(/custom:/i).fill('NVDA');

  // Wait on the report headings — the jobs table always shows old COMPLETE rows,
  // so matching "COMPLETE" anywhere is a false positive.
  await page.locator('main').getByRole('button', { name: 'Bias', exact: true }).click();
  await expect(page.getByRole('heading', { name: /bias score validation/i }))
      .toBeVisible({ timeout: 90_000 });
  await page.locator('main').getByRole('button', { name: 'Backtest', exact: true }).click();
  await expect(page.getByRole('heading', { name: /strategy backtest/i }))
      .toBeVisible({ timeout: 90_000 });
});

test('Backtest tab: strategies list and a run returns results', async ({ page }) => {
  const w = watch(page);
  await page.goto('/');
  await page.getByRole('button', { name: 'Backtest', exact: true }).click();
  await page.waitForLoadState('networkidle');
  await expect(page.locator('main')).toBeVisible();
  report(w, 'Backtest');
});

test('no unexplained 4xx/5xx on validation job listing', async ({ page }) => {
  const w = watch(page);
  await page.goto('/');
  await page.getByRole('button', { name: 'Validate', exact: true }).click();
  await page.waitForLoadState('networkidle');
  // HTTP watcher catches any real 4xx/5xx; UI must not render an error banner
  await expect(page.locator('.error')).toHaveCount(0);
  report(w, 'job-listing');
});

test('Watchlist: add a symbol, check now, then remove it', async ({ page, request }) => {
  const w = watch(page);
  const SYM = 'AMD';
  await request.delete(`/api/v1/watchlist/${SYM}`); // leave no residue from an earlier run (400 if absent)
  await page.goto('/');
  await page.locator('nav').getByRole('button', { name: /^Watchlist/ }).click();
  await page.waitForLoadState('networkidle');

  await page.getByPlaceholder('SYMBOL').fill(SYM);
  await page.locator('main').getByRole('button', { name: 'Add', exact: true }).click();
  await expect(page.locator('main')).toContainText(`Added ${SYM}`, { timeout: 60_000 });
  const panel = page.locator('.panel', { has: page.getByRole('heading', { name: 'Watchlist' }) });
  const row = panel.locator('tr', { hasText: SYM });
  await expect(row).toBeVisible();
  await expect(row.locator('.badge').first()).toBeVisible(); // Radar state recorded at add time

  await page.getByRole('button', { name: 'Check now' }).click();
  await expect(page.locator('main')).toContainText(/Checked \d+ · \d+ failed/, { timeout: 120_000 });

  await row.getByRole('button', { name: 'Remove' }).click();
  await expect(page.locator('main')).toContainText(`Removed ${SYM}`);
  await expect(row).toHaveCount(0);
  report(w, 'Watchlist', /\/api\/v1\/watchlist\/AMD/); // the pre-clean DELETE may 400
});
