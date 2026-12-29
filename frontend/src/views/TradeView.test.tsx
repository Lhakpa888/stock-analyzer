import { describe, it, expect, vi, afterEach } from 'vitest';
import '@testing-library/jest-dom/vitest';
import { render, screen, fireEvent, waitFor, within } from '@testing-library/react';
import nvda from './__fixtures__/nvda-analysis.json';
import baba from './__fixtures__/baba-analysis.json';
import type { TradeOrder, TradeOverview, TradeReview } from '../api';
import TradeView from './TradeView';
import AnalyzeView from './AnalyzeView';
import { openOnTrade, takePendingTrade } from '../tradeLink';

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

const T = '/api/v1/trading';

const position: TradeOverview['positions'][number] = {
  symbol: 'F', shares: 10, sellableShares: 10, avgEntryPrice: 12, currentPrice: 12.5, marketValue: 125,
  unrealizedPnl: 0.046, stops: [{ shares: 10, stopPrice: 11.25, expiresAt: '2027-03-29T20:00:00Z' }],
  unprotectedShares: 0, suggestedStop: 11.25,
};
const openBuy: TradeOverview['openOrders'][number] = {
  id: 'alp-1', symbol: 'T', side: 'buy', type: 'limit', status: 'new', shares: 5, filledShares: 0,
  filledAvgPrice: null, limitPrice: 24, stopPrice: null, submittedAt: '2026-12-29T14:37:18Z',
  expiresAt: '2027-03-29T20:00:00Z',
};
const overview: TradeOverview = {
  mode: 'PRACTICE', offReason: null, maxOrderUsd: 1000, marketOpen: true, nextOpen: '2026-12-30T14:30:00Z',
  cash: 1000, availableCash: 880, positions: [position], openOrders: [openBuy], history: [], problems: [],
};
const review: TradeReview = {
  id: 7, mode: 'PRACTICE', kind: 'BUY', symbol: 'F', shares: 10, price: 12.6, total: 126, stopPrice: 11.25,
  keptShares: 0, estimatedLoss: 13.5, quote: { price: 12.5, time: '2026-12-29T14:59:30Z', feed: 'iex' },
  expiresOn: '2027-03-29', warnings: ['Your limit is above the last price'],
};
const order = (o: Partial<TradeOrder>): TradeOrder => ({
  id: 7, clientOrderId: 'stock-app-1', mode: 'PRACTICE', kind: 'BUY', symbol: 'F', shares: 10, price: 12.6,
  stopPrice: 11.25, status: 'ACCEPTED', alpacaOrderId: 'alp-9', message: null,
  createdAt: '2026-12-29T15:00:00Z', updatedAt: '2026-12-29T15:00:00Z', ...o,
});

type Call = { url: string; method: string; body: Record<string, unknown> | null; headers: Record<string, string> };

/** Fake backend: `routes` override or add answers, keyed "METHOD path". */
function stub(routes: Record<string, { status?: number; body: unknown }> = {}) {
  const calls: Call[] = [];
  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input);
    const method = init?.method ?? 'GET';
    calls.push({ url, method, body: init?.body ? JSON.parse(String(init.body)) : null,
      headers: (init?.headers ?? {}) as Record<string, string> });
    const all: Record<string, { status?: number; body: unknown }> = {
      [`GET ${T}/overview`]: { body: overview }, [`POST ${T}/reviews`]: { body: review },
      [`POST ${T}/orders/7/submit`]: { body: order({}) }, ...routes,
    };
    const hit = all[`${method} ${url}`] ?? { body: url.includes('/candles') ? { ticker: 'X', candles: [], analysis: null } : {} };
    const status = hit.status ?? 200;
    return { ok: status < 400, status, statusText: String(status), json: async () => hit.body };
  }));
  return calls;
}
const posts = (calls: Call[], path: string) => calls.filter((c) => c.method === 'POST' && c.url === T + path);
const type = (label: string, value: string) => fireEvent.change(screen.getByLabelText(label), { target: { value } });

async function reviewABuy() {
  await screen.findByLabelText('Ticker');
  type('Ticker', 'f'); type('Shares', '10'); type('Limit price', '12.60'); type('Stop price', '11.25');
  fireEvent.click(screen.getByRole('button', { name: 'Review buy' }));
  return screen.findByRole('region', { name: 'Review order' });
}

afterEach(() => { vi.unstubAllGlobals(); takePendingTrade(); });

