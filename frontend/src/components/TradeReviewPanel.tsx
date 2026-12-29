import { useEffect, useRef } from 'react';
import type { TradeReview } from '../api';
import { dateTime, day, price, usd } from './tradeFormat';

const shares = (n: number) => `${n} share${n === 1 ? '' : 's'}`;

function title(r: TradeReview): string {
  if (r.kind === 'BUY') return `Buy ${shares(r.shares)} of ${r.symbol}`;
  if (r.kind === 'SELL') return `Sell ${shares(r.shares)} of ${r.symbol}`;
  return `Stop-loss on ${shares(r.shares)} of ${r.symbol}`;
}

/** The last step before an order: what it is, what it costs, and what it can lose. */
export default function TradeReviewPanel({ review: r, busy, onPlace, onBack }: {
  review: TradeReview; busy: boolean; onPlace: () => void; onBack: () => void;
}) {
  const real = r.mode === 'REAL';
  const ref = useRef<HTMLElement>(null);
  useEffect(() => { ref.current?.scrollIntoView?.({ block: 'nearest' }); }, [r.id]);
  const loss = r.estimatedLoss;
  return (
    <section ref={ref} className={real ? 'panel review real' : 'panel review'} aria-label="Review order">
      <h2>{title(r)} <span className={real ? 'real-tag' : 'muted small'}>{real ? 'REAL MONEY' : 'Practice, no real money'}</span></h2>
      <table>
        <tbody>
          {r.kind === 'BUY' && <tr><td>Price</td><td>Limit {price(r.price)}: you pay this or less</td></tr>}
          {r.kind === 'SELL' && (
            <tr><td>Price</td><td>Market order, about {price(r.price)}. The actual price can be different.</td></tr>
          )}
          {r.total != null && <tr><td>Total</td><td>{r.kind === 'SELL' ? 'about ' : 'up to '}{usd(r.total)}</td></tr>}
          {r.kind === 'SELL' && (
            <tr>
              <td>After the sell</td>
              <td>
                {r.keptShares === 0 && (r.stopPrice != null ? 'You keep no shares. Your stop is cancelled first.' : 'You keep no shares.')}
                {r.keptShares > 0 && `You keep ${shares(r.keptShares)}`}
                {r.keptShares > 0 && (r.stopPrice != null ? ` with a stop at ${price(r.stopPrice)}.` : ' without a stop.')}
              </td>
            </tr>
          )}
          {r.kind !== 'SELL' && (
            <tr><td>Stop-loss</td><td>{price(r.stopPrice)}, held at Alpaca, so it works while this app is closed</td></tr>
          )}
          {loss != null && (
            <tr>
              <td>If the stop is hit</td>
              <td>
                Estimated loss {usd(loss)}{r.kind === 'BUY' ? '' : ' from the last price'}. A sharp drop can sell below the
                stop, so you can lose more.
              </td>
            </tr>
          )}
          {r.expiresOn && (
            <tr><td>Expires</td><td>{day(r.expiresOn)}: {r.kind === 'BUY' ? 'an unfilled buy and the stop both end' : 'the stop ends'} then</td></tr>
          )}
          <tr>
            <td>Last price</td>
            <td>
              {r.quote ? <>{price(r.quote.price)} at {dateTime(r.quote.time)}
                {r.quote.feed === 'iex' && <span className="muted small"> (free IEX feed, covers only part of the market)</span>}</>
                : 'not available'}
            </td>
          </tr>
        </tbody>
      </table>
      {r.warnings.map((w) => <p key={w} className="notice-box">{w}</p>)}
      <div className="trade-actions">
        <button className={real ? 'action real' : 'action'} onClick={onPlace} disabled={busy}>
          {busy ? 'Placing…' : real ? 'Place REAL order' : 'Place practice order'}
        </button>
        <button className="ghost" onClick={onBack} disabled={busy}>Back</button>
      </div>
    </section>
  );
}
