/** Typed client for the /api/v1 endpoints. Fields match the backend records; nullable where the backend emits null. */
import type { ApiDate } from './format';

export interface ScanRun {
  id: number | null;
  status: string;
  triggerSource: string;
  dataMode: string | null;
  universeSize: number;
  analyzedCount: number;
  candidateCount: number;
  skippedCount: number;
  errorMessage: string | null;
  startedAt: string | null;
  finishedAt: string | null;
  /** Analyzed stocks that lacked enough data, and the most common reason. Missing on older servers. */
  insufficientDataCount?: number;
  insufficientDataTopReason?: string | null;
  insufficientDataTopCount?: number;
}

export interface Candidate {
  id: number;
  ticker: string;
  assetType: string | null;
  companyName: string;
  state: string;
  rank: number;
  canSlimScore: number;
  technicalScore: number;
  institutionalScore: number;
  completenessPct: number;
  regime: string;
  lastPrice: number | null;
  asOfDate: string | null;
  entryLevel: number | null;
  invalidationLevel: number | null;
  bestRiskReward: number | null;
  setupPattern: string | null;
  reasons: string[];
  createdAt: string;
}

export interface MarketRegime {
  regime: string;
  asOf: string | null;
  indexes: IndexHealth[];
  evidence: string[];
  missing: string[];
}

export interface IndexHealth {
  symbol: string;
  close: number | null;
  sma50: number | null;
  sma200: number | null;
  distributionDays25: number | null;
  realizedVol20Pct: number | null;
  healthPoints: number;
  sufficientData: boolean;
}

export interface Radar {
  /** Newest COMPLETED run; candidates are its results. Null before any scan has completed. */
  run: ScanRun | null;
  regime: MarketRegime | null;
  candidates: Candidate[];
  /** Newest run when it is RUNNING or FAILED and newer than `run`; null otherwise. */
  latest: ScanRun | null;
}

export interface ComponentScore {
  key: string;
  name: string;
  points: number;
  maxPoints: number;
  status: string;
  evidence: string[];
  warnings: string[];
  missing: string[];
}

export interface CanSlimResult {
  total: number;
  components: ComponentScore[];
  completenessPct: number;
}

export interface HealthComponent {
  key: string;
  name: string;
  points: number;
  maxPoints: number;
  status: string;
  evidence: string[];
}

export interface HealthMetric {
  key: string;
  value: number;
  unit: string;
  periodEnd: string | null;
  filed: string | null;
}

export interface FinancialHealth {
  score: number | null;
  rating: string;
  completenessPct: number;
  balanceSheetType: string;
  components: HealthComponent[];
  metrics: HealthMetric[];
  valuation: {
    marketCap: number | null;
    priceToEarnings: number | null;
    priceToSales: number | null;
    priceToBook: number | null;
    unavailable: string[];
  };
  notes: string[];
  methodologyVersion: string;
}

export interface TradeSetup {
  status: string;
  pattern: string | null;
  currentPrice: number | null;
  entry: number | null;
  entryRationale: string | null;
  stop: number | null;
  stopRationale: string | null;
  riskPerShare: number | null;
  riskPct: number | null;
  distanceFromEntryPct: number | null;
  extended: boolean;
  scenarios: { label: string; target: number; rewardPerShare: number; riskReward: number; assumption: string }[];
  horizons: { label: string; sessions: number; upperBand: number; lowerBand: number; basis: string }[];
  notes: string[];
}

export interface DirectionalBias {
  score: number;
  bias: 'BULLISH' | 'NEUTRAL' | 'BEARISH';
  factors: { name: string; points: number; maxPoints: number; detail: string }[];
  reasons: string[];
  risks: string[];
  expectedRange: { low: number; high: number; horizonDays: number; basis: string } | null;
  method: string;
}