describe('Trade tab', () => {
  it('shows cash, positions with their stop and expiry, and open orders', async () => {
    stub();
    render(<TradeView />);
    expect(await screen.findByText(/practice account/i)).toBeInTheDocument();
    expect(screen.getByText('$1,000.00')).toBeInTheDocument();
    expect(screen.getByText('$880.00')).toBeInTheDocument();
    const row = within(screen.getByRole('table', { name: 'Positions' })).getByText('F').closest('tr')!;
    expect(row).toHaveTextContent('$11.25');
    expect(row).toHaveTextContent('$0.05'); // money is in cents, even when it is less than a dollar
    expect(row).toHaveTextContent('Mar 29, 2027');
    expect(screen.getByRole('table', { name: 'Open orders' })).toHaveTextContent('T');
    expect(screen.queryByText('REAL MONEY')).not.toBeInTheDocument();
  });

  it('shows a red REAL MONEY banner in real mode, also on the review', async () => {
    stub({ [`GET ${T}/overview`]: { body: { ...overview, mode: 'REAL' } },
      [`POST ${T}/reviews`]: { body: { ...review, mode: 'REAL' } } });
    render(<TradeView />);
    expect(await screen.findByRole('alert')).toHaveTextContent('REAL MONEY');
    expect(screen.getByRole('alert')).toHaveClass('real-money');
    const panel = await reviewABuy();
    expect(panel).toHaveTextContent('REAL MONEY');
    expect(within(panel).getByRole('button', { name: 'Place REAL order' })).toBeInTheDocument();
  });

  it('explains why trading is off and offers no way to order', async () => {
    stub({ [`GET ${T}/overview`]: { body: { ...overview, offReason: 'Trading is off because TRADING_MODE=OFF.',
      marketOpen: null, nextOpen: null, cash: null, availableCash: null, positions: [], openOrders: [] } } });
    render(<TradeView />);
    expect(await screen.findByText('Trading is off because TRADING_MODE=OFF.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Review buy' })).not.toBeInTheDocument();
  });

  it('reviews a buy first and places it only on the second click', async () => {
    const calls = stub();
    render(<TradeView />);
    const panel = await reviewABuy();
    expect(posts(calls, '/reviews')[0].body).toEqual(
      { kind: 'BUY', symbol: 'F', shares: 10, limitPrice: 12.6, stopPrice: 11.25 });
    for (const text of ['Practice', '10 shares of F', '$12.60', '$126.00', '$11.25', '$13.50', 'below the stop',
      'Mar 29, 2027', '9:59:30 AM ET', 'Your limit is above the last price']) {
      expect(panel).toHaveTextContent(text);
    }
    expect(posts(calls, '/orders/7/submit')).toHaveLength(0);

    fireEvent.click(within(panel).getByRole('button', { name: 'Place practice order' }));
    expect(await screen.findByText(/Alpaca accepted your buy of 10 F/)).toBeInTheDocument();
    expect(posts(calls, '/orders/7/submit')).toHaveLength(1);
    expect(screen.queryByRole('region', { name: 'Review order' })).not.toBeInTheDocument();
    expect(calls.filter((c) => c.url.startsWith(T)).every((c) => c.headers['X-Stock-App-Trade'] === '1')).toBe(true);
  });

  it('sends one order when Place is clicked twice quickly', async () => {
    const calls = stub();
    render(<TradeView />);
    const button = within(await reviewABuy()).getByRole('button', { name: 'Place practice order' });
    fireEvent.click(button);
    fireEvent.click(button);
    await screen.findByText(/Alpaca accepted your buy/);
    expect(posts(calls, '/orders/7/submit')).toHaveLength(1);
  });

  it('Back leaves the review without placing anything and keeps the form', async () => {
    const calls = stub();
    render(<TradeView />);
    fireEvent.click(within(await reviewABuy()).getByRole('button', { name: 'Back' }));
    expect(screen.getByLabelText('Limit price')).toHaveValue('12.60');
    expect(posts(calls, '/orders/7/submit')).toHaveLength(0);
  });

  it('refuses part shares before asking the server', async () => {
    const calls = stub();
    render(<TradeView />);
    await screen.findByLabelText('Ticker');
    type('Ticker', 'F'); type('Shares', '1.5'); type('Limit price', '12'); type('Stop price', '11');
    fireEvent.click(screen.getByRole('button', { name: 'Review buy' }));
    expect(await screen.findByText(/whole number of shares/)).toBeInTheDocument();
    expect(posts(calls, '/reviews')).toHaveLength(0);
  });

  it("shows the server's reason when an order is not allowed", async () => {
    stub({ [`POST ${T}/reviews`]: { status: 409, body: { detail: 'You have $5.00 of cash available.' } } });
    render(<TradeView />);
    await screen.findByLabelText('Ticker');
    type('Ticker', 'F'); type('Shares', '1'); type('Limit price', '12'); type('Stop price', '11');
    fireEvent.click(screen.getByRole('button', { name: 'Review buy' }));
    expect(await screen.findByText('You have $5.00 of cash available.')).toBeInTheDocument();
  });

  it("shows Alpaca's own reason when it refuses the order", async () => {
    stub({ [`POST ${T}/orders/7/submit`]: { body: order({ status: 'REJECTED', message: 'Alpaca refused the order: insufficient buying power' }) } });
    render(<TradeView />);
    fireEvent.click(within(await reviewABuy()).getByRole('button', { name: 'Place practice order' }));
    const message = await screen.findByText(/insufficient buying power/);
    expect(message).toHaveClass('error');
  });

  it('says to look at the orders first when placing got no answer', async () => {
    stub({ [`POST ${T}/orders/7/submit`]: { status: 502, body: null } });
    render(<TradeView />);
    fireEvent.click(within(await reviewABuy()).getByRole('button', { name: 'Place practice order' }));
    expect(await screen.findByText(/look at your orders below before trying again/i)).toBeInTheDocument();
    expect(screen.queryByRole('region', { name: 'Review order' })).not.toBeInTheDocument();
  });

  it('sells part of a position after a review that shows what stays protected', async () => {
    const calls = stub({ [`POST ${T}/reviews`]: { body: { ...review, kind: 'SELL', shares: 4, price: 12.5, total: 50,
      keptShares: 6, estimatedLoss: 7.5, warnings: [] } } });
    render(<TradeView />);
    fireEvent.change(await screen.findByLabelText('Shares of F to sell'), { target: { value: '4' } });
    fireEvent.click(screen.getByRole('button', { name: 'Sell F' }));
    const panel = await screen.findByRole('region', { name: 'Review order' });
    expect(posts(calls, '/reviews')[0].body).toEqual({ kind: 'SELL', symbol: 'F', shares: 4 });
    expect(panel).toHaveTextContent('Sell 4 shares of F');
    expect(panel).toHaveTextContent('about $12.50');
    expect(panel).toHaveTextContent('You keep 6 shares');
    expect(panel).toHaveTextContent('$7.50');
  });

  it('offers to sell the whole position by default', async () => {
    stub();
    render(<TradeView />);
    expect(await screen.findByLabelText('Shares of F to sell')).toHaveValue('10');
  });

  it('warns about shares without a stop and offers to protect them', async () => {
    const calls = stub({ [`GET ${T}/overview`]: { body: { ...overview, positions: [
      { ...position, stops: [], unprotectedShares: 4, suggestedStop: 11.25 }],
      openOrders: [{ ...openBuy, symbol: 'F', filledShares: 4, status: 'partially_filled' }] } } });
    render(<TradeView />);
    expect(await screen.findByText(/4 shares have NO STOP/)).toHaveClass('no-stop');
    expect(screen.getByLabelText('Stop price for F')).toHaveValue('11.25');
    fireEvent.click(screen.getByRole('button', { name: 'Cancel the rest and protect my shares' }));
    await waitFor(() => expect(posts(calls, '/reviews')[0].body).toEqual({ kind: 'STOP', symbol: 'F', stopPrice: 11.25 }));
  });

  it('cancels all unfilled buys and passes on any problem', async () => {
    const calls = stub({ [`POST ${T}/cancel-buys`]: { body: { cancelled: 1, problems: ['F: 4 shares have NO STOP.'] } } });
    render(<TradeView />);
    fireEvent.click(await screen.findByRole('button', { name: 'Cancel all unfilled buys' }));
    expect(await screen.findByText(/Cancelled 1 buy/)).toBeInTheDocument();
    expect(screen.getByText('F: 4 shares have NO STOP.')).toHaveClass('error');
    expect(posts(calls, '/cancel-buys')).toHaveLength(1);
  });

  it('shows the current orders again when cancelling fails halfway', async () => {
    const calls = stub({ [`POST ${T}/cancel-buys`]: { status: 503, body: { detail: 'Alpaca did not answer' } } });
    render(<TradeView />);
    fireEvent.click(await screen.findByRole('button', { name: 'Cancel all unfilled buys' }));
    expect(await screen.findByText(/Alpaca did not answer/)).toHaveClass('error');
    expect(calls.filter((c) => c.url === `${T}/overview`)).toHaveLength(2);
  });

  it('shows a missing stop as an error even when the order itself went through', async () => {
    stub({ [`POST ${T}/orders/7/submit`]: { body: order({ kind: 'SELL', message: 'Sold 4 F. WARNING: 6 shares have NO STOP.' }) } });
    render(<TradeView />);
    await reviewABuy();
    fireEvent.click(await screen.findByRole('button', { name: /^Place/ }));
    expect(await screen.findByText(/6 shares have NO STOP/)).toHaveClass('error');
  });

  it('has nothing to cancel when only stops are open', async () => {
    stub({ [`GET ${T}/overview`]: { body: { ...overview, openOrders: [{ ...openBuy, side: 'sell', type: 'stop' }] } } });
    render(<TradeView />);
    expect(await screen.findByRole('button', { name: 'Cancel all unfilled buys' })).toBeDisabled();
  });

  it('shows an unknown order until Check again settles it', async () => {
    const calls = stub({
      [`GET ${T}/overview`]: { body: { ...overview, problems: [order({ status: 'UNKNOWN', message: 'Alpaca did not answer' })] } },
      [`POST ${T}/orders/7/check`]: { body: order({ status: 'ACCEPTED' }) },
    });
    render(<TradeView />);
    const table = await screen.findByRole('table', { name: 'Orders not placed or not confirmed' });
    expect(table).toHaveTextContent('Unknown');
    expect(table).toHaveTextContent('Alpaca did not answer');
    fireEvent.click(within(table).getByRole('button', { name: 'Check again' }));
    await waitFor(() => expect(posts(calls, '/orders/7/check')).toHaveLength(1));
  });
});

