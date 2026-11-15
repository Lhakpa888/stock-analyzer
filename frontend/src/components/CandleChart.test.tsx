import { describe, it, expect, vi, afterEach } from 'vitest';
import '@testing-library/jest-dom/vitest';
import { render, screen, waitFor } from '@testing-library/react';

// jsdom has no canvas — stub the chart lib; we're testing data wiring, not pixels.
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

import CandleChart from './CandleChart';

const fixture = {
  ticker: 'MSFT',
  candles: [
    { date: '2026-11-10', open: 500, high: 510, low: 498, close: 508, volume: 1000 },
    { date: '2026-11-11', open: 508, high: 515, low: 505, close: 512, volume: 1200 },
  ],
  analysis: {
    symbol: 'MSFT', asOf: '2026-11-11', lastBarComplete: true,
    trend: 'UPTREND', structureSummary: 'UPTREND: highs 500→515, lows 480→505',
    levels: [{ price: 505, isResistance: false, touches: 3, firstTest: '2026-10-01', lastTest: '2026-11-11' }],
    breakout: { broken: true, date: '2026-11-11', level: 505, close: 512, magnitudePct: 1.4, relVolume: 2.1, confirmed: true, reason: 'close 512 vs resistance 505 (+1.39%), relVol 2.1×' },
    pullback: null,
    patterns: [
      { date: '2026-11-11', name: 'BULLISH_ENGULFING', direction: 'BULLISH', strength: 0.9,
        fresh: true, confirmed: true, trendContext: 'uptrend — aligned', srContext: 'support 505',
        volumeContext: 'volume 2.1× — confirming', quality: 0.85,
        invalidation: 'close below 505', explanation: 'Bullish engulfing — evidence, not prediction' },
    ],
  },
};

describe('CandleChart', () => {
  afterEach(() => vi.unstubAllGlobals());

  it('fetches candles and renders structure, breakout and pattern chips', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => ({ ok: true, json: async () => fixture })) as never);
    render(<CandleChart ticker="MSFT" />);
    await waitFor(() => screen.getByText(/UPTREND/));
    expect(screen.getByText(/Price action/)).toBeInTheDocument();
    expect(screen.getByText(/Breakout:/)).toBeInTheDocument();
    expect(screen.getByText(/BULLISH ENGULFING/)).toBeInTheDocument();
  });

  it('shows error state when candles endpoint fails', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => ({ ok: false, status: 404, statusText: 'Not Found', json: async () => ({}) })) as never);
    render(<CandleChart ticker="NOPE" />);
    await waitFor(() => screen.getByText(/unavailable/i));
  });
});
