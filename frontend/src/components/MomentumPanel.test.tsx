import { describe, it, expect, vi, afterEach } from 'vitest';
import '@testing-library/jest-dom/vitest';
import { render, screen, fireEvent, within } from '@testing-library/react';
import MomentumPanel from './MomentumPanel';
import type { MomentumMetrics, MomentumResult, MomentumTop } from '../api';

const m = (months: number, yearly: number, ahead: number | null = 55): MomentumMetrics => ({
  months, yearlyReturnPct: yearly, worstDropPct: -12.5, volatilityPct: 16, sharpe: 0.8,
  avgMonthlyTurnoverPct: 30, totalCostsPct: 3.1, pctMonthsAheadOfBenchmark: ahead, pctTimeInCash: 10,
});

const curve = [{ date: '2016-01-29', value: 100 }, { date: '2020-12-31', value: 150 }, { date: '2025-11-28', value: 210 }];

const full: MomentumResult = {
  report: {
    benchmark: 'SPY', from: '2016-01-29', to: '2025-11-28', months: 118, inSampleMonths: 83, outOfSampleMonths: 35,
    outOfSampleFrom: '2023-01-31', verdict: 'NO_DEMONSTRATED_EDGE', oosAvgMonthlyExcessPct: 0.05,
    oosExcessCi95LoPct: -0.6, oosExcessCi95HiPct: 0.7, monthsWithFewerThanTop: 0, stoppedTrading: [],
    versions: [
      { name: 'Momentum with market filter', curve, all: m(118, 9.1), inSample: m(83, 10.2), outOfSample: m(35, 6.4) },
      { name: 'Momentum without filter', curve, all: m(118, 9.5), inSample: m(83, 11), outOfSample: m(35, 5.9) },
      { name: 'SPY', curve, all: m(118, 10.4, null), inSample: m(83, 11.1, null), outOfSample: m(35, 7.2, null) },
      { name: 'Equal-weight eligible stocks', curve, all: m(118, 8), inSample: m(83, 9), outOfSample: m(35, 5) },
    ],
    notes: ['Survivor limit: the stored stocks are mostly ones that still trade today. Companies that failed are '
      + 'missing, which makes these results look better than real life.', 'After costs: 5 bps cost and 5 bps slippage.'],
  },
  history: {
    benchmarkFrom: '2015-01-02', benchmarkTo: '2025-12-24', benchmarkSessions: 2760, stocks: 512,
    stocksWithFullHistory: 430, testableMonths: 118, lookbackYearsSetting: 11,
    notes: ['The first 252 sessions are used up by the ranking, so 118 months can be tested.'],
  },
};

const top: MomentumTop = {
  date: '2025-12-24', belowFilter: false, benchmarkClose: 600, benchmarkSma: 560, eligible: 480,
  top: [{ rank: 1, symbol: 'NVDA', momentumPct: 85.2, close: 140, avgDollarVolume: 3e10 },
    { rank: 2, symbol: 'PLTR', momentumPct: 70.1, close: 60, avgDollarVolume: 4e9 }],
};

function serve(handler: (url: string) => { status?: number; body: unknown }) {
  globalThis.fetch = vi.fn(async (input: RequestInfo | URL) => {
    const { status = 200, body } = handler(String(input));
    return { ok: status < 400, status, statusText: status >= 400 ? 'Server Error' : 'OK', json: async () => body };
  }) as unknown as typeof fetch;
}

afterEach(() => vi.restoreAllMocks());

describe('MomentumPanel', () => {
  it('gives the out-of-sample verdict after costs, both segments, and today\'s top 20 linked to Analyze', async () => {
    serve((url) => ({ body: url.includes('/momentum/top') ? top : full }));
    const onAnalyze = vi.fn();
    render(<MomentumPanel onAnalyze={onAnalyze} />);
    fireEvent.click(screen.getByRole('button', { name: 'Run monthly momentum test' }));

    expect(await screen.findByRole('heading', { name: /Out of sample and after costs/ })).toHaveTextContent(
      'Out of sample and after costs, momentum with the market filter did not clearly beat SPY: '
      + '+0.05 points a month on average (95% range −0.60 to +0.70).');
    expect(screen.getByText(/Survivor limit/)).toBeInTheDocument();
    expect(screen.getByRole('img', { name: /Growth of 100/ })).toBeInTheDocument();

    const inSample = screen.getByRole('table', { name: 'In-sample results (83 months)' });
    const oos = screen.getByRole('table', { name: 'Out-of-sample results (35 months, from 2023-01-31)' });
    expect(within(inSample).getAllByText('+10.2%').length).toBeGreaterThan(0);
    expect(within(oos).getByText('+7.2%')).toBeInTheDocument();   // SPY out of sample

    const topTable = screen.getByRole('table', { name: /Today's top 20/ });
    expect(within(topTable).getByText('+85.2%')).toBeInTheDocument();
    fireEvent.click(within(topTable).getByRole('button', { name: 'NVDA' }));
    expect(onAnalyze).toHaveBeenCalledWith('NVDA');
    expect(screen.getByText(/not a suggestion to buy/)).toBeInTheDocument();
  });

  it('says plainly when there is too little history', async () => {
    serve((url) => ({
      body: url.includes('/momentum/top') ? { ...top, top: [] } : {
        report: { ...full.report, months: 0, inSampleMonths: 0, outOfSampleMonths: 0, outOfSampleFrom: null,
          versions: [], verdict: 'TOO_EARLY_TO_TELL', oosAvgMonthlyExcessPct: null, oosExcessCi95LoPct: null,
          oosExcessCi95HiPct: null,
          notes: ['Not enough price history: ranking needs 252 sessions before the first month, and at least two '
            + 'months after that.', ...full.report.notes] },
        history: { ...full.history, testableMonths: 0, lookbackYearsSetting: 3 },
      },
    }));
    render(<MomentumPanel />);
    fireEvent.click(screen.getByRole('button', { name: 'Run monthly momentum test' }));

    expect(await screen.findByRole('heading', { name: /Not enough price history to test yet/ })).toBeInTheDocument();
    expect(screen.getByText(/Survivor limit/)).toBeInTheDocument();
    expect(screen.queryByRole('img', { name: /Growth of 100/ })).not.toBeInTheDocument();
  });

  it('says too early to tell when the held-out months are fewer than 30', async () => {
    serve((url) => ({
      body: url.includes('/momentum/top') ? top
        : { ...full, report: { ...full.report, outOfSampleMonths: 7, verdict: 'TOO_EARLY_TO_TELL', oosAvgMonthlyExcessPct: null } },
    }));
    render(<MomentumPanel />);
    fireEvent.click(screen.getByRole('button', { name: 'Run monthly momentum test' }));
    expect(await screen.findByRole('heading', { name: /Too early to tell/ })).toHaveTextContent(
      'Too early to tell: the out-of-sample test has 7 months after costs; 30 are needed.');
  });

  it('shows the server error', async () => {
    serve(() => ({ status: 500, body: { detail: 'out of memory' } }));
    render(<MomentumPanel />);
    fireEvent.click(screen.getByRole('button', { name: 'Run monthly momentum test' }));
    expect(await screen.findByText(/Momentum test failed: out of memory/)).toBeInTheDocument();
  });
});