export interface AnalysisReport {
  ticker: string;
  companyName: string;
  timeframe: string;
  asOf: string;
  dataMode: string;
  synthetic: boolean;
  classification: { classification: string; reasons: string[]; riskFlags: string[] };
  canSlim: CanSlimResult;
  technicalScore: ComponentScore;
  institutionalConviction: ComponentScore;
  financialHealth: FinancialHealth | null;
  dataCompletenessPct: number;
  tradeSetup: TradeSetup;
  marketRegime: MarketRegime;
  forecast: DirectionalBias | null;
  strengths: string[];
  weaknesses: string[];
  /** Inputs whose source failed or had no figure today. */
  unavailableMetrics: string[];
  /** Inputs the app has no source for at all. Missing on older saved reports. */
  noSourceMetrics?: string[];
  /** Why the stock is "Insufficient data", or null. */
  dataGap?: DataGap | null;
  dataWarnings: string[];
  explanation: {
    summary: string;
    whyQualified: string[];
    whatInvalidates: string[];
    missingEvidence: string[];
  };
  disclaimer: string;
}

export interface MarketBreadth {
  asOf: string | null;
  universeLabel: string;
  universeSize: number;
  measured: number;
  excludedNoBarOnDate: string[];
  advancers: number;
  decliners: number;
  unchanged: number;
  advanceDeclineRatio: number | null;
  sma50Eligible: number;
  pctAboveSma50: number | null;
  sma200Eligible: number;
  pctAboveSma200: number | null;
  highLowEligible: number;
  newHighs52w: number;
  newLows52w: number;
  notes: string[];
}

export interface DataGap { cause: string; message: string; }

/** The SEC data check: "set"/"not set" only, never the SEC_USER_AGENT value. */
export interface SecCheck {
  used: boolean;
  userAgent?: 'set' | 'not set';
  lastSuccessAt?: string | null;
  lastError?: string | null;
  lastErrorAt?: string | null;
}

export interface IngestionStatus {
  run: {
    available: boolean;
    running: boolean;
    lastStartedAt: string | null;
    lastFinishedAt: string | null;
    lastSummary: {
      requested: number;
      succeeded: number;
      failed: number;
      barsInserted: number;
      reloaded: number;
      results: { symbol: string; outcome: string; inserted: number; rejected: number; error: string | null }[];
    } | null;
    lastError: string | null;
    universeError: string | null;
  };
  checkpoints: {
    symbol: string;
    lastBarDate: string | null;
    barCount: number;
    lastOutcome: string;
    lastSuccessAt: string | null;
    lastAttemptAt: string | null;
    lastError: string | null;
  }[];
  sec?: SecCheck;
}

export interface BacktestTrade {
  entryDate: string; entryPrice: number; exitDate: string; exitPrice: number;
  stopPrice: number; returnPct: number; rMultiple: number; holdingDays: number;
  exitReason: string; exitBasis: string;
}

export interface BacktestResult {
  symbol: string; strategy: string; from: string; asOf: string; bars: number;
  trades: BacktestTrade[]; winRatePct: number | null; avgReturnPct: number | null;
  avgR: number | null; totalReturnPct: number | null; maxDrawdownPct: number | null;
  profitFactor: number | null; buyHoldReturnPct: number | null; notes: string[];
}

export interface BacktestAggregate {
  symbolsTested: number; totalTrades: number; winRatePct: number | null;
  avgReturnPct: number | null; avgR: number | null;
  equalWeightReturnPct: number | null; avgBuyHoldReturnPct: number | null;
  profitFactor?: number | null;
}

export interface BacktestWindow { from: ApiDate; to: ApiDate; stats: BacktestAggregate }

export interface BacktestSplit {
  cutoff: ApiDate | null; inSample: BacktestAggregate | null; outOfSample: BacktestAggregate | null;
  purgedTrades: number; oosCi95LoPct: number | null; oosCi95HiPct: number | null;
  oosEvidence: string | null; windows: BacktestWindow[]; windowSummary: string | null;
}

/** Optional run settings. `riskPct` is a fraction (0.01 = 1%) and only applies to RISK_BASED sizing. */
export interface BacktestSettings {
  costBps?: number; slippageBps?: number; sizing?: 'ALL_IN' | 'RISK_BASED'; riskPct?: number;
}

