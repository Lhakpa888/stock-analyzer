import { useState } from 'react';
import { api, type AnalysisReport, type ComponentScore, type HealthComponent } from '../api';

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

export default function AnalyzeView() {
  const [ticker, setTicker] = useState('');
  const [report, setReport] = useState<AnalysisReport | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const analyze = async () => {
    if (!ticker.trim()) return;
    setBusy(true); setError(null); setReport(null);
    try {
      setReport(await api.analysis(ticker));
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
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
      {report && (
        <>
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
                {report.tradeSetup.pattern && <span className="small muted"> {report.tradeSetup.pattern.replace(/_/g, ' ')}</span>}
              </p>
              {report.tradeSetup.entryPrice != null && (
                <table>
                  <tbody>
                    <tr><td>Entry</td><td className="num">{report.tradeSetup.entryPrice.toFixed(2)}</td><td className="muted small">{report.tradeSetup.entryBasis}</td></tr>
                    <tr><td>Stop</td><td className="num">{report.tradeSetup.invalidationPrice?.toFixed(2) ?? '—'}</td><td className="muted small">{report.tradeSetup.invalidationBasis}</td></tr>
                    {report.tradeSetup.scenarios.map((s) => (
                      <tr key={s.label}><td>{s.label}</td><td className="num">{s.targetPrice.toFixed(2)}</td><td className="num">R:R {s.riskReward.toFixed(1)}</td></tr>
                    ))}
                  </tbody>
                </table>
              )}
              {report.tradeSetup.horizons?.length > 0 && (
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
              <ul className="evidence">{report.tradeSetup.reasons.map((r, i) => <li key={i}>• {r}</li>)}</ul>
            </div>
            <div className="panel">
              <h2>Explanation</h2>
              <p>{report.explanation.headline}</p>
              <h3>Why</h3>
              <ul className="evidence">{report.explanation.supportingReasons.map((r, i) => <li key={i}>• {r}</li>)}</ul>
              <h3>What invalidates this</h3>
              <ul className="evidence">{report.explanation.whatInvalidates.map((r, i) => <li key={i}>• {r}</li>)}</ul>
              {report.unavailableMetrics.length > 0 && (
                <details style={{ marginTop: 8 }}>
                  <summary>Unavailable data ({report.unavailableMetrics.length})</summary>
                  <ul className="evidence">{report.unavailableMetrics.map((u, i) => <li key={i}>• {u}</li>)}</ul>
                </details>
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
