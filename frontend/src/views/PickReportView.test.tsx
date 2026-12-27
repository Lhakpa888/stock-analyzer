import { describe, it, expect, vi, afterEach } from 'vitest';
import '@testing-library/jest-dom/vitest';
import { render, screen, within, waitFor } from '@testing-library/react';
import amdReport from './__fixtures__/amd-pick-report.json';
import PickReportView from './PickReportView';
import type { Candidate, PickReport, ScanRun } from '../api';

// lightweight-charts needs canvas — stub it so the embedded CandleChart mounts cleanly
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

// Fixture = real GET /api/v1/scans/1/candidates/AMD/report from a DEMO scan, captured 2026-12-27.
const full = amdReport as unknown as PickReport;

const run: ScanRun = {
  id: 1, status: 'COMPLETED', triggerSource: 'MANUAL', dataMode: 'DEMO', universeSize: 6, analyzedCount: 6,
  candidateCount: 2, skippedCount: 4, errorMessage: null, startedAt: '2026-12-27T05:30:00Z', finishedAt: null,
};

const cand = (ticker: string, state: string, rank: number, reasons: string[] = ['CAN SLIM 64 ≥ 55']): Candidate => ({
  id: rank, ticker, assetType: 'STOCK', companyName: `${ticker} Inc`, state, rank, canSlimScore: 64,
  technicalScore: 78, institutionalScore: 93, completenessPct: 78, regime: 'UNFAVORABLE', lastPrice: 38,
  asOfDate: '2026-12-25', entryLevel: 38, invalidationLevel: 36.14, bestRiskReward: 4.1, setupPattern: null,
  reasons, createdAt: '2026-12-27T05:30:00Z',
});

function serve(reports: Record<string, PickReport | 'missing'>) {
  const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
    const ticker = decodeURIComponent(String(input).split('/candidates/')[1].split('/')[0]);
    const r = reports[ticker];
    if (!r || r === 'missing') {
      return { ok: false, status: 404, statusText: 'Not Found',
        json: async () => ({ detail: `No saved report for ${ticker} in scan #1. Reports are saved only for scans run after the Pick Report was added; run a new scan.` }) };
    }
    return { ok: true, status: 200, statusText: 'OK', json: async () => r };
  });
  globalThis.fetch = fetchMock as unknown as typeof fetch;
  return fetchMock;
}

const view = (candidates: Candidate[]) =>
  render(<PickReportView run={run} regime={full.report.marketRegime} candidates={candidates} onClose={() => {}} />);

afterEach(() => vi.restoreAllMocks());

