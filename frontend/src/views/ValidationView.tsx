import { useState } from 'react';
import { api } from '../api';
import type { PatternStudyReport, BiasReport, ForwardStats } from '../api';

const HORIZONS = ['5', '10', '21'];
const BIAS_HORIZONS = ['5', '21', '63'];

function Stat({ s }: { s?: ForwardStats }) {
  if (!s || s.n === 0) return <span className="muted">—</span>;
  return (
    <span title={`n=${s.n} median ${fmt(s.medianPct)}% MAE ${fmt(s.meanMaePct)}%${s.excessPct != null ? ` excess ${fmt(s.excessPct)}%` : ''}`}>
      {fmt(s.meanPct)}% <span className="muted small">({fmt(s.pctPositive)}% pos)</span>
    </span>
  );
}

function fmt(v: number | null | undefined): string {
  return v == null ? '—' : v.toFixed(1);
}

export default function ValidationView() {
  const [pat, setPat] = useState<PatternStudyReport | null>(null);
  const [bias, setBias] = useState<BiasReport | null>(null);
  const [busyPat, setBusyPat] = useState(false);
  const [busyBias, setBusyBias] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [expanded, setExpanded] = useState<string | null>(null);

  const runPatterns = async () => {
    setBusyPat(true); setError(null);
    try { setPat(await api.patternStudy()); }
    catch (e) { setError(e instanceof Error ? e.message : 'pattern study failed'); }
    finally { setBusyPat(false); }
  };
  const runBias = async () => {
    setBusyBias(true); setError(null);
    try { setBias(await api.biasValidation()); }
    catch (e) { setError(e instanceof Error ? e.message : 'bias validation failed'); }
    finally { setBusyBias(false); }
  };

  return (
    <div className="view">
      <div className="panel section-row">
        <h2>Historical signal validation</h2>
        <p className="muted small" style={{ margin: 0 }}>
          What happened after signals in stored history — research statistics, not forecasts.
        </p>
      </div>
      {error && <p className="error">{error}</p>}

      <div className="panel">
        <div className="section-row">
          <h3>Candlestick pattern outcomes</h3>
          <button onClick={runPatterns} disabled={busyPat}>
            {busyPat ? 'Scanning stored bars…' : pat ? 'Re-run study' : 'Run study'}
          </button>
        </div>
        {pat && (
          <>
            <p className="small muted">
              {pat.symbolsScanned} symbols scanned · {pat.totalEvents.toLocaleString()} events ·
              {' '}baseline 21d mean {fmt(pat.baselineWindows['21']?.meanPct)}%
              ({fmt(pat.baselineWindows['21']?.pctPositive)}% pos)
            </p>
            <table>
              <thead>
                <tr>
                  <th>Pattern</th><th>Dir</th><th>Events</th>
                  {HORIZONS.map((h) => <th key={h}>{h}d mean (pos)</th>)}
                  <th>21d MAE</th>
                </tr>
              </thead>
              <tbody>
                {pat.patterns.map((p) => (
                  <>
                    <tr key={p.pattern} onClick={() => setExpanded(expanded === p.pattern ? null : p.pattern)}
                        style={{ cursor: 'pointer' }}>
                      <td>{p.pattern.replace(/_/g, ' ')}</td>
                      <td><span className={`badge ${p.direction}`}>{p.direction}</span></td>
                      <td className="num">{p.events}</td>
                      {HORIZONS.map((h) => <td key={h}><Stat s={p.windows[h]} /></td>)}
                      <td className="num">{fmt(p.windows['21']?.meanMaePct)}%</td>
                    </tr>
                    {expanded === p.pattern && (
                      <tr key={p.pattern + '-x'}>
                        <td colSpan={7}>
                          <table>
                            <tbody>
                              {p.splits.map((sp) => (
                                <tr key={sp.dimension + sp.bucket}>
                                  <td className="muted small">{sp.dimension.replace(/_/g, ' ')}: <b>{sp.bucket.replace(/_/g, ' ')}</b></td>
                                  {HORIZONS.map((h) => <td key={h}><Stat s={sp.windows[h]} /></td>)}
                                  <td className="num muted small">n={sp.windows['21']?.n ?? 0}</td>
                                </tr>
                              ))}
                            </tbody>
                          </table>
                        </td>
                      </tr>
                    )}
                  </>
                ))}
              </tbody>
            </table>
            {pat.limitations.map((l, i) => <p key={i} className="small muted">• {l}</p>)}
          </>
        )}
      </div>

      <div className="panel">
        <div className="section-row">
          <h3>Directional-bias score validation</h3>
          <button onClick={runBias} disabled={busyBias}>
            {busyBias ? 'Reconstructing scores…' : bias ? 'Re-run validation' : 'Run validation'}
          </button>
        </div>
        {bias && (
          <>
            <p className="small muted">
              {bias.symbolsScanned} symbols · {bias.observations.toLocaleString()} reconstructions ·
              {' '}{bias.oosObservations.toLocaleString()} out-of-sample (after {bias.oosBoundary ?? 'n/a'})
              {bias.benchmark ? ` · benchmark ${bias.benchmark}` : ''}
            </p>
            <p className="small"><b>Verdict:</b> {bias.verdict}</p>
            <table>
              <thead>
                <tr>
                  <th>Score range</th><th>Obs</th>
                  {BIAS_HORIZONS.map((h) => <th key={h}>OOS {h}d mean (pos / excess)</th>)}
                </tr>
              </thead>
              <tbody>
                {bias.buckets.map((b) => (
                  <tr key={b.range}>
                    <td>{b.range}</td>
                    <td className="num">{b.observations}</td>
                    {BIAS_HORIZONS.map((h) => {
                      const s = b.oos[h];
                      return (
                        <td key={h}>
                          <Stat s={s} />
                          {s?.excessPct != null && <span className="muted small"> / {fmt(s.excessPct)}%</span>}
                        </td>
                      );
                    })}
                  </tr>
                ))}
              </tbody>
            </table>
            {bias.limitations.map((l, i) => <p key={i} className="small muted">• {l}</p>)}
          </>
        )}
      </div>
    </div>
  );
}
