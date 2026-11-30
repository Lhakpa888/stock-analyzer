import { describe, it, expect, vi, afterEach } from 'vitest';
import '@testing-library/jest-dom/vitest';
import { render, screen, fireEvent, waitFor, within } from '@testing-library/react';
import baba from './__fixtures__/baba-analysis.json';
import msft from './__fixtures__/msft-analysis.json';
import googl from './__fixtures__/googl-analysis.json';
import nvda from './__fixtures__/nvda-analysis.json';
import AnalyzeView from './AnalyzeView';

// lightweight-charts needs canvas — stub it so AnalyzeView's embedded CandleChart mounts cleanly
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
import App from '../App';

// Fixture = real GET /api/v1/stocks/BABA/analysis payload, captured 2026-11-14.
// Regression: the page previously crashed calling .map on fields that do not
// exist in this shape (explanation.supportingReasons, tradeSetup.reasons).

// Route-aware: /candles gets an (empty) candles payload, everything else the analysis fixture.
const fetchMock = (payload: unknown, ok = true, status = 200) =>
  vi.fn(async (input: RequestInfo | URL) => {
    const url = String(input);
    const body = url.includes('/candles') ? { ticker: 'X', candles: [], analysis: null } : payload;
    return { ok, status, statusText: 'OK', json: async () => body };
  }) as unknown as typeof fetch;

async function analyzeBaba() {
  render(<AnalyzeView />);
  fireEvent.change(screen.getByPlaceholderText('TICKER'), { target: { value: 'BABA' } });
  fireEvent.click(screen.getByRole('button', { name: 'Analyze' }));
  await waitFor(() => screen.getAllByText(/Alibaba Group/i));
}

describe('AnalyzeView with the real BABA response', () => {
  afterEach(() => vi.unstubAllGlobals());

  it('renders company name, ticker, classification and market regime without crashing', async () => {
    vi.stubGlobal('fetch', fetchMock(baba));
    await analyzeBaba();
    expect(screen.getAllByText(/Alibaba Group/i).length).toBeGreaterThan(0);
    
    expect(screen.getAllByText('AVOID').length).toBeGreaterThan(0);
    expect(screen.getAllByText(/market: unfavorable/i).length).toBeGreaterThan(0);
  });

  it('renders CAN SLIM, technical and institutional scores', async () => {
    vi.stubGlobal('fetch', fetchMock(baba));
    await analyzeBaba();
    expect(screen.getAllByText(/institutional conviction/i).length).toBeGreaterThan(0);
    expect(screen.getAllByText(/completeness 61%/i).length).toBeGreaterThan(0);
  });

  it('renders the explanation: why it failed, invalidators and missing evidence', async () => {
    vi.stubGlobal('fetch', fetchMock(baba));
    await analyzeBaba();
    expect(screen.getAllByText(/classified AVOID/i).length).toBeGreaterThan(0);
    expect(
      screen.getAllByText(/CAN SLIM 10\.0 is below the 55 watchlist threshold/i).length,
    ).toBeGreaterThan(0);
    expect(screen.getAllByText(/What invalidates this/i).length).toBeGreaterThan(0);
    expect(screen.getAllByText(/Missing evidence/i).length).toBeGreaterThan(0);
  });

  it('renders the rejected trade setup with its notes instead of crashing on entry=null', async () => {
    vi.stubGlobal('fetch', fetchMock(baba));
    await analyzeBaba();
    expect(screen.getAllByText('REJECTED').length).toBeGreaterThan(0);
expect(screen.getAllByText(/below the long-term moving average/i).length).toBeGreaterThan(0);
  });

  it('renders classification reasons and risk flags', async () => {
    vi.stubGlobal('fetch', fetchMock(baba));
    await analyzeBaba();
    expect(screen.getAllByText(/most stocks follow the general market/i).length).toBeGreaterThan(0);
    expect(screen.getAllByText(/Technical score 5\.0 < 70/i).length).toBeGreaterThan(0);
  });

  it('adds the analyzed ticker to the watchlist', async () => {
    const fm = fetchMock(baba);
    vi.stubGlobal('fetch', fm);
    await analyzeBaba();
    fireEvent.click(screen.getByRole('button', { name: 'Add to watchlist' }));
    expect(await screen.findByText(/Added BABA to watchlist/)).toBeInTheDocument();
    const post = (fm as unknown as ReturnType<typeof vi.fn>).mock.calls
      .find(([url, init]) => String(url) === '/api/v1/watchlist' && init?.method === 'POST');
    expect(JSON.parse(post![1].body)).toEqual({ symbol: 'BABA' });
  });

  it('shows the API error on failure without crashing', async () => {
    vi.stubGlobal('fetch', fetchMock({ detail: 'Ticker not found' }, false, 404));
    render(<AnalyzeView />);
    fireEvent.change(screen.getByPlaceholderText('TICKER'), { target: { value: 'NOPE' } });
    fireEvent.click(screen.getByRole('button', { name: 'Analyze' }));
    await waitFor(() => screen.getByText(/404/i));
  });
});

describe('AnalyzeView with other live payloads', () => {
  afterEach(() => vi.unstubAllGlobals());

  it.each([
    ['MSFT', msft, 'MICROSOFT CORP'],
    ['GOOGL', googl, 'Alphabet Inc.'],
    ['NVDA', nvda, 'NVIDIA CORP'],
  ])('renders %s without crashing', async (ticker, payload, company) => {
    vi.stubGlobal('fetch', fetchMock(payload));
    render(<AnalyzeView />);
    fireEvent.change(screen.getByPlaceholderText('TICKER'), { target: { value: ticker } });
    fireEvent.click(screen.getByRole('button', { name: 'Analyze' }));
    await waitFor(() => screen.getAllByText(company, { exact: false }));
    expect(screen.getAllByText('AVOID').length).toBeGreaterThan(0);
  });

  it('renders MSFT VALID setup: entry, stop, scenarios and horizons', async () => {
    vi.stubGlobal('fetch', fetchMock(msft));
    render(<AnalyzeView />);
    fireEvent.change(screen.getByPlaceholderText('TICKER'), { target: { value: 'MSFT' } });
    fireEvent.click(screen.getByRole('button', { name: 'Analyze' }));
    await waitFor(() => screen.getAllByText(/MICROSOFT CORP/i));
    expect(screen.getAllByText('VALID').length).toBeGreaterThan(0);
    expect(screen.getAllByText('524.19').length).toBeGreaterThan(0); // entry price
    expect(screen.getByText('Research horizons')).toBeInTheDocument();
    expect(screen.getAllByText(/R:R/i).length).toBeGreaterThan(0); // scenario rows
  });
});

describe('ErrorBoundary', () => {
  afterEach(() => vi.unstubAllGlobals());

  it('contains a render failure to the failing view instead of blanking the app', async () => {
    // malformed payload: sections the view maps over are missing entirely
    vi.stubGlobal('fetch', fetchMock({ ...baba, explanation: null, tradeSetup: null }));
    render(<App />);
    fireEvent.click(within(document.querySelector('nav')!).getByRole('button', { name: 'Analyze' }));
    fireEvent.change(screen.getByPlaceholderText('TICKER'), { target: { value: 'BABA' } });
    fireEvent.click(within(document.querySelector('main')!).getByRole('button', { name: 'Analyze' }));
    await waitFor(() =>
      expect(screen.getByRole('alert') ?? screen.getByText(/something failed/i)).toBeTruthy(),
    );
    expect(screen.getByText('Stock Research')).toBeInTheDocument();
    expect(document.querySelector('main')).not.toBeNull();
  });
});