export interface BacktestReport {
  strategy: string; from: string; to: string;
  results: BacktestResult[];
  skipped: { symbol: string; reason: string }[];
  aggregate: BacktestAggregate;
  inSample?: BacktestAggregate | null; outOfSample?: BacktestAggregate | null;
  split?: BacktestSplit | null;
  notes: string[];
}

// --- Monthly momentum (GET /api/v1/backtests/momentum, /api/v1/momentum/top). Percent values. ---
export interface MomentumMetrics {
  months: number;
  yearlyReturnPct: number | null;
  worstDropPct: number | null;
  volatilityPct: number | null;
  sharpe: number | null;
  avgMonthlyTurnoverPct: number | null;
  totalCostsPct: number | null;
  pctMonthsAheadOfBenchmark: number | null;
  pctTimeInCash: number | null;
}
export interface MomentumVersion {
  name: string;
  curve: { date: string; value: number }[];
  all: MomentumMetrics;
  inSample: MomentumMetrics;
  outOfSample: MomentumMetrics;
}
export interface MomentumReport {
  benchmark: string;
  from: string | null;
  to: string | null;
  months: number;
  inSampleMonths: number;
  outOfSampleMonths: number;
  outOfSampleFrom: string | null;
  versions: MomentumVersion[];
  verdict: string;
  oosAvgMonthlyExcessPct: number | null;
  oosExcessCi95LoPct: number | null;
  oosExcessCi95HiPct: number | null;
  monthsWithFewerThanTop: number;
  stoppedTrading: { version: string; symbol: string; lastBar: string; soldAt: number }[];
  notes: string[];
}
export interface MomentumHistory {
  benchmarkFrom: string | null;
  benchmarkTo: string | null;
  benchmarkSessions: number;
  stocks: number;
  stocksWithFullHistory: number;
  testableMonths: number;
  lookbackYearsSetting: number;
  notes: string[];
}
export interface MomentumResult { report: MomentumReport; history: MomentumHistory; }
export interface MomentumTop {
  date: string | null;
  belowFilter: boolean;
  benchmarkClose: number | null;
  benchmarkSma: number | null;
  eligible: number;
  top: { rank: number; symbol: string; momentumPct: number; close: number; avgDollarVolume: number }[];
}

// --- Book momentum (GET /api/v1/backtests/momentum/book, /api/v1/momentum/book/top). Percent values. ---
export interface BookCandidate {
  symbol: string;
  momentumPct: number;
  close: number;
  beta: number | null;
  /** Percent of down days minus percent of up days over the momentum window; lower is smoother. */
  smoothness: number | null;
  removedBy: string | null;
}
export interface BookRanking {
  date: string | null;
  eligible: number;
  withFullHistory: number;
  afterBeta: number;
  afterMomentum: number;
  held: BookCandidate[];
  heldWithoutSmoothness: string[];
  removed: BookCandidate[];
}
export interface BookVersion { version: MomentumVersion; rebalances: number; avgHoldings: number | null; }
export interface BookComparison {
  against: string;
  verdict: string;
  oosAvgMonthlyExcessPct: number | null;
  oosCi95LoPct: number | null;
  oosCi95HiPct: number | null;
  oosMonths: number;
  oosRebalances: number;
}
export interface BookReport {
  benchmark: string;
  from: string | null;
  to: string | null;
  months: number;
  rebalances: number;
  inSampleMonths: number;
  outOfSampleMonths: number;
  outOfSampleFrom: string | null;
  versions: BookVersion[];
  verdicts: BookComparison[];
  versionsTried: number;
  versionsTriedNames: string[];
  rebalancesWithNoStocks: number;
  stoppedTrading: { version: string; symbol: string; lastBar: string; soldAt: number }[];
  notes: string[];
}
export interface BookResult { report: BookReport; history: MomentumHistory; testableRebalances: number; }

