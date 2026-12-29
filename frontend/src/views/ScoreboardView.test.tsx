import { describe, it, expect, vi, afterEach } from 'vitest';
import '@testing-library/jest-dom/vitest';
import { render, screen, fireEvent, within } from '@testing-library/react';
import ScoreboardView from './ScoreboardView';
import type { HorizonStats, Scoreboard, ScoreboardPick } from '../api';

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

const early = (horizon: number, scored: number, pending = 0, missing = 0): HorizonStats => ({
  horizon, scored, pending, missing, repeats: 0, avgReturnPct: null, medianReturnPct: null,
  avgBenchmarkReturnPct: null, avgExcessPct: null, excessCi95LoPct: null, excessCi95HiPct: null,
  pctBeatBenchmark: null, verdict: 'TOO_EARLY_TO_TELL',
});

const full = (horizon: number, avg: number, spy: number, lo: number, hi: number, verdict: string): HorizonStats => ({
  horizon, scored: 42, pending: 3, missing: 2, repeats: 5, avgReturnPct: avg, medianReturnPct: avg - 0.5,
  avgBenchmarkReturnPct: spy, avgExcessPct: avg - spy, excessCi95LoPct: lo, excessCi95HiPct: hi,
  pctBeatBenchmark: 57.1, verdict,
});

const row: ScoreboardPick = {
  scanRunId: 7, ticker: 'AMD', asOf: '2026-11-02', state: 'WATCHLIST', canSlimScore: 72, regime: 'FAVORABLE',
  qualified: true, hasReport: true,
  outcomes: [
    { horizon: 5, status: 'SCORED', entryDate: '2026-11-03', exitDate: '2026-11-09', entryPrice: 150, exitPrice: 156,
      returnPct: 4, benchmarkReturnPct: 1, excessPct: 3 },
    { horizon: 20, status: 'SCORED', entryDate: '2026-11-03', exitDate: '2026-12-01', entryPrice: 150, exitPrice: 165,
      returnPct: 10, benchmarkReturnPct: 2.5, excessPct: 7.5 },
    { horizon: 60, status: 'PENDING', entryDate: '2026-11-03', exitDate: null, entryPrice: null, exitPrice: null,
      returnPct: null, benchmarkReturnPct: null, excessPct: null },
  ],
};

const board = (over: Partial<Scoreboard> = {}): Scoreboard => ({
  benchmark: 'SPY', dataThrough: '2026-12-24', horizons: [5, 20, 60], minSample: 30,
  allPicks: [early(5, 20), early(20, 12, 8, 1), early(60, 0, 30)],
  didNotQualify: [early(5, 4), early(20, 2), early(60, 0)],
  byState: [], byCanSlimBand: [], byRegime: [], picks: [row],
  notes: ['Returns are before trading costs: entry at the next session\'s open, exit at the close.'],
  ...over,
});

function serve(handler: (url: string) => { status?: number; body: unknown }) {
  globalThis.fetch = vi.fn(async (input: RequestInfo | URL) => {
    const { status = 200, body } = handler(String(input));
    return { ok: status < 400, status, statusText: status >= 400 ? 'Server Error' : 'OK', json: async () => body };
  }) as unknown as typeof fetch;
}

afterEach(() => vi.restoreAllMocks());

describe('ScoreboardView', () => {
  it('says plainly when nothing has been picked yet', async () => {
    serve(() => ({ body: board({ picks: [], allPicks: [early(5, 0), early(20, 0), early(60, 0)] }) }));
    render(<ScoreboardView />);
    expect(await screen.findByText(/No LIVE Radar picks to score yet/)).toBeInTheDocument();
  });

  it('answers "too early to tell" with how many picks have finished out of those needed', async () => {
    serve(() => ({ body: board() }));
    render(<ScoreboardView />);
    expect(await screen.findByRole('heading', { level: 2 })).toHaveTextContent(
      'Too early to tell: 12 of the 30 picks needed have finished 20 days.');
    const twenty = screen.getByRole('region', { name: '20-day results' });
    expect(within(twenty).getByText(/12 scored · 8 pending · 1 missing/)).toBeInTheDocument();
  });

  it('shows a full scoreboard side by side, with the pick list and a link to the Pick Report', async () => {
    serve(() => ({
      body: board({
        allPicks: [full(5, 1.2, 0.4, -0.3, 1.9, 'INCONCLUSIVE'), full(20, 4.1, 1.5, 0.8, 4.4, 'PROMISING_OUT_OF_SAMPLE'),
          full(60, 6, 5, -2, 4, 'INCONCLUSIVE')],
        didNotQualify: [full(5, -0.5, 0.4, -2, 0, 'INCONCLUSIVE'), full(20, -1, 1.5, -4, -1, 'UNDERPERFORMED_BASELINE'),
          early(60, 3)],
      }),
    }));
    render(<ScoreboardView />);

    expect(await screen.findByRole('heading', { level: 2 })).toHaveTextContent(
      'Over 20 days, picks beat SPY by 2.6 points on average (95% range +0.8 to +4.4).');
    const twenty = screen.getByRole('region', { name: '20-day results' });
    expect(within(twenty).getByText('Picks: +4.1%')).toBeInTheDocument();
    expect(within(twenty).getByText('SPY: +1.5%')).toBeInTheDocument();
    expect(within(twenty).getByText('Did not qualify: −1.0%')).toBeInTheDocument();
    expect(within(twenty).getByText(/42 scored · 3 pending · 2 missing/)).toBeInTheDocument();
    expect(screen.getByRole('region', { name: '60-day results' })).toHaveTextContent('Did not qualify: too few');

    const table = screen.getByRole('table');
    expect(within(table).getByText('AMD')).toBeInTheDocument();
    expect(within(table).getByText('+10.0%')).toBeInTheDocument();  // 20-day return by default
    expect(within(table).getByText('+7.5')).toBeInTheDocument();    // difference vs SPY, in points
    fireEvent.click(screen.getByRole('button', { name: '60 days' }));
    expect(within(table).getByText('pending')).toBeInTheDocument();
    expect(within(table).getByRole('button', { name: 'Report' })).toBeInTheDocument();
  });

  it('always states the limits', async () => {
    serve(() => ({ body: board() }));
    render(<ScoreboardView />);
    expect(await screen.findByText(/before trading costs/)).toBeInTheDocument();
    expect(screen.getByText(/do not predict future/)).toBeInTheDocument();
    expect(screen.getByText(/some groups that did well by luck/)).toBeInTheDocument();
  });

  it('notes that scans moved from the $20 to $50 range to every price, and dates each pick', async () => {
    serve(() => ({ body: board() }));
    render(<ScoreboardView />);
    expect(await screen.findByText(/only stocks priced \$20 to \$50.*cover every price/)).toBeInTheDocument();
    const table = screen.getByRole('table');
    expect(within(table).getByRole('columnheader', { name: 'Scan date' })).toBeInTheDocument();
    expect(within(table).getAllByRole('row').slice(1).every((r) => /\d{4}-\d{2}-\d{2}/.test(r.textContent ?? '')))
      .toBe(true);
  });

  it('shows the server error', async () => {
    serve(() => ({ status: 500, body: { detail: 'database is down' } }));
    render(<ScoreboardView />);
    expect(await screen.findByText(/Failed to load the scoreboard: database is down/)).toBeInTheDocument();
  });
});
