import { useCallback, useEffect, useState } from 'react';
import { api, type WatchlistAlert, type WatchlistItem } from '../api';

interface WatchlistViewProps {
  /** Called with the unread alert count whenever alerts are (re)loaded, to keep the tab badge in sync. */
  onUnreadChange?: (count: number) => void;
}

const message = (e: unknown) => (e instanceof Error ? e.message : String(e));

/** Signed percentage distance of price from a level, e.g. "-2.8%". */
function distance(price: number | null, level: number | null): string {
  if (price == null || level == null || level === 0) return '—';
  const pct = (price / level - 1) * 100;
  return `${pct >= 0 ? '+' : ''}${pct.toFixed(1)}%`;
}

const ALERT_LABEL: Record<WatchlistAlert['type'], string> = {
  BREAKOUT: 'Breakout', STOP_HIT: 'Stop hit', STATE_CHANGE: 'State change',
};
const ALERT_BADGE: Record<WatchlistAlert['type'], string> = {
  BREAKOUT: 'pass', STOP_HIT: 'fail', STATE_CHANGE: 'partial',
};

export default function WatchlistView({ onUnreadChange }: WatchlistViewProps) {
  const [items, setItems] = useState<WatchlistItem[]>([]);
  const [alerts, setAlerts] = useState<WatchlistAlert[]>([]);
  const [symbol, setSymbol] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [status, setStatus] = useState<string | null>(null);

  const load = useCallback(() => Promise.all([api.watchlist(), api.watchlistAlerts()])
    .then(([list, all]) => {
      setItems(list);
      setAlerts(all);
      onUnreadChange?.(all.filter((a) => !a.readAt).length);
    })
    .catch((e) => setError(message(e))), [onUnreadChange]);
  useEffect(() => { load(); }, [load]);

  const run = async (action: () => Promise<string | null>) => {
    setError(null); setStatus(null); setBusy(true);
    try {
      setStatus(await action());
      await load();
    } catch (e) { setError(message(e)); }
    finally { setBusy(false); }
  };

  const add = () => run(async () => {
    const item = await api.addToWatchlist(symbol);
    setSymbol('');
    return `Added ${item.symbol}`;
  });
  const check = () => run(async () => {
    const r = await api.checkWatchlist();
    return `Checked ${r.checked} · ${r.failed} failed · ${r.alerts} new alert${r.alerts === 1 ? '' : 's'}`;
  });
  const remove = (sym: string) => run(async () => { await api.removeFromWatchlist(sym); return `Removed ${sym}`; });
  const markAll = () => run(async () => { await api.markAllAlertsRead(); return null; });
  const markOne = (id: number) => run(async () => { await api.markAlertRead(id); return null; });

  const unread = alerts.filter((a) => !a.readAt).length;

  return (
    <>
      <div className="panel section-row">
        <div style={{ display: 'flex', gap: 12, alignItems: 'center' }}>
          <input className="ticker" placeholder="SYMBOL" value={symbol} style={{ width: 120 }}
            onChange={(e) => setSymbol(e.target.value)}
            onKeyDown={(e) => e.key === 'Enter' && symbol.trim() && add()} />
          <button className="action" onClick={add} disabled={busy || !symbol.trim()}>Add</button>
        </div>
        <div style={{ display: 'flex', gap: 12, alignItems: 'center' }}>
          <span className="muted small">Checked automatically after each daily price download</span>
          <button className="ghost" onClick={check} disabled={busy || items.length === 0}>
            {busy ? 'Working…' : 'Check now'}
          </button>
        </div>
      </div>
      {error && <p className="error">{error}</p>}
      {status && <p className="statusline">{status}</p>}

      <div className="panel">
        <h2>Watchlist</h2>
        {items.length === 0 ? (
          <p className="muted small">No symbols yet. Add one above, or use “Add to watchlist” on the Analyze tab.</p>
        ) : (
          <table>
            <thead>
              <tr><th>Symbol</th><th>Radar state</th><th className="num">Close</th><th className="num">Entry</th>
                <th className="num">vs entry</th><th className="num">Stop</th><th className="num">vs stop</th>
                <th>Last check</th><th /></tr>
            </thead>
            <tbody>
              {items.map((i) => (
                <tr key={i.id}>
                  <td><strong>{i.symbol}</strong></td>
                  <td>{i.lastState
                    ? <span className={`badge ${i.lastState}`}>{i.lastState.replace(/_/g, ' ')}</span>
                    : <span className="muted">—</span>}</td>
                  <td className="num">{i.lastClose?.toFixed(2) ?? '—'}</td>
                  <td className="num">{i.lastEntry?.toFixed(2) ?? '—'}</td>
                  <td className="num">{distance(i.lastClose, i.lastEntry)}</td>
                  <td className="num">{i.stopLevel != null ? i.stopLevel.toFixed(2)
                    : <span className="muted small" title="No stop could be derived when this symbol was added">no stop</span>}
                    {i.stopHitOn && <span className="badge fail" style={{ marginLeft: 6 }}>hit {i.stopHitOn}</span>}</td>
                  <td className="num">{distance(i.lastClose, i.stopLevel)}</td>
                  <td className="small">
                    {i.lastCheckedDate ?? '—'}
                    {i.lastError && <div className="error small">{i.lastError}</div>}
                  </td>
                  <td><button className="ghost" onClick={() => remove(i.symbol)} disabled={busy}>Remove</button></td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      <div className="panel">
        <div className="section-row">
          <h2>Alerts {unread > 0 && <span className="muted small">· {unread} unread</span>}</h2>
          <button className="ghost" onClick={markAll} disabled={busy || unread === 0}>Mark all read</button>
        </div>
        {alerts.length === 0 ? <p className="muted small">No alerts yet.</p> : (
          <table>
            <thead>
              <tr><th>Day</th><th>Symbol</th><th>Type</th><th>Details</th><th /></tr>
            </thead>
            <tbody>
              {alerts.map((a) => (
                <tr key={a.id} className={a.readAt ? '' : 'unread'}>
                  <td className="small">{a.tradingDate}</td>
                  <td><strong>{a.symbol}</strong></td>
                  <td><span className={`badge ${ALERT_BADGE[a.type]}`}>{ALERT_LABEL[a.type]}</span></td>
                  <td>{a.message}</td>
                  <td>{!a.readAt &&
                    <button className="ghost" onClick={() => markOne(a.id)} disabled={busy}>Mark read</button>}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </>
  );
}