export interface PaperPosition {
  id: number; symbol: string; shares: number;
  entryDate: string; entryPrice: number; stopPrice: number;
  source: string; status: string;
  exitDate: string | null; exitPrice: number | null; exitReason: string | null;
  markPrice: number | null; unrealizedPnl: number | null; realizedPnl: number | null;
  createdAt: string;
  /** Why an open position has no mark (e.g. no stored bar on the entry date); null otherwise. */
  problem?: string | null;
}

export type TradingMode = 'OFF' | 'PRACTICE' | 'REAL';
export type TradeKind = 'BUY' | 'SELL' | 'STOP';
export interface TradeReviewRequest { kind: TradeKind; symbol: string; shares?: number; limitPrice?: number; stopPrice?: number; }
export interface TradeReview {
  id: number; mode: TradingMode; kind: TradeKind; symbol: string; shares: number;
  /** BUY: the limit. SELL: the last price. STOP: null. */
  price: number | null; total: number | null; stopPrice: number | null; keptShares: number;
  estimatedLoss: number | null; quote: { price: number; time: string; feed: string } | null;
  expiresOn: string | null; warnings: string[];
}
export interface TradeOrder {
  id: number; clientOrderId: string; mode: TradingMode; kind: TradeKind; symbol: string; shares: number;
  price: number | null; stopPrice: number | null;
  status: 'REVIEWED' | 'SUBMITTING' | 'ACCEPTED' | 'REJECTED' | 'NOT_SENT' | 'UNKNOWN';
  alpacaOrderId: string | null; message: string | null; createdAt: string; updatedAt: string;
}
/** An order as Alpaca reports it. */
export interface TradeOrderView {
  id: string; symbol: string; side: string; type: string; status: string; shares: number; filledShares: number;
  filledAvgPrice: number | null; limitPrice: number | null; stopPrice: number | null;
  submittedAt: string | null; expiresAt: string | null;
}
export interface TradePosition {
  symbol: string; shares: number; sellableShares: number; avgEntryPrice: number | null; currentPrice: number | null;
  marketValue: number | null; unrealizedPnl: number | null;
  stops: { shares: number; stopPrice: number; expiresAt: string | null }[];
  unprotectedShares: number; suggestedStop: number | null;
}
/** With `offReason` set, trading is off and the account fields are null or empty. */
export interface TradeOverview {
  mode: TradingMode; offReason: string | null; maxOrderUsd: number; marketOpen: boolean | null; nextOpen: string | null;
  cash: number | null; availableCash: number | null; positions: TradePosition[]; openOrders: TradeOrderView[];
  history: TradeOrderView[]; problems: TradeOrder[];
}

function params(q: Record<string, string | number | undefined>): string {
  const qs = Object.entries(q)
    .filter(([, v]) => v !== undefined && v !== '' && v !== 0)
    .map(([k, v]) => `${k}=${encodeURIComponent(String(v))}`)
    .join('&');
  return qs ? `?${qs}` : '';
}

async function get<T>(path: string): Promise<T> {
  const r = await fetch(path);
  if (!r.ok) throw new Error(`${r.status} ${r.statusText}`);
  return r.json() as Promise<T>;
}