describe('PickReportView', () => {
  it('shows a full pick: chart, price facts, market comparison, scores, growth, reasons and risks', async () => {
    serve({ AMD: full });
    view([cand('AMD', 'WATCHLIST', 1)]);

    const section = await waitFor(() => {
      const el = document.getElementById('pick-AMD')!;
      expect(within(el).getByText('Why it was picked')).toBeInTheDocument();
      return el;
    });
    const s = within(section);

    expect(screen.getByText('DEMO DATA')).toBeInTheDocument();
    expect(screen.getByText(/not a recommendation to buy/)).toBeInTheDocument();
    // why it was picked: real evidence with its numbers
    expect(s.getByText(/Current Quarterly Earnings: Quarterly EPS 0.47 vs 0.27 .* \+75.0% YoY/)).toBeInTheDocument();
    expect(s.getByText(/Setup: Pullback to a rising moving average/)).toBeInTheDocument();
    // what could go wrong, next to it
    expect(s.getByText(/Market regime is UNFAVORABLE: most stocks follow the general market/)).toBeInTheDocument();
    expect(s.getByText(/Cancels the setup: a close below the stop at 36.14/)).toBeInTheDocument();
    // price facts
    expect(s.getByText('Entry').closest('tr')).toHaveTextContent('38.00');
    expect(s.getByText('Stop').closest('tr')).toHaveTextContent('36.14');
    expect(s.getByText('52-week range').closest('tr')).toHaveTextContent('% of range');
    // compared with the market, both rebased to 100
    expect(s.getAllByText(/Both start at 100 .* SPY at/)[0]).toBeInTheDocument();
    // score breakdown and growth
    expect(s.getByText('CAN SLIM score breakdown')).toBeInTheDocument();
    expect(s.getByText('Current Quarterly Earnings').closest('tr')).toHaveTextContent('20 / 20');
    expect(s.getByText('Quarterly EPS')).toBeInTheDocument();
    expect(s.getByText('Quarterly revenue')).toBeInTheDocument();
    expect(s.getByText(/daily bars from .* with the 20, 50 and 200-day averages, entry 38.00, stop 36.14/)).toBeInTheDocument();
  });

  it('shows missing data as missing, never as numbers', async () => {
    const report = structuredClone(full);
    report.quarters = [];
    report.benchmark = [];
    report.benchmarkSymbol = null;
    report.report.canSlim.components = report.report.canSlim.components.map((c) =>
      c.key === 'I' ? { ...c, status: 'INSUFFICIENT_DATA', points: 0, evidence: [] } : c);
    report.report.tradeSetup = { ...report.report.tradeSetup, entry: null, stop: null, riskPerShare: null, riskPct: null, scenarios: [] };
    serve({ AMD: report });
    view([cand('AMD', 'WATCHLIST', 1)]);

    const section = await waitFor(() => {
      const el = document.getElementById('pick-AMD')!;
      expect(within(el).getByText('Growth')).toBeInTheDocument();
      return el;
    });
    const s = within(section);
    expect(s.getByText('No quarterly EPS or revenue was on file at the scan date.')).toBeInTheDocument();
    expect(s.getByText('No benchmark data was saved with this pick.')).toBeInTheDocument();
    const inst = s.getByText('Institutional Sponsorship').closest('tr')!;
    expect(inst).toHaveTextContent('No data');
    expect(inst).toHaveTextContent('—');
    expect(s.getByText('Entry').closest('tr')).toHaveTextContent('—');
    expect(s.queryByText(/Cancels the setup: a close below the stop/)).not.toBeInTheDocument();
  });

  it('says so when the scan has no picks', async () => {
    const fetchMock = serve({});
    view([cand('XYZ', 'INVALIDATED', 1, ['Close below the stop'])]);
    expect(await screen.findByText(/No picks in this scan/)).toBeInTheDocument();
    expect(screen.getByText('Did not qualify')).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('keeps disqualified stocks out of the picks and lists them separately', async () => {
    const fetchMock = serve({ AMD: full });
    view([cand('XYZ', 'INVALIDATED', 1, ['Close below the stop']), cand('AMD', 'WATCHLIST', 2),
      cand('ABC', 'INSUFFICIENT_DATA', 3, ['Too little history']), cand('RDY', 'READY_FOR_REVIEW', 4)]);
    await waitFor(() => expect(within(document.getElementById('pick-AMD')!).getByText('Why it was picked')).toBeInTheDocument());

    expect(document.getElementById('pick-XYZ')).toBeNull();
    expect(document.getElementById('pick-ABC')).toBeNull();
    expect(screen.queryByRole('button', { name: 'Jump to XYZ' })).not.toBeInTheDocument();
    const picks = screen.getAllByRole('button', { name: /^Jump to / }).map((b) => b.getAttribute('aria-label'));
    expect(picks).toEqual(['Jump to RDY', 'Jump to AMD']); // READY_FOR_REVIEW before WATCHLIST
    const others = screen.getByText('Did not qualify').closest('.panel')!;
    expect(others).toHaveTextContent('XYZ');
    expect(others).toHaveTextContent('Close below the stop');
    expect(others).toHaveTextContent('ABC');
    const asked = fetchMock.mock.calls.map((c) => String(c[0]));
    expect(asked.some((u) => u.includes('/XYZ/'))).toBe(false);
    expect(asked.some((u) => u.includes('/ABC/'))).toBe(false);
  });

  it('explains a pick from an older scan that has no saved report', async () => {
    serve({ AMD: 'missing' });
    view([cand('AMD', 'WATCHLIST', 1)]);
    expect(await screen.findByText(/No saved report for AMD in scan #1/)).toBeInTheDocument();
  });
});
