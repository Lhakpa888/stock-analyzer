import { describe, it, expect, vi, afterEach } from 'vitest';
import '@testing-library/jest-dom/vitest';
import { act, render, screen, fireEvent, within } from '@testing-library/react';
import ManagersView from './ManagersView';
import type { ManagerHolding, ManagerSnapshot, ManagersLoadStatus } from '../api';

const berkshire: ManagerSnapshot = {
  cik: '0001067983', name: 'BERKSHIRE HATHAWAY INC', active: true, lastLoadedAt: '2026-12-26T13:00:05Z',
  lastError: null, latestPeriod: '2026-09-30', latestFiling: '2026-11-14', holdings: 41,
};
const pershing: ManagerSnapshot = {
  cik: '0001336528', name: 'Pershing Square Capital Management, L.P.', active: true,
  lastLoadedAt: '2026-12-26T13:01:10Z', lastError: 'SEC returned 503', latestPeriod: '2026-06-30',
  latestFiling: '2026-08-14', holdings: 9,
};
const idle: ManagersLoadStatus = {
  available: true, running: false, lastStartedAt: null, lastFinishedAt: null, lastSummary: null, lastError: null,
  unavailableReason: null,
};
const holdings: ManagerHolding[] = [
  { cusip: '037833100', ticker: 'AAPL', issuer: 'APPLE INC', shares: 280_000_000, valueUsd: 69_900_000_000,
    weightPct: 26.4, change: 'REDUCED', sharesChangePct: -25 },
  { cusip: '00000X000', ticker: null, issuer: 'SOME PRIVATE TRUST', shares: 1_000, valueUsd: 12_300, weightPct: 0.1,
    change: 'NEW', sharesChangePct: null },
  { cusip: '172967424', ticker: 'C', issuer: 'CITIGROUP INC', shares: 0, valueUsd: 0, weightPct: null,
    change: 'SOLD_OUT', sharesChangePct: -100 },
];

type Reply = { status?: number; body?: unknown };
type Handler = (url: string, method: string, body: unknown) => Reply;

function serve(handler: Handler) {
  const fn = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const method = init?.method ?? 'GET';
    const { status = 200, body } = handler(String(input), method, init?.body ? JSON.parse(String(init.body)) : null);
    return {
      ok: status < 400, status, statusText: status >= 400 ? 'Bad Request' : 'OK', json: async () => body,
    };
  });
  globalThis.fetch = fn as unknown as typeof fetch;
  return fn;
}

/** A server with fixed managers and load status, plus the holdings and per-call overrides. */
function server(managers: ManagerSnapshot[], status: ManagersLoadStatus, extra?: Handler) {
  return serve((url, method, body) => {
    const own = extra?.(url, method, body);
    if (own) return own;
    if (url.endsWith('/load-status')) return { body: status };
    if (url.endsWith('/holdings')) return { body: holdings };
    if (url.endsWith('/api/v1/managers') && method === 'GET') return { body: managers };
    return { status: 404, body: { detail: `unexpected ${method} ${url}` } };
  });
}

afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
});