/** JSON request that surfaces the server's ProblemDetail reason on failure; 204 → undefined. */
async function send<T>(path: string, method: string, body?: unknown, extraHeaders?: Record<string, string>): Promise<T> {
  const r = await fetch(path, {
    method,
    headers: body === undefined ? extraHeaders : { 'Content-Type': 'application/json', ...extraHeaders },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (!r.ok) {
    let detail = '';
    try { detail = ((await r.json()) as { detail?: string })?.detail ?? ''; } catch { /* non-JSON error body */ }
    throw new Error(detail || `${r.status} ${r.statusText}`);
  }
  return (r.status === 204 ? undefined : r.json()) as Promise<T>;
}

/** Trading requests carry a header that a page on another site is not allowed to send. */
const trade = <T>(path: string, method: string, body?: unknown) =>
  send<T>(`/api/v1/trading${path}`, method, body, { 'X-Stock-App-Trade': '1' });

export const api = {
  radar: () => get<Radar>('/api/v1/radar'),
  scans: () => get<ScanRun[]>('/api/v1/scans'),
  /** 409 when a scan is already running; the error carries the server's message. */
  triggerScan: () => send<ScanRun>('/api/v1/scans', 'POST'),
  pickReport: async (runId: number, ticker: string): Promise<PickReportResult> => {
    const r = await fetch(`/api/v1/scans/${runId}/candidates/${encodeURIComponent(ticker)}/report`);
    let body: unknown = null;
    try { body = await r.json(); } catch { /* non-JSON error body */ }
    if (r.status === 404) {
      return { status: 'missing', message: (body as { detail?: string } | null)?.detail ?? 'No saved report for this pick.' };
    }
    if (!r.ok) throw new Error((body as { detail?: string } | null)?.detail || `${r.status} ${r.statusText}`);
    return { status: 'ok', data: body as PickReport };
  },
  analysis: (ticker: string) =>
    get<AnalysisReport>(`/api/v1/stocks/${encodeURIComponent(ticker.trim().toUpperCase())}/analysis`),
  candles: (ticker: string, limit = 300) =>
    get<CandleResponse>(`/api/v1/stocks/${encodeURIComponent(ticker.trim().toUpperCase())}/candles?limit=${limit}`),
  regime: () => get<MarketRegime>('/api/v1/market/regime'),
  breadth: () => get<MarketBreadth>('/api/v1/market/breadth'),
  ingestionStatus: () => get<IngestionStatus>('/api/v1/ingestion/status'),
  scoreboard: () => send<Scoreboard>('/api/v1/scoreboard', 'GET'),
  scan: (id: number) => get<ScanRun>(`/api/v1/scans/${id}`),
  scanCandidates: (id: number) => get<Candidate[]>(`/api/v1/scans/${id}/candidates`),
  triggerIngestion: async (symbols?: string) => {
    const q = symbols ? `?symbols=${encodeURIComponent(symbols)}` : '';
    const r = await fetch(`/api/v1/ingestion/runs${q}`, { method: 'POST' });
    return r.json() as Promise<{ accepted: boolean; reason?: string; symbols?: string[] }>;
  },
  managers: () => get<ManagerSnapshot[]>('/api/v1/managers'),
  addManager: (cik: string) => send<unknown>('/api/v1/managers', 'POST', { cik }),
  removeManager: (cik: string) => send<void>(`/api/v1/managers/${encodeURIComponent(cik)}`, 'DELETE'),
  loadManagers: () => send<{ accepted: boolean; reason?: string }>('/api/v1/managers/load', 'POST'),
  managersLoadStatus: () => get<ManagersLoadStatus>('/api/v1/managers/load-status'),
  managerHoldings: (cik: string) =>
    get<ManagerHolding[]>(`/api/v1/managers/${encodeURIComponent(cik)}/holdings`),
  watchlist: () => get<WatchlistItem[]>('/api/v1/watchlist'),
  addToWatchlist: (symbol: string) => send<WatchlistItem>('/api/v1/watchlist', 'POST', { symbol }),
  removeFromWatchlist: (symbol: string) =>
    send<void>(`/api/v1/watchlist/${encodeURIComponent(symbol)}`, 'DELETE'),
  checkWatchlist: () => send<WatchlistCheck>('/api/v1/watchlist/check', 'POST'),
  watchlistAlerts: (unreadOnly = false) =>
    get<WatchlistAlert[]>(`/api/v1/watchlist/alerts${unreadOnly ? '?unread=true' : ''}`),
  markAlertRead: (id: number) => send<void>(`/api/v1/watchlist/alerts/${id}/read`, 'POST'),
  markAllAlertsRead: () => send<{ updated: number }>('/api/v1/watchlist/alerts/read-all', 'POST'),
  paperPositions: () => get<PaperPosition[]>('/api/v1/paper/positions'),
  openPaperPosition: async (symbol: string, shares: number) => {
    const r = await fetch('/api/v1/paper/positions', {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ symbol, shares }),
    });
    if (!r.ok) throw new Error((await r.json().catch(() => ({}))).detail || `${r.status}`);
    return r.json() as Promise<PaperPosition>;
  },
  closePaperPosition: (id: number) => send<PaperPosition>(`/api/v1/paper/positions/${id}/close`, 'POST'),
  refreshPaper: () => send<{ closed: number }>('/api/v1/paper/refresh', 'POST'),
  tradeOverview: () => trade<TradeOverview>('/overview', 'GET'),
  /** Checks and saves an order for confirmation; sends nothing to Alpaca. */
  reviewTrade: (request: TradeReviewRequest) => trade<TradeReview>('/reviews', 'POST', request),
  submitTrade: (id: number) => trade<TradeOrder>(`/orders/${id}/submit`, 'POST'),
  checkTrade: (id: number) => trade<TradeOrder>(`/orders/${id}/check`, 'POST'),
  cancelUnfilledBuys: () => trade<{ cancelled: number; problems: string[] }>('/cancel-buys', 'POST'),
  backtestStrategies: () => get<Record<string, string>>('/api/v1/backtests/strategies'),
  patternStudy: (symbols?: string, limit?: number) =>
    get<PatternStudyReport>(`/api/v1/validation/patterns${params({ symbols, limit })}`),
  biasValidation: (symbols?: string, limit?: number, benchmark?: string) =>
    get<BiasReport>(`/api/v1/validation/bias${params({ symbols, limit, benchmark })}`),
  validationCoverage: (universe?: string, minBars?: number) =>
    get<UniverseResolution>(`/api/v1/validation/coverage${params({ universe, minBars })}`),
  launchValidationJob: async (body: JobLaunch) => {
    const r = await fetch('/api/v1/validation/jobs', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body),
    });
    if (!r.ok) throw new Error(`${r.status} ${r.statusText}`);
    return r.json() as Promise<ValidationJobView>;
  },
  validationJobs: () => get<ValidationJobView[]>('/api/v1/validation/jobs'),
  validationJob: (id: number) => get<ValidationJobView>(`/api/v1/validation/jobs/${id}`),
  validationJobResult: async (id: number) => {
    const r = await fetch(`/api/v1/validation/jobs/${id}/result`);
    if (r.status === 404) return null;
    if (!r.ok) throw new Error(`${r.status} ${r.statusText}`);
    return r.json();
  },
  resumeValidationJob: async (id: number) => {
    const r = await fetch(`/api/v1/validation/jobs/${id}/resume`, { method: 'POST' });
    if (!r.ok) throw new Error(`${r.status} ${r.statusText}`);
    return r.json() as Promise<ValidationJobView>;
  },
  /** Errors carry the server's message (e.g. a 400 for a bad setting). Missing settings keep the server defaults. */
  momentumBacktest: () => send<MomentumResult>('/api/v1/backtests/momentum', 'GET'),
  momentumTop: () => send<MomentumTop>('/api/v1/momentum/top', 'GET'),
  bookMomentumBacktest: () => send<BookResult>('/api/v1/backtests/momentum/book', 'GET'),
  bookMomentumTop: () => send<BookRanking>('/api/v1/momentum/book/top', 'GET'),
  backtest: (strategy: string, symbols: string[], oosFrom?: string, settings?: BacktestSettings) =>
    send<BacktestReport>('/api/v1/backtests', 'POST',
      { strategy, symbols, ...(oosFrom ? { oosFrom } : {}), ...(settings ?? {}) }),
};

