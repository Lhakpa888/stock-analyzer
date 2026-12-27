import { describe, it, expect, vi, afterEach } from 'vitest';
import '@testing-library/jest-dom/vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import PaperView from './PaperView';

const openPos = {
  id: 1, symbol: 'AAPL', shares: 10, entryDate: '2026-11-20', entryPrice: 100, stopPrice: 95,
  status: 'OPEN', exitDate: null, exitPrice: null, exitReason: null, markPrice: 101,
  unrealizedPnl: 10, realizedPnl: null,
};

type Call = { url: string; method: string };

function stubFetch(overrides: Record<string, { status: number; body: unknown }> = {}) {
  const calls: Call[] = [];
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input);
    const method = init?.method ?? 'GET';
    calls.push({ url, method });
    const hit = overrides[`${method} ${url}`];
    const respond = (status: number, body: unknown) => ({
      ok: status < 400, status, statusText: String(status), json: async () => body,
    });
    if (hit) return respond(hit.status, hit.body);
    if (url === '/api/v1/paper/positions') return respond(200, [openPos]);
    return respond(200, {});
  }));
  return calls;
}

afterEach(() => vi.unstubAllGlobals());

describe('PaperView', () => {
  it('shows why an open position has no mark', async () => {
    const problem = 'No stored bar on the entry date 2026-11-20 for AAPL, so prices can\'t be adjusted for splits or dividends since entry';
    stubFetch({ 'GET /api/v1/paper/positions': { status: 200,
      body: [{ ...openPos, markPrice: null, unrealizedPnl: null, problem }] } });
    render(<PaperView />);
    expect(await screen.findByText(problem)).toBeInTheDocument();
  });

  it('shows the server reason when applying exit rules fails', async () => {
    stubFetch({ 'POST /api/v1/paper/refresh': { status: 500, body: { detail: 'refresh exploded' } } });
    render(<PaperView />);
    await screen.findByText('AAPL');
    fireEvent.click(screen.getByRole('button', { name: 'Apply exit rules' }));
    expect(await screen.findByText('refresh exploded')).toBeInTheDocument();
  });

  it('shows the server reason when closing a position fails', async () => {
    stubFetch({ 'POST /api/v1/paper/positions/1/close': { status: 404, body: { detail: 'Unknown position 1' } } });
    render(<PaperView />);
    await screen.findByText('AAPL');
    fireEvent.click(screen.getByRole('button', { name: 'Close' }));
    expect(await screen.findByText('Unknown position 1')).toBeInTheDocument();
  });

  it('does not send a blank or non-positive share count', async () => {
    const calls = stubFetch();
    render(<PaperView />);
    await screen.findByText('AAPL');
    fireEvent.change(screen.getByPlaceholderText('SYMBOL'), { target: { value: 'msft' } });
    for (const bad of ['', '0', '-3']) {
      fireEvent.change(screen.getByPlaceholderText('SHARES'), { target: { value: bad } });
      fireEvent.click(screen.getByRole('button', { name: 'Open at last close' }));
      expect(await screen.findByText(/greater than 0/)).toBeInTheDocument();
    }
    await waitFor(() => expect(calls.some((c) => c.method === 'POST')).toBe(false));
  });
});