describe('Buy on Analyze', () => {
  const analysis = (body: unknown) => ({ 'GET /api/v1/stocks/X/analysis': { body } });

  async function analyzeAndBuy(body: unknown) {
    stub(analysis(body));
    const onTrade = vi.fn();
    render(<AnalyzeView onTrade={onTrade} />);
    fireEvent.change(screen.getByPlaceholderText('TICKER'), { target: { value: 'x' } });
    fireEvent.click(screen.getByRole('button', { name: 'Analyze' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Buy' }));
    return onTrade.mock.calls[0][0];
  }

  it('hands over the ticker, entry and stop', async () => {
    const setup = { ...nvda.tradeSetup, status: 'ACTIVE', entry: 187.123, stop: 172.456 };
    expect(await analyzeAndBuy({ ...nvda, tradeSetup: setup })).toEqual({ ticker: nvda.ticker, entry: 187.123, stop: 172.456 });
  });

  it('hands over only the ticker when the setup has no entry', async () => {
    const setup = { ...baba.tradeSetup, entry: null, stop: null };
    expect(await analyzeAndBuy({ ...baba, tradeSetup: setup })).toEqual({ ticker: baba.ticker, entry: null, stop: null });
  });

  it('fills in the Trade form once, rounded to prices Alpaca accepts', async () => {
    stub();
    openOnTrade({ ticker: 'NVDA', entry: 187.129, stop: 172.451 });
    const { unmount } = render(<TradeView />);
    expect(await screen.findByLabelText('Ticker')).toHaveValue('NVDA');
    expect(screen.getByLabelText('Limit price')).toHaveValue('187.13');
    expect(screen.getByLabelText('Stop price')).toHaveValue('172.45');
    expect(screen.getByText(/filled in from Analyze/i)).toBeInTheDocument();
    unmount();
    render(<TradeView />);
    expect(await screen.findByLabelText('Ticker')).toHaveValue('');
  });

  it('leaves the prices blank when there is no entry', async () => {
    stub();
    openOnTrade({ ticker: 'BABA', entry: null, stop: null });
    render(<TradeView />);
    expect(await screen.findByLabelText('Ticker')).toHaveValue('BABA');
    expect(screen.getByLabelText('Limit price')).toHaveValue('');
    expect(screen.getByLabelText('Stop price')).toHaveValue('');
  });
});