// --- candlestick chart + analysis (GET /api/v1/stocks/{t}/candles) ---
export interface Candle { date: string; open: number; high: number; low: number; close: number; volume: number; }
export interface CandleLevel { price: number; isResistance: boolean; touches: number; firstTest: string; lastTest: string; }
export interface InterpretedPattern {
  date: string; name: string; direction: 'BULLISH' | 'BEARISH' | 'NEUTRAL';
  strength: number; fresh: boolean; confirmed: boolean; trendContext: string;
  srContext: string; volumeContext: string; quality: number; invalidation: string; explanation: string;
}
export interface CandleAnalysis {
  symbol: string; asOf: string; lastBarComplete: boolean; trend: string; structureSummary: string;
  levels: CandleLevel[];
  breakout: { broken: boolean; date: string; level: number; close: number; magnitudePct: number; relVolume: number; confirmed: boolean; reason: string } | null;
  pullback: { present: boolean; date: string; nearLevel: number; levelKind: string; uptrend: boolean; reversalEvidence: boolean; reason: string } | null;
  patterns: InterpretedPattern[];
}
export interface CandleResponse { ticker: string; candles: Candle[]; analysis: CandleAnalysis | null; }

// --- Pick Report (GET /api/v1/scans/{id}/candidates/{ticker}/report): what the scan saw that day ---
export interface PickReport {
  scanRunId: number;
  ticker: string;
  scanDate: string;
  report: AnalysisReport & {
    technical: { lastClose: number | null; high52w: number | null; low52w: number | null };
  };
  /** Last ~300 daily bars the scan analyzed; the moving averages are aligned index-by-index with them. */
  bars: Candle[];
  maShortPeriod: number;
  maMidPeriod: number;
  maLongPeriod: number;
  smaShort: (number | null)[];
  smaMid: (number | null)[];
  smaLong: (number | null)[];
  benchmarkSymbol: string | null;
  benchmark: { date: string; close: number | null }[];
  quarters: { periodEnd: string; filed: string | null; eps: number | null; revenue: number | null }[];
}

