import { describe, it, expect, vi, afterEach } from 'vitest';
import '@testing-library/jest-dom/vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import baba from './__fixtures__/baba-analysis.json';
import AnalyzeView from './AnalyzeView';
import RadarView from './RadarView';
import IngestionView from './IngestionView';
import type { Candidate, IngestionStatus, Radar, ScanRun } from '../api';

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

const serve = (body: (url: string) => unknown) => {
  globalThis.fetch = vi.fn(async (input: RequestInfo | URL) => ({
    ok: true, status: 200, statusText: 'OK', json: async () => body(String(input)),
  })) as unknown as typeof fetch;
};

afterEach(() => vi.restoreAllMocks());

const SEC_REASON = 'SEC earnings data failed because SEC_USER_AGENT is not set';

describe('Analyze', () => {
  it('shows why a stock is insufficient data and keeps no-source inputs apart from failed ones', async () => {
    const report = {
      ...baba,
      dataGap: { cause: SEC_REASON, message: `Insufficient data: ${SEC_REASON}. 47% of CAN SLIM inputs were available; 50% is needed.` },
      unavailableMetrics: ['Current Quarterly Earnings — Latest quarterly EPS'],
      noSourceMetrics: ['Supply and Demand — Float (not available from configured providers)'],
    };
    serve((url) => (url.includes('/candles') ? { ticker: 'X', candles: [], analysis: null } : report));
    render(<AnalyzeView />);
    fireEvent.change(screen.getByPlaceholderText('TICKER'), { target: { value: 'BABA' } });
    fireEvent.click(screen.getByRole('button', { name: 'Analyze' }));

    expect(await screen.findByText(/Insufficient data: SEC earnings data failed because SEC_USER_AGENT is not set\./))
      .toBeInTheDocument();
    expect(screen.getByText(/Missing today: source failed or had no figure \(1\)/)).toBeInTheDocument();
    expect(screen.getByText(/No source in this app \(1\)/)).toBeInTheDocument();
  });

  it('shows no reason when the data is enough', async () => {
    serve((url) => (url.includes('/candles') ? { ticker: 'X', candles: [], analysis: null } : { ...baba, dataGap: null }));
    render(<AnalyzeView />);
    fireEvent.change(screen.getByPlaceholderText('TICKER'), { target: { value: 'BABA' } });
    fireEvent.click(screen.getByRole('button', { name: 'Analyze' }));
    await waitFor(() => screen.getAllByText(/Alibaba Group/i));
    expect(screen.queryByText(/^Insufficient data:/)).not.toBeInTheDocument();
  });
});

const run: ScanRun = {
  id: 3, status: 'COMPLETED', triggerSource: 'MANUAL', dataMode: 'LIVE', universeSize: 40, analyzedCount: 38,
  candidateCount: 1, skippedCount: 39, errorMessage: null, startedAt: '2026-12-27T21:00:00Z', finishedAt: null,
  insufficientDataCount: 12, insufficientDataTopReason: SEC_REASON, insufficientDataTopCount: 9,
};

const thin: Candidate = {
  id: 1, ticker: 'XYZ', assetType: 'STOCK', companyName: 'XYZ Corp', state: 'INSUFFICIENT_DATA', rank: 1,
  canSlimScore: 20, technicalScore: 50, institutionalScore: 0, completenessPct: 47, regime: 'FAVORABLE',
  lastPrice: 30, asOfDate: '2026-12-26', entryLevel: null, invalidationLevel: null, bestRiskReward: null,
  setupPattern: null, reasons: [`Insufficient data: ${SEC_REASON}. 47% of CAN SLIM inputs were available; 50% is needed.`],
  createdAt: '2026-12-27T21:00:00Z',
};

describe('Radar', () => {
  it('says how many stocks lacked data and the most common reason after a scan', async () => {
    const radar: Radar = { run, regime: null, candidates: [thin], latest: null };
    serve(() => radar);
    render(<RadarView />);
    expect(await screen.findByText(/12 of 40 scanned stocks lacked enough data\./)).toHaveTextContent(
      `Most common reason (9 stocks): ${SEC_REASON}.`);
  });

  it('shows the reason next to an insufficient-data stock instead of the bare label', async () => {
    serve(() => ({ run, regime: null, candidates: [thin], latest: null }));
    render(<RadarView />);
    expect(await screen.findByText(/^Insufficient data: SEC earnings data failed because/)).toBeInTheDocument();
  });

  it('shows nothing extra when every stock had enough data', async () => {
    serve(() => ({ run: { ...run, insufficientDataCount: 0, insufficientDataTopReason: null }, regime: null,
      candidates: [], latest: null }));
    render(<RadarView />);
    await screen.findByText(/No candidates in the latest completed run/);
    expect(screen.queryByText(/lacked enough data/)).not.toBeInTheDocument();
  });
});

const ingestion = (sec: IngestionStatus['sec']): IngestionStatus => ({
  run: { available: true, running: false, lastStartedAt: null, lastFinishedAt: null, lastSummary: null,
    lastError: null, universeError: null },
  checkpoints: [], sec,
});

describe('Ingestion data check', () => {
  it('says SEC_USER_AGENT is not set and shows the last SEC error', async () => {
    serve(() => ingestion({ used: true, userAgent: 'not set', lastSuccessAt: null,
      lastError: 'SEC EDGAR requires a User-Agent with contact e-mail; set SEC_USER_AGENT',
      lastErrorAt: '2026-12-27T15:00:00Z' }));
    render(<IngestionView />);
    expect(await screen.findByText('not set')).toBeInTheDocument();
    expect(screen.getByText(/Last successful SEC request: never/)).toBeInTheDocument();
    expect(screen.getByText(/Last SEC error: SEC EDGAR requires a User-Agent/)).toHaveTextContent('2026-12-27 15:00');
  });

  it('shows the last success when SEC is working', async () => {
    serve(() => ingestion({ used: true, userAgent: 'set', lastSuccessAt: '2026-12-27T14:30:00Z', lastError: null,
      lastErrorAt: null }));
    render(<IngestionView />);
    expect(await screen.findByText('set')).toBeInTheDocument();
    expect(screen.getByText(/Last successful SEC request: 2026-12-27 14:30/)).toBeInTheDocument();
    expect(screen.getByText(/Last SEC error: none/)).toBeInTheDocument();
  });

  it('says the SEC is not used in DEMO mode', async () => {
    serve(() => ingestion({ used: false }));
    render(<IngestionView />);
    expect(await screen.findByText('Not used in DEMO mode.')).toBeInTheDocument();
  });
});
