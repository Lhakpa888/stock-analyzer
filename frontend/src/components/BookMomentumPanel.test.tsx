import { describe, it, expect, vi, afterEach } from 'vitest';
import '@testing-library/jest-dom/vitest';
import { render, screen, fireEvent, within } from '@testing-library/react';
import BookMomentumPanel from './BookMomentumPanel';
import type { BookRanking, BookResult, BookVersion, MomentumMetrics } from '../api';

const m = (months: number, yearly: number, ahead: number | null = 55): MomentumMetrics => ({
  months, yearlyReturnPct: yearly, worstDropPct: -14, volatilityPct: 18, sharpe: 0.7,
  avgMonthlyTurnoverPct: 20, totalCostsPct: 1.2, pctMonthsAheadOfBenchmark: ahead, pctTimeInCash: 0,
});

const curve = [{ date: '2016-02-29', value: 100 }, { date: '2021-03-31', value: 160 }, { date: '2025-11-28', value: 230 }];

const v = (name: string, rebalances: number, yearly: number, oos: number, ahead: number | null = 55): BookVersion => ({
  version: { name, curve, all: m(117, yearly, ahead), inSample: m(82, yearly + 1, ahead), outOfSample: m(35, oos, ahead) },
  rebalances, avgHoldings: 23,
});

const full: BookResult = {
  report: {
    benchmark: 'SPY', from: '2016-02-29', to: '2025-11-28', months: 117, rebalances: 39, inSampleMonths: 82,
    outOfSampleMonths: 35, outOfSampleFrom: '2023-01-31',
    versions: [
      v('Book momentum', 39, 12.1, 9.4),
      v('Book momentum without the smoothness step', 39, 11.2, 8.1),
      v('Momentum without filter', 117, 9.5, 5.9),
      v('Equal-weight eligible stocks', 117, 8, 5),
      v('SPY', 1, 10.4, 7.2, null),
    ],
    verdicts: [
      { against: 'SPY', verdict: 'NO_DEMONSTRATED_EDGE', oosAvgMonthlyExcessPct: 0.12, oosCi95LoPct: -0.5,
        oosCi95HiPct: 0.8, oosMonths: 35, oosRebalances: 12 },
      { against: 'Momentum without filter', verdict: 'PROMISING_NEEDS_OOS', oosAvgMonthlyExcessPct: 0.31,
        oosCi95LoPct: 0.05, oosCi95HiPct: 0.6, oosMonths: 35, oosRebalances: 12 },
    ],
    versionsTried: 4,
    versionsTriedNames: ['Momentum with market filter', 'Momentum without filter', 'Book momentum',
      'Book momentum without the smoothness step'],
    rebalancesWithNoStocks: 0, stoppedTrading: [],
    notes: ['Survivor limit: the stored stocks are mostly ones that still trade today.',
      'Versions tried on this data so far: 4 (…). The more versions are tested, the more likely one wins by luck.',
      'Differences from the book: eligible stocks are the 500 most-traded by dollar volume, …'],
  },
  history: {
    benchmarkFrom: '2015-01-02', benchmarkTo: '2025-12-24', benchmarkSessions: 2760, stocks: 512,
    stocksWithFullHistory: 430, testableMonths: 118, lookbackYearsSetting: 11,
    notes: ['The first 252 sessions are used up by the ranking, so 118 months can be tested.'],
  },
  testableRebalances: 39,
};

const top: BookRanking = {
  date: '2025-12-24', eligible: 480, withFullHistory: 470, afterBeta: 423, afterMomentum: 43,
  held: [{ symbol: 'NVDA', momentumPct: 85.2, close: 140, beta: 1.42, smoothness: -12, removedBy: null }],
  heldWithoutSmoothness: ['NVDA', 'PLTR'],
  removed: [
    { symbol: 'PLTR', momentumPct: 90.4, close: 60, beta: 1.9, smoothness: -2, removedBy: 'In the less smooth half' },
    { symbol: 'TSLA', momentumPct: 40, close: 300, beta: 2.4, smoothness: -5, removedBy: 'Among the highest-beta 10%' },
  ],
};

function serve(handler: (url: string) => { status?: number; body: unknown }) {
  globalThis.fetch = vi.fn(async (input: RequestInfo | URL) => {
    const { status = 200, body } = handler(String(input));
    return { ok: status < 400, status, statusText: status >= 400 ? 'Server Error' : 'OK', json: async () => body };
  }) as unknown as typeof fetch;
}

afterEach(() => vi.restoreAllMocks());

