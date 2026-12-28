import { Fragment, useEffect, useState } from 'react';
import { api, type BacktestReport, type BacktestSettings } from '../api';
import OutOfSample from '../components/OutOfSample';
import MomentumPanel from '../components/MomentumPanel';
import BookMomentumPanel from '../components/BookMomentumPanel';

export default function BacktestView({ onAnalyze }: { onAnalyze?: (ticker: string) => void } = {}) {
  const [strategies, setStrategies] = useState<string[]>([]);
  const [strategy, setStrategy] = useState('breakout');
  const [symbols, setSymbols] = useState('');
  const [oosFrom, setOosFrom] = useState('');
  // realistic defaults: costs and slippage on, 1% of equity risked per trade
  const [costBps, setCostBps] = useState('5');
  const [slippageBps, setSlippageBps] = useState('5');
  const [sizing, setSizing] = useState<'ALL_IN' | 'RISK_BASED'>('RISK_BASED');
  const [riskPercent, setRiskPercent] = useState('1');
  const [report, setReport] = useState<BacktestReport | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [expanded, setExpanded] = useState<string | null>(null);

  useEffect(() => {
    api.backtestStrategies().then((m) => setStrategies(Object.keys(m))).catch(() => {});
  }, []);

  const run = async () => {
    setBusy(true); setError(null);
    try {
      const list = symbols.trim() ? symbols.split(',').map((s) => s.trim()).filter(Boolean) : [];
      const settings: BacktestSettings = {
        costBps: Number(costBps), slippageBps: Number(slippageBps), sizing,
        // the user types a percent; the API takes a fraction (1% → 0.01)
        ...(sizing === 'RISK_BASED' ? { riskPct: Number(riskPercent) / 100 } : {}),
      };
      setReport(await api.backtest(strategy, list, oosFrom || undefined, settings));
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  };

  const a = report?.aggregate;
  return (
    <>
      <div className="panel section-row">
        <div style={{ display: 'flex', gap: 12, alignItems: 'center', flexWrap: 'wrap' }}>
          <select value={strategy} onChange={(e) => setStrategy(e.target.value)}
            style={{ background: '#0d1117', color: 'var(--text)', border: '1px solid var(--border)', borderRadius: 6, padding: '8px 10px' }}>
            {strategies.map((s) => <option key={s} value={s}>{s}</option>)}
          </select>
          <input className="ticker" style={{ width: 320 }} placeholder="Symbols (blank = all stored stocks)"
            value={symbols} onChange={(e) => setSymbols(e.target.value)} />
          <label className="small muted">
            Cost (bps){' '}
            <input type="number" min="0" step="0.5" aria-label="Cost (bps)" style={{ width: 64 }} value={costBps}
              onChange={(e) => setCostBps(e.target.value)} />
          </label>
          <label className="small muted">
            Slippage (bps){' '}
            <input type="number" min="0" step="0.5" aria-label="Slippage (bps)" style={{ width: 64 }} value={slippageBps}
              onChange={(e) => setSlippageBps(e.target.value)} />
          </label>
          <label className="small muted">
            Sizing{' '}
            <select aria-label="Sizing" value={sizing} onChange={(e) => setSizing(e.target.value as 'ALL_IN' | 'RISK_BASED')}>
              <option value="RISK_BASED">Risk-based</option>
              <option value="ALL_IN">All-in</option>
            </select>
          </label>
          {sizing === 'RISK_BASED' && (
            <label className="small muted">
              Risk per trade (%){' '}
              <input type="number" min="0" max="100" step="0.25" aria-label="Risk per trade (%)" style={{ width: 64 }}
                value={riskPercent} onChange={(e) => setRiskPercent(e.target.value)} />
            </label>
          )}
          <label className="small muted">
            Hold out after{' '}
            <input type="date" aria-label="Hold out after" value={oosFrom}
              onChange={(e) => setOosFrom(e.target.value)} />
          </label>
        </div>
        <button className="action" onClick={run} disabled={busy}>{busy ? 'Running…' : 'Run backtest'}</button>
      </div>
      {error && <p className="error">{error}</p>}
      {a && (
        <>
          <div className="grid grid-3">
            <div className="panel stat">
              <div className="value">{a.equalWeightReturnPct != null ? `${a.equalWeightReturnPct}%` : '—'}</div>
              <div className="label">Equal-weight return ({a.symbolsTested} symbols)</div>
            </div>
            <div className="panel stat">
              <div className="value">{a.winRatePct != null ? `${a.winRatePct}%` : '—'}</div>
              <div className="label">Win rate ({a.totalTrades} trades)</div>
            </div>
            <div className="panel stat">
              <div className="value">{a.avgBuyHoldReturnPct != null ? `${a.avgBuyHoldReturnPct}%` : '—'}</div>
              <div className="label">Avg buy-hold baseline</div>
            </div>
          </div>
          <div className="panel">
            <h2>Out-of-sample check</h2>
            <OutOfSample all={a} inSample={report!.inSample} outOfSample={report!.outOfSample}
              cutoff={report!.split?.cutoff} purgedTrades={report!.split?.purgedTrades}
              oosCi95LoPct={report!.split?.oosCi95LoPct} oosCi95HiPct={report!.split?.oosCi95HiPct}
              oosEvidence={report!.split?.oosEvidence} windows={report!.split?.windows}
              windowSummary={report!.split?.windowSummary} />
          </div>
          <div className="panel">
            <h2>Per-symbol results {report && <span className="small muted">· {report.from} → {report.to}</span>}</h2>
            <table>
              <thead>
                <tr><th>Symbol</th><th className="num">Trades</th><th className="num">Win%</th><th className="num">Avg ret</th><th className="num">Avg R</th><th className="num">Total</th><th className="num">Max DD</th><th className="num">Buy-hold</th></tr>
              </thead>
              <tbody>
                {report!.results.map((r) => (
                  <Fragment key={r.symbol}>
                    <tr className="clickable" onClick={() => setExpanded(expanded === r.symbol ? null : r.symbol)}>
                      <td><strong>{r.symbol}</strong></td>
                      <td className="num">{r.trades.length}</td>
                      <td className="num">{r.winRatePct ?? '—'}</td>
                      <td className="num">{r.avgReturnPct ?? '—'}</td>
                      <td className="num">{r.avgR ?? '—'}</td>
                      <td className="num">{r.totalReturnPct}%</td>
                      <td className="num">{r.maxDrawdownPct}%</td>
                      <td className="num">{r.buyHoldReturnPct}%</td>
                    </tr>
                    {expanded === r.symbol && (
                      <tr key={r.symbol + '-trades'}>
                        <td colSpan={8}>
                          <table>
                            <thead><tr><th>Entry</th><th className="num">Price</th><th>Exit</th><th className="num">Price</th><th className="num">Ret%</th><th className="num">R</th><th>Why</th></tr></thead>
                            <tbody>
                              {r.trades.map((t, i) => (
                                <tr key={i}>
                                  <td>{t.entryDate}</td><td className="num">{t.entryPrice.toFixed(2)}</td>
                                  <td>{t.exitDate}</td><td className="num">{t.exitPrice.toFixed(2)}</td>
                                  <td className="num" style={{ color: t.returnPct >= 0 ? 'var(--pass)' : 'var(--fail)' }}>{t.returnPct}</td>
                                  <td className="num">{t.rMultiple}</td>
                                  <td className="muted small">{t.exitReason}{t.exitBasis ? ` — ${t.exitBasis}` : ''}</td>
                                </tr>
                              ))}
                            </tbody>
                          </table>
                        </td>
                      </tr>
                    )}
                  </Fragment>
                ))}
              </tbody>
            </table>
            {report!.skipped.length > 0 && (
              <p className="small muted" style={{ marginTop: 8 }}>
                Skipped: {report!.skipped.map((s) => `${s.symbol} (${s.reason})`).join(', ')}
              </p>
            )}
          </div>
          <div className="panel">
            <ul className="evidence">{report!.notes.map((n, i) => <li key={i}>• {n}</li>)}</ul>
          </div>
        </>
      )}
      <MomentumPanel onAnalyze={onAnalyze} />
      <BookMomentumPanel onAnalyze={onAnalyze} />
    </>
  );
}
