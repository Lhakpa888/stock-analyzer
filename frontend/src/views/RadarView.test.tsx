import { describe, it, expect, vi, afterEach } from 'vitest';
import '@testing-library/jest-dom/vitest';
import { render, screen, fireEvent } from '@testing-library/react';
import RadarView from './RadarView';
import type { Candidate, Radar, ScanRun } from '../api';

const run = (id: number, status: string, errorMessage: string | null = null): ScanRun => ({
  id, status, triggerSource: 'MANUAL', dataMode: 'DEMO', universeSize: 6, analyzedCount: 6,
  candidateCount: 1, skippedCount: 5, errorMessage, startedAt: '2026-11-10T21:00:00Z', finishedAt: null,
});

const amd: Candidate = {
  id: 1, ticker: 'AMD', assetType: 'STOCK', companyName: 'Advanced Micro Devices', state: 'WATCHLIST', rank: 1,
  canSlimScore: 70, technicalScore: 60, institutionalScore: 5, completenessPct: 90, regime: 'FAVORABLE',
  lastPrice: 30, asOfDate: '2026-11-09', entryLevel: 31, invalidationLevel: 28, bestRiskReward: 2,
  setupPattern: null, reasons: ['r'], createdAt: '2026-11-09T21:00:00Z',
};

function serve(radar: Radar | null, status = 200) {
  globalThis.fetch = vi.fn(async () => ({
    ok: status < 400, status, statusText: status === 404 ? 'Not Found' : 'OK', json: async () => radar,
  })) as unknown as typeof fetch;
}

afterEach(() => vi.restoreAllMocks());

describe('RadarView', () => {
  it('keeps the completed results visible while a newer scan runs', async () => {
    serve({ run: run(1, 'COMPLETED'), regime: null, candidates: [amd], latest: run(2, 'RUNNING') });
    render(<RadarView />);
    expect(await screen.findByRole('status')).toHaveTextContent(/Scan in progress \(run #2/);
    expect(screen.getByRole('status')).toHaveTextContent(/Showing results from run #1/);
    expect(screen.getByText('AMD')).toBeInTheDocument();
  });

  it('shows a failed newer scan above the older results', async () => {
    serve({ run: run(1, 'COMPLETED'), regime: null, candidates: [amd], latest: run(2, 'FAILED', 'provider down') });
    render(<RadarView />);
    expect(await screen.findByRole('alert')).toHaveTextContent('Latest scan (run #2) failed: provider down');
    expect(screen.getByText('AMD')).toBeInTheDocument();
  });

  it('shows the first scan in progress before any has completed', async () => {
    serve({ run: null, regime: null, candidates: [], latest: run(1, 'RUNNING') });
    render(<RadarView />);
    expect(await screen.findByRole('status')).toHaveTextContent(/Results appear when it finishes/);
    expect(screen.getByText('No scan has completed yet.')).toBeInTheDocument();
  });

  it('explains that no scan has run when the radar is 404', async () => {
    serve(null, 404);
    render(<RadarView />);
    expect(await screen.findByText(/No scan has run yet/)).toBeInTheDocument();
    expect(screen.queryByRole('status')).not.toBeInTheDocument();
  });
});

describe('RadarView Run scan', () => {
  it('shows a friendly message on 409 and keeps the results', async () => {
    const radar: Radar = { run: run(1, 'COMPLETED'), regime: null, candidates: [amd], latest: null };
    globalThis.fetch = vi.fn(async (_input: RequestInfo | URL, init?: RequestInit) => {
      if (init?.method === 'POST') {
        return { ok: false, status: 409, statusText: 'Conflict',
          json: async () => ({ title: 'Scan already running',
            detail: 'A scan is already running. Wait for it to finish before starting another.' }) };
      }
      return { ok: true, status: 200, statusText: 'OK', json: async () => radar };
    }) as unknown as typeof fetch;
    render(<RadarView />);
    await screen.findByText('AMD');
    fireEvent.click(screen.getByRole('button', { name: 'Run scan' }));
    expect(await screen.findByText('A scan is already running. Wait for it to finish before starting another.'))
      .toBeInTheDocument();
    expect(screen.getByText('AMD')).toBeInTheDocument();
  });
});

describe('RadarView Pick Report', () => {
  it('opens the report from View report and goes back', async () => {
    const radar: Radar = { run: run(1, 'COMPLETED'), regime: null, candidates: [amd], latest: null };
    globalThis.fetch = vi.fn(async (input: RequestInfo | URL) => {
      if (String(input).includes('/report')) {
        return { ok: false, status: 404, statusText: 'Not Found', json: async () => ({ detail: 'No saved report for AMD in scan #1.' }) };
      }
      return { ok: true, status: 200, statusText: 'OK', json: async () => radar };
    }) as unknown as typeof fetch;
    render(<RadarView />);
    fireEvent.click(await screen.findByRole('button', { name: 'View report' }));
    expect(await screen.findByText(/Pick Report · scan #1/)).toBeInTheDocument();
    expect(await screen.findByText('No saved report for AMD in scan #1.')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '← Back to Radar' }));
    expect(await screen.findByRole('button', { name: 'View report' })).toBeInTheDocument();
  });
});
