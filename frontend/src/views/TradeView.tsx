import { useCallback, useEffect, useRef, useState } from 'react';
import { api, type TradeOrder, type TradeOverview, type TradeReview, type TradeReviewRequest } from '../api';
import TradeReviewPanel from '../components/TradeReviewPanel';
import { Orders, Positions, Problems } from '../components/TradeTables';
import { orderPrice, usd } from '../components/tradeFormat';
import { takePendingTrade } from '../tradeLink';
import './TradeView.css';

const errorText = (e: unknown) => (e instanceof Error ? e.message : String(e));
const VERB: Record<TradeOrder['kind'], string> = { BUY: 'buy', SELL: 'sell', STOP: 'stop' };

/** Orders at Alpaca. Everything here starts with a click, and nothing is sent before the review is confirmed. */
export default function TradeView() {
  const [draft] = useState(takePendingTrade);
  const [overview, setOverview] = useState<TradeOverview | null>(null);
  const [review, setReview] = useState<TradeReview | null>(null);
  const [symbol, setSymbol] = useState(draft?.ticker ?? '');
  const [shares, setShares] = useState('');
  const [limit, setLimit] = useState(orderPrice(draft?.entry ?? null));
  const [stop, setStop] = useState(orderPrice(draft?.stop ?? null));
  const [errors, setErrors] = useState<string[]>([]);
  const [message, setMessage] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const working = useRef(false); // set at once, so a second quick click does nothing

  const load = useCallback(async () => {
    try { setOverview(await api.tradeOverview()); } catch (e) { setErrors((old) => [...old, errorText(e)]); }
  }, []);
  useEffect(() => { void load(); }, [load]);

  /** Runs one action at a time. */
  const run = async (action: () => Promise<void>) => {
    if (working.current) return;
    working.current = true;
    setBusy(true); setErrors([]); setMessage(null);
    try { await action(); } catch (e) { setErrors([errorText(e)]); } finally { working.current = false; setBusy(false); }
  };

  const ask = (request: TradeReviewRequest) => run(async () => { setReview(await api.reviewTrade(request)); });
  const wholeShares = (text: string): number | null => (/^[1-9]\d*$/.test(text.trim()) ? Number(text) : null);

  const reviewBuy = () => {
    const n = wholeShares(shares);
    if (n == null) { setErrors(['Enter a whole number of shares, 1 or more.']); return; }
    void ask({ kind: 'BUY', symbol: symbol.trim().toUpperCase(), shares: n, limitPrice: Number(limit), stopPrice: Number(stop) });
  };
  const reviewSell = (sym: string, text: string) => {
    const n = wholeShares(text);
    if (n == null) { setErrors(['Enter a whole number of shares, 1 or more.']); return; }
    void ask({ kind: 'SELL', symbol: sym, shares: n });
  };
  const reviewStop = (sym: string, price: string) => void ask({ kind: 'STOP', symbol: sym, stopPrice: Number(price) });

  const show = (o: TradeOrder) => {
    // an order can go through and still leave shares unprotected
    if (o.status === 'ACCEPTED' && !o.message?.includes('NO STOP')) setMessage(o.message ?? `Alpaca accepted your ${VERB[o.kind]} of ${o.shares} ${o.symbol}.`);
    else setErrors([o.message ?? `This order is ${o.status.toLowerCase()}.`]);
  };

  const place = () => run(async () => {
    if (!review) return;
    try {
      show(await api.submitTrade(review.id));
    } catch (e) {
      setErrors([`${errorText(e)} Look at your orders below before trying again.`]);
    }
    setReview(null); // each review can be placed once
    await load();
  });
  const check = (id: number) => run(async () => { show(await api.checkTrade(id)); await load(); });
  const cancelBuys = () => run(async () => {
    try {
      const r = await api.cancelUnfilledBuys();
      setMessage(`Cancelled ${r.cancelled} buy${r.cancelled === 1 ? '' : 's'}. Protective stops were not cancelled.`);
      setErrors(r.problems);
    } finally {
      await load(); // some buys may be cancelled even when this failed
    }
  });

  const feedback = (
    <>
      {errors.map((e) => <p key={e} className="error" role="status">{e}</p>)}
      {message && <p className="statusline" role="status">{message}</p>}
    </>
  );
  if (!overview) return feedback;
  if (overview.offReason) return <div className="panel"><h2>Trading is off</h2><p>{overview.offReason}</p></div>;

  return (
    <>
      {overview.mode === 'REAL'
        ? <div className="real-money" role="alert">REAL MONEY: orders here use your real Alpaca account</div>
        : <div className="practice-money">Practice account at Alpaca. No real money. The Paper tab is a separate ledger.</div>}

      <div className="grid grid-3">
        <div className="panel stat"><div className="value">{usd(overview.cash)}</div><div className="label">Cash at Alpaca</div></div>
        <div className="panel stat"><div className="value">{usd(overview.availableCash)}</div>
          <div className="label">Available for buys · no margin, open buys set aside · {usd(overview.maxOrderUsd)} limit per buy</div></div>
        <div className="panel stat"><div className="value">{overview.marketOpen ? 'Open' : 'Closed'}</div>
          <div className="label">Market · sells need it open</div></div>
      </div>

      {feedback}
      {review ? <TradeReviewPanel review={review} busy={busy} onPlace={place} onBack={() => setReview(null)} /> : (
        <div className="panel">
          <h2>Buy</h2>
          <div className="trade-form">
            <label>Ticker<input className="ticker" value={symbol} onChange={(e) => setSymbol(e.target.value)} /></label>
            <label>Shares<input className="ticker" value={shares} inputMode="numeric" onChange={(e) => setShares(e.target.value)} /></label>
            <label>Limit price<input className="ticker" value={limit} inputMode="decimal" onChange={(e) => setLimit(e.target.value)} /></label>
            <label>Stop price<input className="ticker" value={stop} inputMode="decimal" onChange={(e) => setStop(e.target.value)} /></label>
            <button className="action" onClick={reviewBuy} disabled={busy || !symbol.trim()}>Review buy</button>
          </div>
          {draft && (
            <p className="muted small">
              {draft.entry != null ? 'Filled in from Analyze. ' : `Analyze found no entry for ${draft.ticker}, so set the prices yourself. `}
              Check them against the last price on the review.
            </p>
          )}
        </div>
      )}

      <div className="panel">
        <h2>Positions</h2>
        <Positions overview={overview} busy={busy} onSell={reviewSell} onProtect={reviewStop} />
      </div>
      {overview.problems.length > 0 && (
        <div className="panel">
          <h2>Not placed or not confirmed</h2>
          <Problems orders={overview.problems} busy={busy} onCheck={check} />
        </div>
      )}
      <div className="panel">
        <div className="section-row">
          <h2>Open orders</h2>
          <div className="trade-actions">
            <button className="ghost" onClick={() => run(load)} disabled={busy}>Refresh</button>
            <button className="ghost" onClick={cancelBuys} disabled={busy || !overview.openOrders.some((o) => o.side === 'buy')}>
              Cancel all unfilled buys
            </button>
          </div>
        </div>
        <Orders label="Open orders" orders={overview.openOrders} showExpiry />
        <p className="muted small">Cancelling a partly filled buy also places a stop on the shares already bought.</p>
      </div>
      <div className="panel">
        <h2>Order history</h2>
        <Orders label="Order history" orders={overview.history} />
      </div>
    </>
  );
}
