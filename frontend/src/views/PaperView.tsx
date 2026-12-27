import { useEffect, useState } from 'react';
import { api, type PaperPosition } from '../api';

export default function PaperView() {
  const [positions, setPositions] = useState<PaperPosition[]>([]);
  const [symbol, setSymbol] = useState('');
  const [shares, setShares] = useState('10');
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const load = () => api.paperPositions().then(setPositions).catch((e) => setError(e.message));
  useEffect(() => { load(); }, []);

  const open = async () => {
    setError(null); setMessage(null);
    const n = Number(shares.trim());
    if (!shares.trim() || !Number.isFinite(n) || n <= 0) {
      setError('Shares must be a number greater than 0');
      return;
    }
    try {
      await api.openPaperPosition(symbol, n);
      setMessage(`Opened ${symbol.toUpperCase()}`);
      setSymbol('');
      load();
    } catch (e) { setError(e instanceof Error ? e.message : String(e)); }
  };

  const refresh = async () => {
    setError(null); setMessage(null);
    try {
      const r = await api.refreshPaper();
      setMessage(`Refresh: ${r.closed} position${r.closed === 1 ? '' : 's'} closed by rules`);
      load();
    } catch (e) { setError(e instanceof Error ? e.message : String(e)); }
  };

  const close = async (id: number) => {
    setError(null); setMessage(null);
    try {
      await api.closePaperPosition(id);
      load();
    } catch (e) { setError(e instanceof Error ? e.message : String(e)); }
  };

  const open_ = positions.filter((p) => p.status === 'OPEN');
  const closed = positions.filter((p) => p.status === 'CLOSED');
  const realizedTotal = closed.reduce((s, p) => s + (p.realizedPnl ?? 0), 0);
  const unrealTotal = open_.reduce((s, p) => s + (p.unrealizedPnl ?? 0), 0);

  const row = (p: PaperPosition, showClose: boolean) => (
    <tr key={p.id}>
      <td><strong>{p.symbol}</strong>{p.problem && <div className="error small">{p.problem}</div>}</td>
      <td className="num">{p.shares}</td>
      <td>{p.entryDate}</td>
      <td className="num">{p.entryPrice.toFixed(2)}</td>
      <td className="num">{p.stopPrice.toFixed(2)}</td>
      <td>{p.exitDate ?? '—'}</td>
      <td className="num">{p.exitPrice?.toFixed(2) ?? '—'}</td>
      <td>{p.exitReason ?? '—'}</td>
      <td className="num">{p.markPrice?.toFixed(2) ?? '—'}</td>
      <td className="num" style={{ color: (p.unrealizedPnl ?? p.realizedPnl ?? 0) >= 0 ? 'var(--pass)' : 'var(--fail)' }}>
        {(p.unrealizedPnl ?? p.realizedPnl)?.toFixed(2) ?? '—'}
      </td>
      <td>{showClose && <button className="ghost" onClick={() => close(p.id)}>Close</button>}</td>
    </tr>
  );

  const head = (
    <thead>
      <tr><th>Symbol</th><th className="num">Shares</th><th>Entry</th><th className="num">Price</th>
        <th className="num">Stop</th><th>Exit</th><th className="num">Price</th><th>Reason</th>
        <th className="num">Mark</th><th className="num">P&L</th><th /></tr>
    </thead>
  );

  return (
    <>
      <div className="grid grid-3">
        <div className="panel stat">
          <div className="value">{open_.length}</div>
          <div className="label">Open positions · unrealized {unrealTotal.toFixed(2)}</div>
        </div>
        <div className="panel stat">
          <div className="value">{closed.length}</div>
          <div className="label">Closed · realized {realizedTotal.toFixed(2)}</div>
        </div>
        <div className="panel stat">
          <div className="value" style={{ fontSize: 16, paddingTop: 10 }}>internal ledger</div>
          <div className="label">No broker routing; marks from stored bars</div>
        </div>
      </div>

      <div className="panel section-row">
        <div style={{ display: 'flex', gap: 12, alignItems: 'center' }}>
          <input className="ticker" placeholder="SYMBOL" value={symbol}
            onChange={(e) => setSymbol(e.target.value)} style={{ width: 120 }} />
          <input className="ticker" placeholder="SHARES" value={shares}
            onChange={(e) => setShares(e.target.value)} style={{ width: 90, textTransform: 'none' }} />
        </div>
        <div style={{ display: 'flex', gap: 8 }}>
          <button className="ghost" onClick={refresh}>Apply exit rules</button>
          <button className="action" onClick={open} disabled={!symbol.trim()}>Open at last close</button>
        </div>
      </div>
      {error && <p className="error">{error}</p>}
      {message && <p className="statusline">{message}</p>}

      <div className="panel">
        <h2>Open positions</h2>
        {open_.length === 0 ? <p className="muted small">None.</p> : (
          <table>{head}<tbody>{open_.map((p) => row(p, true))}</tbody></table>
        )}
      </div>
      <div className="panel">
        <h2>Closed positions</h2>
        {closed.length === 0 ? <p className="muted small">None.</p> : (
          <table>{head}<tbody>{closed.map((p) => row(p, false))}</tbody></table>
        )}
      </div>
    </>
  );
}
