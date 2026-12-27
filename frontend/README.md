# Stock Research frontend

React 19 + TypeScript single-page app for the Stock Research backend, built with Vite.

## Run

```bash
npm ci
npm run dev        # http://localhost:5173
```

The dev server proxies `/api` to the backend at `http://localhost:8080`, so start the backend first (`./gradlew bootRun` in the repository root). See the main `README.md` for setup.

## Tabs

Radar · Analyze · Watchlist · Market · Backtest · Paper · Validate · Ingestion. `src/App.tsx` switches between them; each tab is a view in `src/views/`, and every view sits in its own error boundary.

## Code

- `src/api.ts`: typed fetch wrappers for every `/api/v1` endpoint used by the app.
- `src/views/`: one component per tab.
- `src/components/CandleChart.tsx`: candles, volume and moving averages with `lightweight-charts`.

## Scripts

```bash
npm run lint       # oxlint
npm test           # vitest unit tests (jsdom); *.test.ts(x) under src/
npm run build      # type-check (tsc -b) and production build into dist/
npm run test:e2e   # Playwright tests in e2e/, against the running app (:5173 and :8080)
```

Playwright specs live in `e2e/` and are excluded from vitest; don't add `.spec.ts` files under `src/`.