/** `missing` = the scan ran before reports were saved (HTTP 404, with the server's message). */
export type PickReportResult = { status: 'ok'; data: PickReport } | { status: 'missing'; message: string };

// --- historical signal validation (GET /api/v1/validation/*) ---
export interface ForwardStats {
  n: number; clusters: number; meanPct: number | null; medianPct: number | null;
  pctPositive: number | null; meanMaePct: number | null; worstMaePct: number | null;
  meanBenchPct: number | null; excessPct: number | null;
  ci95LoPct: number | null; ci95HiPct: number | null;
}
export interface PatternSplit {
  dimension: string; bucket: string; windows: Record<string, ForwardStats>;
}
export interface PatternResult {
  pattern: string; direction: string; events: number; clusters: number;
  windows: Record<string, ForwardStats>;
  dnWindows: Record<string, ForwardStats>;
  dev: Record<string, ForwardStats>; oos: Record<string, ForwardStats>;
  splits: PatternSplit[]; evidence: string; qValue: number | null;
}
export interface UniverseCoverage {
  totalSymbols: number; withData: number; sufficientLookback: number; excluded: number;
  exclusionReasons: string[]; dataFrom: ApiDate | null; dataTo: ApiDate | null;
}
export interface UniverseResolution {
  universe: string; coverage: UniverseCoverage;
  eligible: string[]; exclusions: Record<string, string>;
}
export interface PatternStudyReport {
  symbolsScanned: number; symbolsWithEvents: number; totalEvents: number;
  coverage: UniverseCoverage | null;
  from: ApiDate; to: ApiDate; devCutoff: ApiDate | null;
  baselineWindows: Record<string, ForwardStats>;
  matchedBaseline: Record<string, Record<string, ForwardStats>>;
  patterns: PatternResult[];
  failedSymbols: Record<string, string>;
  limitations: string[];
}
export interface BucketStats {
  range: string; observations: number;
  dev: Record<string, ForwardStats>; oos: Record<string, ForwardStats>;
}
export interface AblationRow {
  model: string; horizon: number;
  devN: number; rhoDev: number | null; oosN: number; rhoOos: number | null;
}
export interface BiasReport {
  symbolsScanned: number; observations: number; oosObservations: number;
  from: ApiDate; to: ApiDate; oosBoundary: ApiDate | null;
  buckets: BucketStats[]; benchmark: string | null;
  calibration: AblationRow[];
  coverage: UniverseCoverage | null;
  failedSymbols: Record<string, string>;
  verdict: string; limitations: string[];
}
export interface ValidationJobView {
  id: number; kind: string; universe: string; status: string;
  totalSymbols: number; doneSymbols: number; failedSymbols: number; skippedSymbols: number;
  createdAt: string; startedAt: string | null; finishedAt: string | null;
  symbolStatus: Record<string, number>; error: string | null;
}
export interface JobLaunch {
  kind?: string; universe?: string; symbols?: string[];
  from?: string; to?: string; benchmark?: string; devCutoff?: string;
  strategy?: string; costBps?: number; slippageBps?: number;
  sizing?: string; riskPct?: number; oosFrom?: string; ingest?: boolean;
}