describe('BookMomentumPanel', () => {
  it('gives the verdict against plain momentum and SPY, the chart, rebalances and today\'s winners', async () => {
    serve((url) => ({ body: url.includes('/momentum/book/top') ? top : full }));
    const onAnalyze = vi.fn();
    render(<BookMomentumPanel onAnalyze={onAnalyze} />);
    fireEvent.click(screen.getByRole('button', { name: 'Run book momentum test' }));

    expect(await screen.findByRole('heading', { name: /Out of sample and after costs/ })).toHaveTextContent(
      'Out of sample and after costs, the book version beat plain momentum (+0.31 points a month) and did not '
      + 'clearly beat SPY (+0.12 points a month).');
    expect(screen.getByText(/117 months from 2016-02-29 to 2025-11-28, with 39 book rebalances/)).toBeInTheDocument();
    expect(screen.getByText(/Versions tried on this data so far: 4/)).toBeInTheDocument();
    expect(screen.getByRole('img', { name: /Growth of 100/ })).toHaveAccessibleName(/Book momentum ends at 230/);

    const oos = screen.getByRole('table', { name: /Out-of-sample results \(35 months, from 2023-01-31\)/ });
    const rebalances = within(oos).getByRole('row', { name: /Rebalances/ });
    expect(within(rebalances).getAllByRole('cell').map((c) => c.textContent)).toEqual(['Rebalances', '12', '12',
      '35', '35', '0']);
    const inSample = screen.getByRole('table', { name: /In-sample results \(82 months\)/ });
    expect(within(within(inSample).getByRole('row', { name: /Rebalances/ })).getAllByRole('cell')[1])
      .toHaveTextContent('27');

    expect(screen.getByRole('heading', { name: 'Differences from the book' })).toBeInTheDocument();
    for (const d of [/Smaller stock list/, /Fewer holdings/, /Trading volume instead of company size/,
      /Short history with no failed companies/]) {
      expect(screen.getByText(d)).toBeInTheDocument();
    }

    const winners = screen.getByRole('table', { name: /Today's momentum winners, 2025-12-24/ });
    const rows = within(winners).getAllByRole('row').slice(1);
    expect(rows.map((r) => r.textContent)).toEqual([
      'PLTR+90.4%Jumpy (−2)1.90Not held',
      'NVDA+85.2%Smooth (−12)1.42Held',
    ]);
    expect(within(winners).queryByText('TSLA')).not.toBeInTheDocument();
    fireEvent.click(within(winners).getByRole('button', { name: 'NVDA' }));
    expect(onAnalyze).toHaveBeenCalledWith('NVDA');
  });

  it('says there is too little history, and how many rebalances it can test', async () => {
    const empty: BookResult = {
      ...full, testableRebalances: 0,
      report: { ...full.report, versions: [], verdicts: [], months: 0, rebalances: 0, inSampleMonths: 0,
        outOfSampleMonths: 0, outOfSampleFrom: null,
        notes: ['Not enough price history: the book ranking needs 252 sessions before its first ranking day, and '
          + 'two ranking days to measure one holding period.'] },
    };
    serve((url) => ({ body: url.includes('/momentum/book/top')
      ? { ...top, held: [], removed: [], heldWithoutSmoothness: [] } : empty }));
    render(<BookMomentumPanel />);
    fireEvent.click(screen.getByRole('button', { name: 'Run book momentum test' }));

    expect(await screen.findByRole('heading', { name: 'Not enough price history to test the book version yet.' }))
      .toBeInTheDocument();
    expect(screen.getByText(/0 book rebalances can be tested with the stored history/)).toBeInTheDocument();
    expect(screen.getByText(/Not enough price history: the book ranking needs 252 sessions/)).toBeInTheDocument();
    expect(screen.queryByRole('img')).not.toBeInTheDocument();
    expect(screen.getByText(/No stock passes the book's steps/)).toBeInTheDocument();
  });

  it('says too early to tell with few out-of-sample months', async () => {
    const early: BookResult = {
      ...full,
      report: { ...full.report, outOfSampleMonths: 7, verdicts: full.report.verdicts.map((x) => ({
        ...x, verdict: 'TOO_EARLY_TO_TELL', oosAvgMonthlyExcessPct: null, oosMonths: 7, oosRebalances: 2 })) },
    };
    serve((url) => ({ body: url.includes('/momentum/book/top') ? top : early }));
    render(<BookMomentumPanel />);
    fireEvent.click(screen.getByRole('button', { name: 'Run book momentum test' }));

    expect(await screen.findByRole('heading', { name: /Too early to tell/ })).toHaveTextContent(
      'Too early to tell: the out-of-sample test has 7 months and 2 rebalances after costs; 30 months are needed.');
  });

  it('shows the server error', async () => {
    serve(() => ({ status: 500, body: { detail: 'database is down' } }));
    render(<BookMomentumPanel />);
    fireEvent.click(screen.getByRole('button', { name: 'Run book momentum test' }));

    expect(await screen.findByText(/Book momentum test failed: database is down/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Run book momentum test' })).toBeEnabled();
  });
});
