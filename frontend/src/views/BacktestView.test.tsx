import { describe, it, expect, vi, afterEach } from 'vitest';
import '@testing-library/jest-dom/vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import BacktestView from './BacktestView';

type Sent = { url: string; body: Record<string, unknown> | null };

function stubFetch(backtest: { status: number; body: unknown }) {
  const sent: Sent[] = [];
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input);
    sent.push({ url, body: init?.body ? JSON.parse(String(init.body)) : null });
    const respond = (status: number, body: unknown) => ({
      ok: status < 400, status, statusText: String(status), json: async () => body,
    });
    if (url === '/api/v1/backtests/strategies') return respond(200, { breakout: 'Breakout' });
    if (url === '/api/v1/backtests') return respond(backtest.status, backtest.body);
    return respond(200, {});
  }));
  return sent;
}

const posted = (sent: Sent[]) => sent.filter((s) => s.url === '/api/v1/backtests').map((s) => s.body);

afterEach(() => vi.unstubAllGlobals());

describe('BacktestView settings', () => {
  it('starts at 5 bps cost, 5 bps slippage, risk-based sizing and 1% risk, sent as 0.01', async () => {
    const sent = stubFetch({ status: 400, body: { detail: 'not under test' } });
    render(<BacktestView />);
    expect(screen.getByLabelText('Cost (bps)')).toHaveValue(5);
    expect(screen.getByLabelText('Slippage (bps)')).toHaveValue(5);
    expect(screen.getByLabelText('Sizing')).toHaveValue('RISK_BASED');
    expect(screen.getByLabelText('Risk per trade (%)')).toHaveValue(1);

    fireEvent.click(screen.getByRole('button', { name: 'Run backtest' }));
    await waitFor(() => expect(posted(sent)).toHaveLength(1));
    expect(posted(sent)[0]).toMatchObject({ costBps: 5, slippageBps: 5, sizing: 'RISK_BASED', riskPct: 0.01 });
  });

  it('hides risk for all-in sizing and does not send it', async () => {
    const sent = stubFetch({ status: 400, body: { detail: 'not under test' } });
    render(<BacktestView />);
    fireEvent.change(screen.getByLabelText('Sizing'), { target: { value: 'ALL_IN' } });
    expect(screen.queryByLabelText('Risk per trade (%)')).not.toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('Cost (bps)'), { target: { value: '2.5' } });

    fireEvent.click(screen.getByRole('button', { name: 'Run backtest' }));
    await waitFor(() => expect(posted(sent)).toHaveLength(1));
    expect(posted(sent)[0]).toMatchObject({ costBps: 2.5, slippageBps: 5, sizing: 'ALL_IN' });
    expect(posted(sent)[0]).not.toHaveProperty('riskPct');
  });

  it("shows the server's error message, not only the status code", async () => {
    stubFetch({ status: 400, body: { detail: 'RISK_BASED sizing needs riskPct above 0 and at most 1 (0.01 = 1%)' } });
    render(<BacktestView />);
    fireEvent.click(screen.getByRole('button', { name: 'Run backtest' }));
    expect(await screen.findByText('RISK_BASED sizing needs riskPct above 0 and at most 1 (0.01 = 1%)'))
      .toBeInTheDocument();
  });
});