// --- watchlist (/api/v1/watchlist) ---
// --- SEC 13F fund managers (/api/v1/managers). ---
export interface ManagerSnapshot {
  cik: string;
  name: string;
  active: boolean;
  lastLoadedAt: string | null;
  lastError: string | null;
  latestPeriod: string | null;
  latestFiling: string | null;
  holdings: number;
}
export type HoldingChange = 'NEW' | 'INCREASED' | 'REDUCED' | 'UNCHANGED' | 'SOLD_OUT';
export interface ManagerHolding {
  cusip: string;
  ticker: string | null;
  issuer: string;
  shares: number;
  valueUsd: number;
  weightPct: number | null;
  change: HoldingChange;
  sharesChangePct: number | null;
}
export interface ManagersLoadStatus {
  available: boolean;
  running: boolean;
  lastStartedAt: string | null;
  lastFinishedAt: string | null;
  lastSummary: {
    managers: number; failed: number; filingsLoaded: number; cusipsMapped: number;
    results: { cik: string; filingsLoaded: number; error: string | null }[];
  } | null;
  lastError: string | null;
  unavailableReason: string | null;
}

export interface WatchlistItem {
  id: number; symbol: string; stopLevel: number | null; lastState: string | null; lastBreakout: boolean;
  lastCheckedDate: string | null; lastClose: number | null; lastEntry: number | null;
  stopHitOn: string | null; lastError: string | null; addedAt: string; checkedAt: string | null;
}
export interface WatchlistAlert {
  id: number; symbol: string; type: 'BREAKOUT' | 'STOP_HIT' | 'STATE_CHANGE'; tradingDate: string;
  message: string; createdAt: string; readAt: string | null;
}
export interface WatchlistCheck { checked: number; failed: number; alerts: number; }

// --- Pick Scoreboard (GET /api/v1/scoreboard): how past LIVE Radar picks did against the benchmark ---
/** Percent values; aggregates are null below minSample (verdict TOO_EARLY_TO_TELL). */
export interface HorizonStats {
  horizon: number;
  scored: number;
  pending: number;
  missing: number;
  repeats: number;
  avgReturnPct: number | null;
  medianReturnPct: number | null;
  avgBenchmarkReturnPct: number | null;
  avgExcessPct: number | null;
  excessCi95LoPct: number | null;
  excessCi95HiPct: number | null;
  pctBeatBenchmark: number | null;
  verdict: string;
}
export interface ScoreboardOutcome {
  horizon: number;
  status: 'SCORED' | 'PENDING' | 'MISSING' | 'REPEAT';
  entryDate: string | null;
  exitDate: string | null;
  entryPrice: number | null;
  exitPrice: number | null;
  returnPct: number | null;
  benchmarkReturnPct: number | null;
  excessPct: number | null;
}
export interface ScoreboardPick {
  scanRunId: number;
  ticker: string;
  asOf: string;
  state: string;
  canSlimScore: number;
  regime: string;
  qualified: boolean;
  hasReport: boolean;
  outcomes: ScoreboardOutcome[];
}
export interface ScoreboardGroup { name: string; stats: HorizonStats[]; }
export interface Scoreboard {
  benchmark: string;
  dataThrough: string | null;
  horizons: number[];
  minSample: number;
  allPicks: HorizonStats[];
  didNotQualify: HorizonStats[];
  byState: ScoreboardGroup[];
  byCanSlimBand: ScoreboardGroup[];
  byRegime: ScoreboardGroup[];
  picks: ScoreboardPick[];
  notes: string[];
}