describe('ManagersView', () => {
  it('lists each fund with its quarter, filing date, holdings, last load and any error', async () => {
    server([berkshire, pershing], idle);
    render(<ManagersView />);

    const table = await screen.findByRole('table', { name: 'Tracked funds' });
    const rows = within(table).getAllByRole('row').slice(1);
    expect(rows).toHaveLength(2);
    expect(rows[0]).toHaveTextContent('BERKSHIRE HATHAWAY INC');
    expect(rows[0]).toHaveTextContent('2026-09-30');
    expect(rows[0]).toHaveTextContent('2026-11-14');
    expect(rows[0]).toHaveTextContent('41');
    expect(rows[0]).toHaveTextContent('None');
    expect(rows[1]).toHaveTextContent('Error: SEC returned 503');
    expect(screen.getByText(/not live trades/)).toHaveTextContent(/up to 45 days after the quarter ends/);
    expect(screen.getByRole('button', { name: 'Load filings now' })).toBeEnabled();
    expect(screen.queryByText(/No filings are loaded yet/)).not.toBeInTheDocument();
  });

  it('shows a fund\'s holdings with change labels, Analyze links, and the company name for unknown tickers', async () => {
    server([berkshire], idle);
    const onAnalyze = vi.fn();
    render(<ManagersView onAnalyze={onAnalyze} />);
    fireEvent.click(await screen.findByRole('button', { name: 'Show holdings of BERKSHIRE HATHAWAY INC' }));

    const table = await screen.findByRole('table', { name: 'BERKSHIRE HATHAWAY INC holdings' });
    const rows = within(table).getAllByRole('row').slice(1);
    expect(rows[0]).toHaveTextContent('AAPLAPPLE INC280,000,000$69.9B26.4%Reduced');
    expect(rows[1]).toHaveTextContent('SOME PRIVATE TRUST');
    expect(within(rows[1]).queryByRole('button')).not.toBeInTheDocument();
    expect(rows[1]).toHaveTextContent('New');
    expect(rows[2]).toHaveTextContent('Sold out');
    fireEvent.click(within(rows[0]).getByRole('button', { name: 'AAPL' }));
    expect(onAnalyze).toHaveBeenCalledWith('AAPL');
  });

  it('says when nothing has loaded yet and points to the load button', async () => {
    server([{ ...berkshire, lastLoadedAt: null, latestPeriod: null, latestFiling: null, holdings: 0 }], idle);
    render(<ManagersView />);

    expect(await screen.findByText('No filings are loaded yet. Press Load filings now to get them from SEC.'))
      .toBeInTheDocument();
    expect(screen.getByRole('table', { name: 'Tracked funds' })).toHaveTextContent('Never');
  });

  it('shows progress while a load runs, then how many filings loaded and which managers failed', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    let status: ManagersLoadStatus = idle;
    const fetchMock = server([berkshire, pershing], idle, (url, method) => {
      if (url.endsWith('/load') && method === 'POST') {
        status = { ...idle, running: true, lastStartedAt: '2026-12-27T15:00:00Z' };
        return { body: { accepted: true } };
      }
      if (url.endsWith('/load-status')) return { body: status };
      return undefined as unknown as Reply;
    });
    render(<ManagersView />);
    fireEvent.click(await screen.findByRole('button', { name: 'Load filings now' }));

    expect(await screen.findByRole('button', { name: 'Loading filings…' })).toBeDisabled();
    await act(async () => { await vi.advanceTimersByTimeAsync(2000); });
    expect(screen.getByRole('status')).toHaveTextContent(/Loading filings from SEC/);

    status = {
      ...idle, lastStartedAt: '2026-12-27T15:00:00Z', lastFinishedAt: '2026-12-27T15:02:00Z',
      lastSummary: { managers: 2, failed: 1, filingsLoaded: 3, cusipsMapped: 40,
        results: [{ cik: '0001067983', filingsLoaded: 3, error: null },
          { cik: '0001336528', filingsLoaded: 0, error: 'SEC returned 503' }] },
    };
    await act(async () => { await vi.advanceTimersByTimeAsync(2000); });
    expect(await screen.findByText(/Loaded 3 new filings for 2 managers/)).toHaveTextContent(
      'Loaded 3 new filings for 2 managers. Failed: Pershing Square Capital Management, L.P. (SEC returned 503).');
    expect(screen.getByRole('button', { name: 'Load filings now' })).toBeEnabled();

    const calls = fetchMock.mock.calls.length;
    await act(async () => { await vi.advanceTimersByTimeAsync(10_000); });
    expect(fetchMock.mock.calls.length).toBe(calls + 0); // no more status checks once the load has ended
  });

  it('stops checking the load status when the owner leaves the tab', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const running = { ...idle, running: true, lastStartedAt: '2026-12-27T15:00:00Z' };
    const fetchMock = server([berkshire], running);
    const { unmount } = render(<ManagersView />);
    await screen.findByRole('button', { name: 'Loading filings…' });

    unmount();
    const calls = fetchMock.mock.calls.length;
    await act(async () => { await vi.advanceTimersByTimeAsync(10_000); });
    expect(fetchMock.mock.calls.length).toBe(calls);
  });

  it('rejects a bad CIK before asking the server, and shows the server\'s reason for a duplicate', async () => {
    const fetchMock = server([berkshire], idle, (url, method, body) => {
      if (url.endsWith('/api/v1/managers') && method === 'POST') {
        return { status: 400, body: { detail: `CIK ${String((body as { cik: string }).cik).padStart(10, '0')} is already tracked` } };
      }
      return undefined as unknown as Reply;
    });
    render(<ManagersView />);
    await screen.findByRole('table', { name: 'Tracked funds' });
    const input = screen.getByLabelText('SEC number (CIK)');

    fireEvent.change(input, { target: { value: 'BRK' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add fund' }));
    expect(screen.getByText('A CIK is 1 to 10 digits, for example 1067983.')).toBeInTheDocument();
    expect(fetchMock.mock.calls.some(([, init]) => (init as RequestInit | undefined)?.method === 'POST')).toBe(false);

    fireEvent.change(input, { target: { value: '1067983' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add fund' }));
    expect(await screen.findByText('Could not add CIK 1067983: CIK 0001067983 is already tracked')).toBeInTheDocument();
    expect(screen.getByText(/the CIK is the number shown next to the name/)).toBeInTheDocument();
  });

  it('adds a fund by CIK and starts loading it', async () => {
    let added = false;
    server([berkshire], idle, (url, method) => {
      if (url.endsWith('/api/v1/managers') && method === 'POST') {
        added = true;
        return { body: { cik: '0001336528', name: 'Pershing Square Capital Management, L.P.' } };
      }
      if (url.endsWith('/api/v1/managers') && method === 'GET' && added) {
        return { body: [berkshire, { ...pershing, lastLoadedAt: null, lastError: null }] };
      }
      return undefined as unknown as Reply;
    });
    render(<ManagersView />);
    await screen.findByRole('table', { name: 'Tracked funds' });
    fireEvent.change(screen.getByLabelText('SEC number (CIK)'), { target: { value: '1336528' } });
    fireEvent.click(screen.getByRole('button', { name: 'Add fund' }));

    expect(await screen.findByText(/Added CIK 1336528/)).toBeInTheDocument();
    expect(await screen.findByRole('button', { name: /Show holdings of Pershing/ })).toBeInTheDocument();
  });

  it('removes a fund only after a confirmation', async () => {
    let removed = false;
    const fetchMock = server([berkshire, pershing], idle, (url, method) => {
      if (method === 'DELETE') {
        removed = true;
        return { status: 204 };
      }
      if (url.endsWith('/api/v1/managers') && method === 'GET' && removed) return { body: [berkshire] };
      return undefined as unknown as Reply;
    });
    const confirm = vi.spyOn(window, 'confirm').mockReturnValueOnce(false).mockReturnValueOnce(true);
    render(<ManagersView />);
    const button = await screen.findByRole('button', { name: /Remove Pershing/ });

    fireEvent.click(button);
    expect(confirm).toHaveBeenCalledWith(expect.stringContaining('Stop tracking Pershing Square'));
    expect(fetchMock.mock.calls.some(([, init]) => (init as RequestInit | undefined)?.method === 'DELETE')).toBe(false);

    fireEvent.click(button);
    expect(await screen.findByText('Stopped tracking Pershing Square Capital Management, L.P..')).toBeInTheDocument();
    expect(fetchMock).toHaveBeenCalledWith('/api/v1/managers/0001336528', expect.objectContaining({ method: 'DELETE' }));
    expect(screen.queryByRole('button', { name: /Remove Pershing/ })).not.toBeInTheDocument();
  });

  it('in DEMO mode explains that loading needs live mode and turns off load and add', async () => {
    server([berkshire], {
      ...idle, available: false,
      unavailableReason: '13F loading needs LIVE data mode (DATA_MODE=LIVE); DEMO mode shows no real filings.',
    });
    render(<ManagersView />);

    expect(await screen.findByRole('note')).toHaveTextContent('13F loading needs LIVE data mode');
    expect(screen.getByRole('button', { name: 'Load filings now' })).toBeDisabled();
    expect(screen.getByLabelText('SEC number (CIK)')).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Add fund' })).toBeDisabled();
  });

  it('says clearly when SEC_USER_AGENT is not set', async () => {
    server([berkshire], {
      ...idle, available: false,
      unavailableReason: 'SEC_USER_AGENT is not set. SEC requires a contact e-mail in it before filings can be '
        + 'loaded; add it to secret.env and restart the app.',
    });
    render(<ManagersView />);

    expect(await screen.findByRole('note')).toHaveTextContent(/^SEC_USER_AGENT is not set/);
    expect(screen.getByRole('button', { name: 'Load filings now' })).toBeDisabled();
  });
});
