import { useEffect, useState } from 'react';
import { api, type AnalysisReport, type ComponentScore, type HealthComponent } from '../api';
import CandleChart from '../components/CandleChart';
import { takePendingAnalyze } from '../analyzeLink';
import type { TradeDraft } from '../tradeLink';

function ComponentRow({ c }: { c: ComponentScore | HealthComponent }) {
  const pct = c.maxPoints > 0 ? (c.points / c.maxPoints) * 100 : 0;
  const color = c.status === 'PASS' ? 'var(--pass)' : c.status === 'PARTIAL' ? 'var(--partial)'
    : c.status === 'FAIL' ? 'var(--fail)' : 'var(--muted)';
  return (
    <tr>
      <td>{c.name}</td>
      <td>
        <span className="bar-track"><span className="bar-fill" style={{ width: `${pct}%`, background: color }} /></span>
        {c.points.toFixed(0)}/{c.maxPoints.toFixed(0)}
      </td>
      <td><span className={`badge ${c.status}`}>{c.status.replace(/_/g, ' ')}</span></td>
      <td className="muted small">{c.evidence[0] ?? ''}</td>
    </tr>
  );
}

/** {@code initialTicker}, or a ticker another tab linked to: analyze it on open. */
export default function AnalyzeView({ initialTicker, onTrade }: { initialTicker?: string; onTrade?: (draft: TradeDraft) => void } = {}) {
  const [opened] = useState(() => initialTicker ?? takePendingAnalyze());
  const [ticker, setTicker] = useState(opened ?? '');
  const [analyzed, setAnalyzed] = useState<string | null>(null);
  const [report, setReport] = useState<AnalysisReport | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [watchMsg, setWatchMsg] = useState<string | null>(null);

  const analyze = async () => {
    if (!ticker.trim()) return;
    setWatchMsg(null);
    setBusy(true); setError(null); setReport(null);
    const sym = ticker.trim().toUpperCase();
    setAnalyzed(sym); // chart loads even if analysis fails
    try {
      setReport(await api.analysis(ticker));
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  };

  useEffect(() => {
    if (!opened) return;
    const t = setTimeout(() => { void analyze(); }, 0); // run once on open, after the first render
    return () => clearTimeout(t);
    // runs once: the linked ticker is read when the view opens
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const addToWatchlist = async () => {
    if (!report) return;
    setError(null); setWatchMsg(null);
    try {
      await api.addToWatchlist(report.ticker);
      setWatchMsg(`Added ${report.ticker} to watchlist`);
    } catch (e) { setError(e instanceof Error ? e.message : String(e)); }
  };

  const h = report?.financialHealth;
  const v = h?.valuation;
  return (
    <>
      <div className="panel section-row">
        <input
          className="ticker" placeholder="TICKER" value={ticker}
          onChange={(e) => setTicker(e.target.value)}
          onKeyDown={(e) => e.key === 'Enter' && analyze()}
        />
        <button className="action" onClick={analyze} disabled={busy}>{busy ? 'Analyzing…' : 'Analyze'}</button>
      </div>
      {error && <p className="error">{error}</p>}
      {watchMsg && <p className="statusline">{watchMsg}</p>}
      {analyzed && <CandleChart ticker={analyzed} />}
      {report && (
        <>
          <div className="panel section-row">
            <h2 style={{ margin: 0 }}>
              {report.companyName} <span className="muted small">({report.ticker})</span>
            </h2>
            <div style={{ display: 'flex', gap: 10, alignItems: 'center' }}>
              <span className={`badge ${report.classification.classification}`}>
                {report.classification.classification.replace(/_/g, ' ')}
              </span>
              <span className={`badge ${report.marketRegime.regime}`}>
                market: {report.marketRegime.regime.replace(/_/g, ' ')}
              </span>
              <span className="muted small">as of {report.asOf}</span>
              <button className="ghost" onClick={addToWatchlist}>Add to watchlist</button>
              {onTrade && (
                <button className="action" onClick={() => onTrade({
                  ticker: report.ticker, entry: report.tradeSetup.entry, stop: report.tradeSetup.stop })}>Buy</button>
              )}
            </div>
          </div>
          {report.dataGap && <p className="panel small" role="status">{report.dataGap.message}</p>}
          <div className="grid grid-3">
            <div className="panel">
              <h3>CAN SLIM</h3>
              <div className="score-big">{report.canSlim.total.toFixed(0)}
                <span className="score-max">/100</span>
                <span className={`badge ${report.classification.classification}`} style={{ marginLeft: 10 }}>
                  {report.classification.classification.replace(/_/g, ' ')}
                </span>
              </div>
              <p className="small muted">completeness {report.canSlim.completenessPct.toFixed(0)}% · {report.dataMode} mode</p>
            </div>
            <div className="panel">
              <h3>Technical / Institutional</h3>
              <div className="score-big">{report.technicalScore.points.toFixed(0)}
                <span className="score-max">/{report.technicalScore.maxPoints.toFixed(0)}</span>
              </div>
              <p className="small muted">
                institutional conviction {report.institutionalConviction.points.toFixed(0)}
                /{report.institutionalConviction.maxPoints.toFixed(0)}
              </p>
            </div>
            <div className="panel">
              <h3>Financial Health <span className="small muted">({h?.methodologyVersion})</span></h3>
              <div className="score-big">{h?.score != null ? h.score.toFixed(0) : '—'}
                <span className={`badge ${h?.rating ?? ''}`} style={{ marginLeft: 10 }}>{h?.rating.replace(/_/g, ' ')}</span>
              </div>
              <p className="small muted">
                {h?.balanceSheetType.toLowerCase()} balance sheet · {h?.completenessPct.toFixed(0)}% completeness
              </p>
            </div>
          </div>

          {report.forecast && (
            <div className="panel">
              <h3>
                Directional bias{' '}
                <span className="small muted">
                  ({report.forecast.method} · next ~{report.forecast.expectedRange?.horizonDays ?? 20} sessions)
                </span>
              </h3>
              <div className="score-big">{report.forecast.score}
                <span className="score-max">/100</span>
                <span className={`badge ${report.forecast.bias}`} style={{ marginLeft: 10 }}>
                  {report.forecast.bias}
                </span>
              </div>
              {report.forecast.expectedRange && (
                <p className="small muted">
                  Volatility band {report.forecast.expectedRange.low.toFixed(2)} –{' '}
                  {report.forecast.expectedRange.high.toFixed(2)} · {report.forecast.expectedRange.basis}
                </p>
              )}
              <table>
                <tbody>
                  {report.forecast.factors.map((f) => (
                    <tr key={f.name}>
                      <td>{f.name}</td>
                      <td className="num">{f.points}/{f.maxPoints}</td>
                      <td className="muted small">{f.detail || '—'}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
              {report.forecast.reasons.map((r, i) => <p key={'r' + i} className="small">• {r}</p>)}
              {report.forecast.risks.map((r, i) => <p key={'k' + i} className="small muted">• {r}</p>)}
              <p className="small muted">
                Rules-based bias from price evidence — not a price target or a recommendation to trade.
              </p>
            </div>
          )}

          <div className="grid grid-2">
            <div className="panel">
              <h2>CAN SLIM components</h2>
              <table>
                <tbody>{report.canSlim.components.map((c) => <ComponentRow key={c.key} c={c} />)}</tbody>
              </table>
            </div>
            <div className="panel">
              <h2>Financial Health components</h2>
              {h ? (
                <table>
                  <tbody>{h.components.map((c) => <ComponentRow key={c.key} c={c} />)}</tbody>
                </table>
              ) : <p className="muted small">Not computed.</p>}
              {v && (v.priceToEarnings || v.priceToSales || v.priceToBook) && (
                <p className="small muted" style={{ marginTop: 12 }}>
                  Valuation (informational): P/E {v.priceToEarnings?.toFixed(1) ?? '—'},
                  P/S {v.priceToSales?.toFixed(1) ?? '—'},
                  P/B {v.priceToBook?.toFixed(1) ?? '—'}
                </p>
              )}
              {h?.notes.map((n, i) => <p key={i} className="small muted">• {n}</p>)}
            </div>
          </div>

          <div className="grid grid-2">
            <div className="panel">
              <h2>Trade setup</h2>
              <p>
                <span className={`badge ${report.tradeSetup.status}`}>{report.tradeSetup.status}</span>
                {report.tradeSetup.pattern && report.tradeSetup.pattern !== 'NONE' && (
                  <span className="small muted"> {report.tradeSetup.pattern.replace(/_/g, ' ')}</span>
                )}
                {report.tradeSetup.currentPrice != null && (
                  <span className="small muted"> · last {report.tradeSetup.currentPrice.toFixed(2)}</span>
                )}
              </p>
              {report.tradeSetup.entry != null && (
                <table>
                  <tbody>
                    <tr><td>Entry</td><td className="num">{report.tradeSetup.entry.toFixed(2)}</td><td className="muted small">{report.tradeSetup.entryRationale}</td></tr>
                    <tr><td>Stop</td><td className="num">{report.tradeSetup.stop?.toFixed(2) ?? '—'}</td><td className="muted small">{report.tradeSetup.stopRationale}</td></tr>
                    {report.tradeSetup.riskPerShare != null && (
                      <tr><td>Risk/share</td><td className="num">{report.tradeSetup.riskPerShare.toFixed(2)}</td>
                        <td className="muted small">{report.tradeSetup.riskPct != null ? `${report.tradeSetup.riskPct.toFixed(1)}% of entry` : ''}</td></tr>
                    )}
                    {report.tradeSetup.scenarios.map((s) => (
                      <tr key={s.label}><td>{s.label}</td><td className="num">{s.target.toFixed(2)}</td><td className="num">R:R {s.riskReward.toFixed(1)}</td></tr>
                    ))}
                  </tbody>
                </table>
              )}
              {report.tradeSetup.extended && (
                <p className="small muted">
                  Extended {report.tradeSetup.distanceFromEntryPct?.toFixed(1) ?? '—'}% above entry — chase risk.
                </p>
              )}
              {(report.tradeSetup.horizons?.length ?? 0) > 0 && (
                <>
                  <h3>Research horizons</h3>
                  <table>
                    <thead><tr><th>Horizon</th><th className="num">Sessions</th><th className="num">Lower</th><th className="num">Upper</th></tr></thead>
                    <tbody>
                      {report.tradeSetup.horizons.map((hz) => (
                        <tr key={hz.label}>
                          <td>{hz.label}</td><td className="num">{hz.sessions}</td>
                          <td className="num">{hz.lowerBand.toFixed(2)}</td><td className="num">{hz.upperBand.toFixed(2)}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                  <p className="small muted">{report.tradeSetup.horizons[0].basis}</p>
                </>
              )}
              <ul className="evidence">{report.tradeSetup.notes.map((r, i) => <li key={i}>• {r}</li>)}</ul>
            </div>
            <div className="panel">
              <h2>Explanation</h2>
              <p>{report.explanation.summary}</p>
              <h3>Why {report.classification.classification.replace(/_/g, ' ').toLowerCase()}</h3>
              <ul className="evidence">{report.explanation.whyQualified.map((r, i) => <li key={i}>• {r}</li>)}</ul>
              <h3>What invalidates this</h3>
              <ul className="evidence">{report.explanation.whatInvalidates.map((r, i) => <li key={i}>• {r}</li>)}</ul>
              {report.explanation.missingEvidence.length > 0 && (
                <>
                  <h3>Missing evidence</h3>
                  <ul className="evidence">{report.explanation.missingEvidence.map((r, i) => <li key={i}>• {r}</li>)}</ul>
                </>
              )}
              {report.unavailableMetrics.length > 0 && (
                <details style={{ marginTop: 8 }}>
                  <summary>Missing today: source failed or had no figure ({report.unavailableMetrics.length})</summary>
                  <ul className="evidence">{report.unavailableMetrics.map((u, i) => <li key={i}>• {u}</li>)}</ul>
                </details>
              )}
              {(report.noSourceMetrics ?? []).length > 0 && (
                <details style={{ marginTop: 8 }}>
                  <summary>No source in this app ({report.noSourceMetrics!.length})</summary>
                  <ul className="evidence">{report.noSourceMetrics!.map((u, i) => <li key={i}>• {u}</li>)}</ul>
                </details>
              )}
            </div>
          </div>

          <div className="grid grid-2">
            <div className="panel">
              <h2>Classification: {report.classification.classification.replace(/_/g, ' ')}</h2>
              <ul className="evidence">{report.classification.reasons.map((r, i) => <li key={i}>• {r}</li>)}</ul>
            </div>
            <div className="panel">
              <h2>Risks</h2>
              {report.classification.riskFlags.length === 0 && report.weaknesses.length === 0 ? (
                <p className="muted small">No risk flags raised.</p>
              ) : (
                <ul className="evidence">
                  {report.classification.riskFlags.map((r, i) => <li key={`rf${i}`}>• {r}</li>)}
                  {report.weaknesses.map((w, i) => <li key={`w${i}`}>• {w}</li>)}
                </ul>
              )}
              {report.strengths.length > 0 && (
                <>
                  <h3>Strengths</h3>
                  <ul className="evidence">{report.strengths.map((s, i) => <li key={i}>• {s}</li>)}</ul>
                </>
              )}
            </div>
          </div>

          {report.dataWarnings.length > 0 && (
            <div className="panel">
              <h2>Data warnings</h2>
              <ul className="evidence">{report.dataWarnings.map((w, i) => <li key={i}>• {w}</li>)}</ul>
            </div>
          )}
          <p className="small muted">
            {report.ticker} · {report.companyName} · as of {report.asOf}
            {report.synthetic ? ' · SYNTHETIC data' : ''} · market regime {report.marketRegime.regime}
          </p>
        </>
      )}
    </>
  );
}
