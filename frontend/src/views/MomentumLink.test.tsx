import { describe, it, expect, vi, afterEach } from 'vitest';
import '@testing-library/jest-dom/vitest';
import { render, screen, fireEvent, waitFor, within } from '@testing-library/react';
import App from '../App';

vi.mock('lightweight-charts', () => ({
  createChart: () => ({
    addSeries: () => ({ setData: () => {}, createPriceLine: () => {} }),
    priceScale: () => ({ applyOptions: () => {} }),
    timeScale: () => ({ fitContent: () => {} }),
    applyOptions: () => {},
    remove: () => {},
  }),
  CandlestickSeries: {}, HistogramSeries: {}, LineSeries: {},
  createSeriesMarkers: () => {},
}));

afterEach(() => vi.restoreAllMocks());

describe('Monthly momentum top 20', () => {
  it('opens a stock on the Analyze tab', async () => {
    const calls: string[] = [];
    globalThis.fetch = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input);
      calls.push(url);
      let body: unknown = {};
      if (url.includes('/momentum/top')) {
        body = { date: '2025-12-24', belowFilter: false, benchmarkClose: 600, benchmarkSma: 560, eligible: 1,
          top: [{ rank: 1, symbol: 'NVDA', momentumPct: 85.2, close: 140, avgDollarVolume: 3e10 }] };
      } else if (url.includes('/backtests/momentum')) {
        body = { report: { benchmark: 'SPY', versions: [], verdict: 'TOO_EARLY_TO_TELL', notes: [], months: 0,
          outOfSampleMonths: 0, stoppedTrading: [] }, history: { notes: [] } };
      } else if (url.includes('/watchlist/alerts') || url.includes('/strategies')) {
        body = url.includes('/strategies') ? {} : [];
      }
      return { ok: !url.includes('/analysis'), status: url.includes('/analysis') ? 503 : 200, statusText: 'OK',
        json: async () => body };
    }) as unknown as typeof fetch;

    render(<App />);
    fireEvent.click(screen.getByRole('button', { name: 'Backtest' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Run monthly momentum test' }));
    const table = await screen.findByRole('table', { name: /Today's top 20/ });
    fireEvent.click(within(table).getByRole('button', { name: 'NVDA' }));

    await waitFor(() => expect(calls.some((u) => u.includes('/stocks/NVDA/analysis'))).toBe(true));
    expect(screen.getByPlaceholderText('TICKER')).toHaveValue('NVDA');
  });
});
