import { useState } from 'react';
import type { TradeOrder, TradeOrderView, TradeOverview } from '../api';
import { dateTime, day, price, usd } from './tradeFormat';

type Position = TradeOverview['positions'][number];

function PositionRow({ p, filling, busy, onSell, onProtect }: {
  p: Position; filling: boolean; busy: boolean;
  onSell: (symbol: string, shares: string) => void; onProtect: (symbol: string, stop: string) => void;
}) {
  const [shares, setShares] = useState(String(p.sellableShares));
  const [stop, setStop] = useState(p.suggestedStop != null ? String(p.suggestedStop) : '');
  return (
    <tr>
      <td><strong>{p.symbol}</strong></td>
      <td className="num">{p.shares}</td>
      <td className="num">{price(p.avgEntryPrice)}</td>
      <td className="num">{price(p.currentPrice)}</td>
      <td className="num">{usd(p.marketValue)}</td>
      <td className="num" style={{ color: (p.unrealizedPnl ?? 0) >= 0 ? 'var(--pass)' : 'var(--fail)' }}>{usd(p.unrealizedPnl)}</td>
      <td>
        {p.stops.map((s, i) => (
          <div key={i}>{price(s.stopPrice)} on {s.shares} <span className="muted small">expires {day(s.expiresAt)}</span></div>
        ))}
        {p.unprotectedShares > 0 && (
          <>
            <div className="no-stop">{p.unprotectedShares} shares have NO STOP</div>
            <div className="trade-actions">
              <input className="ticker" aria-label={`Stop price for ${p.symbol}`} value={stop} inputMode="decimal"
                onChange={(e) => setStop(e.target.value)} style={{ width: 90 }} />
              <button className="ghost" disabled={busy} onClick={() => onProtect(p.symbol, stop)}>
                {filling ? 'Cancel the rest and protect my shares' : 'Add stop'}
              </button>
            </div>
          </>
        )}
      </td>
      <td>
        {p.sellableShares > 0 && (
          <div className="trade-actions">
            <input className="ticker" aria-label={`Shares of ${p.symbol} to sell`} value={shares} inputMode="numeric"
              onChange={(e) => setShares(e.target.value)} style={{ width: 80 }} />
            <button className="ghost" disabled={busy} onClick={() => onSell(p.symbol, shares)}>Sell {p.symbol}</button>
          </div>
        )}
      </td>
    </tr>
  );
}

export function Positions({ overview, busy, onSell, onProtect }: {
  overview: TradeOverview; busy: boolean;
  onSell: (symbol: string, shares: string) => void; onProtect: (symbol: string, stop: string) => void;
}) {
  if (overview.positions.length === 0) return <p className="muted small">None.</p>;
  const filling = new Set(overview.openOrders.filter((o) => o.side === 'buy' && o.filledShares > 0).map((o) => o.symbol));
  return (
    <table aria-label="Positions">
      <thead>
        <tr><th>Symbol</th><th className="num">Shares</th><th className="num">Avg cost</th><th className="num">Last</th>
          <th className="num">Value</th><th className="num">P&L</th><th>Stop-loss</th><th>Sell at market</th></tr>
      </thead>
      <tbody>
        {overview.positions.map((p) => (
          // remounts when the holding changes, so the inputs start from the new numbers
          <PositionRow key={`${p.symbol}-${p.shares}-${p.unprotectedShares}`} p={p} filling={filling.has(p.symbol)}
            busy={busy} onSell={onSell} onProtect={onProtect} />
        ))}
      </tbody>
    </table>
  );
}

const word = (s: string) => s.replace(/_/g, ' ');

export function Orders({ label, orders, showExpiry }: { label: string; orders: TradeOrderView[]; showExpiry?: boolean }) {
  if (orders.length === 0) return <p className="muted small">None.</p>;
  return (
    <table aria-label={label}>
      <thead>
        <tr><th>Sent</th><th>Symbol</th><th>Order</th><th className="num">Shares</th><th className="num">Filled</th>
          <th className="num">Limit</th><th className="num">Stop</th><th className="num">Fill price</th><th>Status</th>
          {showExpiry && <th>Expires</th>}</tr>
      </thead>
      <tbody>
        {orders.map((o) => (
          <tr key={o.id}>
            <td className="small">{dateTime(o.submittedAt)}</td>
            <td><strong>{o.symbol}</strong></td>
            <td>{word(o.type)} {o.side}</td>
            <td className="num">{o.shares}</td>
            <td className="num">{o.filledShares}</td>
            <td className="num">{price(o.limitPrice)}</td>
            <td className="num">{price(o.stopPrice)}</td>
            <td className="num">{price(o.filledAvgPrice)}</td>
            <td>{o.status === 'held' ? 'waiting for the buy to fill' : word(o.status)}</td>
            {showExpiry && <td className="small">{day(o.expiresAt)}</td>}
          </tr>
        ))}
      </tbody>
    </table>
  );
}

const PROBLEM: Partial<Record<TradeOrder['status'], string>> = {
  UNKNOWN: 'Unknown', SUBMITTING: 'Being placed', REJECTED: 'Refused by Alpaca', NOT_SENT: 'Not placed',
};

export function Problems({ orders, busy, onCheck }: { orders: TradeOrder[]; busy: boolean; onCheck: (id: number) => void }) {
  return (
    <table aria-label="Orders not placed or not confirmed">
      <thead><tr><th>Reviewed</th><th>Order</th><th>Result</th><th>Reason</th><th /></tr></thead>
      <tbody>
        {orders.map((o) => {
          const open = o.status === 'UNKNOWN' || o.status === 'SUBMITTING';
          return (
            <tr key={o.id}>
              <td className="small">{dateTime(o.createdAt)}</td>
              <td>{o.kind.toLowerCase()} {o.shares} {o.symbol}</td>
              <td className={open ? 'no-stop' : ''}>{PROBLEM[o.status]}</td>
              <td className="small">{o.message}</td>
              <td>{open && <button className="ghost" disabled={busy} onClick={() => onCheck(o.id)}>Check again</button>}</td>
            </tr>
          );
        })}
      </tbody>
    </table>
  );
}
