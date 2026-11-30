import { describe, it, expect, vi, afterEach } from 'vitest';
import '@testing-library/jest-dom/vitest';
import { render, screen, fireEvent, waitFor, within } from '@testing-library/react';
import WatchlistView from './WatchlistView';
import App from '../App';

const items = [
  {
    id: 1, symbol: 'AAPL', stopLevel: 340.0, lastState: 'APPROACHING_ENTRY', lastBreakout: false,
    lastCheckedDate: '2026-11-27', lastClose: 350.0, lastEntry: 360.0, stopHitOn: null, lastError: null,
    addedAt: '2026-11-20T22:00:00Z', checkedAt: '2026-11-27T22:30:00Z',
  },
  {
    id: 2, symbol: 'MSFT', stopLevel: null, lastState: 'INVALIDATED', lastBreakout: false,
    lastCheckedDate: '2026-11-27', lastClose: 480.0, lastEntry: null, stopHitOn: null,
    lastError: 'ProviderUnavailableException: timeout', addedAt: '2026-11-20T22:00:00Z', checkedAt: null,
  },
];
const alerts = [
  { id: 7, symbol: 'AAPL', type: 'BREAKOUT', tradingDate: '2026-11-27',
    message: 'Confirmed breakout: closed 361.00 above entry 360.00 on above-average volume',
    createdAt: '2026-11-27T22:30:00Z', readAt: null },
  { id: 6, symbol: 'NVDA', type: 'STOP_HIT', tradingDate: '2026-11-26',
    message: 'Stop hit: daily low 140.00 touched stop 141.00', createdAt: '2026-11-26T22:30:00Z',
    readAt: '2026-11-26T23:00:00Z' },
];

type Call = { url: string; method: string; body?: string };

/** Route-aware fetch stub that records every call. */
function stubFetch(overrides: Record<string, { status: number; body: unknown }> = {}) {
  const calls: Call[] = [];
  const fn = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input);
    const method = init?.method ?? 'GET';
    calls.push({ url, method, body: init?.body as string | undefined });
    const key = `${method} ${url}`;
    const hit = overrides[key];
    const respond = (status: number, body: unknown) => ({
      ok: status < 400, status, statusText: String(status), json: async () => body,
    });
    if (hit) return respond(hit.status, hit.body);
    if (url.startsWith('/api/v1/watchlist/alerts?unread=true')) return respond(200, alerts.filter((a) => !a.readAt));
    if (url.startsWith('/api/v1/watchlist/alerts')) return respond(200, alerts);
    if (key === 'POST /api/v1/watchlist/check') return respond(200, { checked: 2, failed: 1, alerts: 1 });
    if (key === 'POST /api/v1/watchlist/alerts/read-all') return respond(200, { updated: 1 });
    if (method === 'POST' && url === '/api/v1/watchlist') return respond(200, { ...items[0], symbol: 'NVDA', id: 3 });
    if (method === 'DELETE' || url.endsWith('/read')) return respond(204, null);
    if (url === '/api/v1/watchlist') return respond(200, items);
    return respond(200, {});
  });
  vi.stubGlobal('fetch', fn);
  return calls;
}

afterEach(() => vi.unstubAllGlobals());

/** Row for a symbol in the Watchlist table (symbols also appear in the alerts table). */
async function watchRow(sym: string) {
  const panel = screen.getByRole('heading', { name: 'Watchlist' }).closest('.panel') as HTMLElement;
  return (await within(panel).findByText(sym)).closest('tr')!;
}

describe('WatchlistView', () => {
  it('lists watched symbols with state, levels, distance and check errors', async () => {
    stubFetch();
    render(<WatchlistView />);
    const row = await watchRow('AAPL');
    expect(within(row).getByText('APPROACHING ENTRY')).toBeInTheDocument();
    expect(within(row).getByText('360.00')).toBeInTheDocument();   // entry
    expect(within(row).getByText('340.00')).toBeInTheDocument();   // stop
    expect(within(row).getByText('-2.8%')).toBeInTheDocument();    // 350 vs entry 360
    expect(within(row).getByText('+2.9%')).toBeInTheDocument();    // 350 vs stop 340
    const msft = await watchRow('MSFT');
    expect(within(msft).getByText(/no stop/i)).toBeInTheDocument();
    expect(within(msft).getByText(/timeout/)).toBeInTheDocument();
  });

  it('shows alerts newest first and marks unread ones', async () => {
    stubFetch();
    render(<WatchlistView />);
    const breakout = await screen.findByText(/Confirmed breakout/);
    expect(breakout.closest('tr')).toHaveClass('unread');
    expect(screen.getByText(/Stop hit: daily low/).closest('tr')).not.toHaveClass('unread');
  });

  it('adds a symbol and reloads the list', async () => {
    const calls = stubFetch();
    render(<WatchlistView />);
    await watchRow('AAPL');
    fireEvent.change(screen.getByPlaceholderText('SYMBOL'), { target: { value: 'nvda' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add' }));
    await screen.findByText(/Added NVDA/);
    const post = calls.find((c) => c.method === 'POST' && c.url === '/api/v1/watchlist');
    expect(JSON.parse(post!.body!)).toEqual({ symbol: 'nvda' });
  });

  it('shows the server reason when adding fails', async () => {
    stubFetch({ 'POST /api/v1/watchlist': { status: 400, body: { detail: 'AAPL is already on the watchlist' } } });
    render(<WatchlistView />);
    await watchRow('AAPL');
    fireEvent.change(screen.getByPlaceholderText('SYMBOL'), { target: { value: 'AAPL' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add' }));
    expect(await screen.findByText('AAPL is already on the watchlist')).toBeInTheDocument();
  });

  it('check now reports the summary; mark all read and remove call the API', async () => {
    const calls = stubFetch();
    render(<WatchlistView />);
    await watchRow('AAPL');
    fireEvent.click(screen.getByRole('button', { name: 'Check now' }));
    expect(await screen.findByText(/Checked 2 · 1 failed · 1 new alert/)).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Mark all read' }));
    await waitFor(() => expect(calls.some((c) => c.url === '/api/v1/watchlist/alerts/read-all')).toBe(true));

    const row = await watchRow('MSFT');
    fireEvent.click(within(row).getByRole('button', { name: 'Remove' }));
    await waitFor(() => expect(calls.some((c) => c.method === 'DELETE' && c.url === '/api/v1/watchlist/MSFT'))
      .toBe(true));
  });
});

describe('App watchlist badge', () => {
  it('shows the unread alert count on the Watchlist tab', async () => {
    stubFetch();
    render(<App />);
    const tab = screen.getByRole('button', { name: /^Watchlist/ });
    await waitFor(() => expect(within(tab).getByText('1')).toBeInTheDocument());
  });
});
