import { Fragment, useEffect, useRef, useState } from 'react';
import { api } from '../api';
import { formatDate } from '../format';
import type {
  PatternStudyReport, BiasReport, ForwardStats, ValidationJobView,
  UniverseCoverage, AblationRow,
} from '../api';

const PAT_HORIZONS = ['5', '10', '21', '63'];
const BIAS_HORIZONS = ['5', '21', '63'];
const UNIVERSES = ['STORED', 'SP500', 'NASDAQ100', 'NASDAQ_ALL', 'NASDAQ_ETFS', 'ETFS'];

function fmt(v: number | null | undefined): string {
  return v == null ? '—' : v.toFixed(1);
}

function Stat({ s }: { s?: ForwardStats }) {
  if (!s || s.n === 0) return <span className="muted">—</span>;
  const ci = s.ci95LoPct != null && s.ci95HiPct != null
    ? ` CI[${fmt(s.ci95LoPct)},${fmt(s.ci95HiPct)}]` : '';
  return (
    <span title={`n=${s.n} clusters=${s.clusters} median ${fmt(s.medianPct)}% MAE ${fmt(s.meanMaePct)}%`
      + `${s.excessPct != null ? ` excess ${fmt(s.excessPct)}%` : ''}${ci}`}>
      {fmt(s.meanPct)}% <span className="muted small">({fmt(s.pctPositive)}%)</span>
    </span>
  );
}

function EvidenceBadge({ label }: { label?: string }) {
  if (!label) return null;
  const cls = label === 'PROMISING_OUT_OF_SAMPLE' ? 'BULLISH'
    : label === 'UNDERPERFORMED_BASELINE' ? 'BEARISH'
    : label === 'NO_DEMONSTRATED_EDGE' || label === 'PROMISING_IN_SAMPLE_ONLY' ? 'NEUTRAL' : '';
  return <span className={`badge ${cls}`} title={label}>{label.replace(/_/g, ' ')}</span>;
}

function CoverageLine({ c }: { c?: UniverseCoverage | null }) {
  if (!c) return null;
  return (
    <p className="small muted">
      coverage: {c.totalSymbols.toLocaleString()} in universe · {c.withData.toLocaleString()} with data ·
      {' '}{c.sufficientLookback.toLocaleString()} sufficient · {c.excluded.toLocaleString()} excluded
      {c.dataFrom && c.dataTo ? ` · bars ${formatDate(c.dataFrom)}…${formatDate(c.dataTo)}` : ''}
      {c.exclusionReasons.length > 0 && (
        <span title={c.exclusionReasons.join('\n')}> · <u>{c.exclusionReasons.length} exclusion reasons</u></span>
      )}
    </p>
  );
}

export default function ValidationView() {
  const [universe, setUniverse] = useState('STORED');
  const [custom, setCustom] = useState('');
  const [jobs, setJobs] = useState<ValidationJobView[]>([]);
  const [active, setActive] = useState<ValidationJobView | null>(null);
  const [pat, setPat] = useState<PatternStudyReport | null>(null);
  const [bias, setBias] = useState<BiasReport | null>(null);
  const [btResult, setBtResult] = useState<Record<string, unknown> | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [expanded, setExpanded] = useState<string | null>(null);
  const pollRef = useRef<ReturnType<typeof setInterval> | null>(null);

  const refreshJobs = async () => {
    try { setJobs(await api.validationJobs()); } catch { /* backend may be offline */ }
  };
  useEffect(() => {
    refreshJobs();
    return () => { if (pollRef.current) clearInterval(pollRef.current); };
  }, []);

  const launch = async (kind: 'PATTERNS' | 'BIAS' | 'BACKTEST') => {
    setError(null);
    try {
      const symbols = custom.trim()
        ? custom.split(/[\s,]+/).map((s) => s.trim().toUpperCase()).filter(Boolean)
        : undefined;
      const job = await api.launchValidationJob({
        kind,
        universe: symbols ? 'CUSTOM' : universe,
        symbols,
        benchmark: 'SPY',
        ...(kind === 'BACKTEST' ? { strategy: 'momentum_breakout' } : {}),
      });
      setActive(job);
      setJobs((js) => [job, ...js]);
      poll(job);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'job launch failed');
    }
  };

  const poll = (job: ValidationJobView) => {
    if (pollRef.current) clearInterval(pollRef.current);
    pollRef.current = setInterval(async () => {
      try {
        const v = await api.validationJob(job.id);
        setActive(v);
        setJobs((js) => js.map((j) => (j.id === v.id ? v : j)));
        if (['COMPLETE', 'FAILED', 'INTERRUPTED'].includes(v.status)) {
          if (pollRef.current) clearInterval(pollRef.current);
          pollRef.current = null;
          if (v.status === 'COMPLETE') loadResult(v);
        }
      } catch { /* transient */ }
    }, 3000);
  };

  const loadResult = async (job: ValidationJobView) => {
    try {
      const r = await api.validationJobResult(job.id);
      if (!r) return;
      if (job.kind === 'PATTERNS') setPat(r as PatternStudyReport);
      else if (job.kind === 'BIAS') setBias(r as BiasReport);
      else setBtResult(r as Record<string, unknown>);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'result load failed');
    }
  };

  const resume = async (id: number) => {
    try {
      const v = await api.resumeValidationJob(id);
      setActive(v);
      poll(v);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'resume failed');
    }
  };

  const progress = active && active.totalSymbols > 0
    ? Math.round(((active.doneSymbols + active.failedSymbols) / Math.max(1, active.totalSymbols - active.skippedSymbols)) * 100)
    : null;

  return (
    <div className="view">
      <div className="panel section-row">
        <h2>Historical signal validation</h2>
        <p className="muted small" style={{ margin: 0 }}>
          Broad-universe research — async jobs persist progress and can be resumed.
          Statistics, not forecasts.
        </p>
      </div>
      {error && <p className="error">{error}</p>}

      <div className="panel">
        <div className="section-row">
          <h3>Research jobs</h3>
          <div style={{ display: 'flex', gap: 8, alignItems: 'center' }}>
            <select value={universe} onChange={(e) => setUniverse(e.target.value)} disabled={!!custom.trim()}>
              {UNIVERSES.map((u) => <option key={u} value={u}>{u.replace(/_/g, ' ')}</option>)}
            </select>
            <input
              placeholder="or custom: AAPL MSFT NVDA"
              value={custom}
              onChange={(e) => setCustom(e.target.value)}
              style={{ width: 220 }}
            />
            <button onClick={() => launch('PATTERNS')}>Patterns</button>
            <button onClick={() => launch('BIAS')}>Bias</button>
            <button onClick={() => launch('BACKTEST')}>Backtest</button>
          </div>
        </div>

        {active && (
          <p className="small">
            job #{active.id} {active.kind} [{active.universe}] — <b>{active.status}</b>
            {progress != null && active.status === 'RUNNING' && ` · ${progress}%`}
            {' '}({active.doneSymbols} done · {active.failedSymbols} failed · {active.skippedSymbols} skipped)
            {(active.status === 'INTERRUPTED' || active.status === 'FAILED') && (
              <button onClick={() => resume(active.id)} style={{ marginLeft: 8 }}>Resume</button>
            )}
            {active.error && <span className="error small"> · {active.error}</span>}
          </p>
        )}

        {jobs.length > 0 && (
          <table>
            <thead>
              <tr><th>#</th><th>Kind</th><th>Universe</th><th>Status</th>
                <th>Done</th><th>Failed</th><th>Skipped</th><th></th></tr>
            </thead>
            <tbody>
              {jobs.map((j) => (
                <tr key={j.id}>
                  <td className="num">{j.id}</td>
                  <td>{j.kind}</td>
                  <td>{j.universe}</td>
                  <td><span className={`badge ${j.status === 'COMPLETE' ? 'BULLISH' : j.status === 'FAILED' ? 'BEARISH' : 'NEUTRAL'}`}>{j.status}</span></td>
                  <td className="num">{j.doneSymbols}/{j.totalSymbols - j.skippedSymbols}</td>
                  <td className="num">{j.failedSymbols}</td>
                  <td className="num">{j.skippedSymbols}</td>
                  <td>
                    {j.status === 'COMPLETE' && <button onClick={() => { setActive(j); loadResult(j); }}>Load</button>}
                    {(j.status === 'INTERRUPTED' || j.status === 'FAILED') && <button onClick={() => resume(j.id)}>Resume</button>}
                    {j.status === 'RUNNING' && <button onClick={() => { setActive(j); poll(j); }}>Watch</button>}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      {pat && (
        <div className="panel">
          <div className="section-row"><h3>Candlestick pattern outcomes</h3></div>
          <CoverageLine c={pat.coverage} />
          <p className="small muted">
            {pat.symbolsScanned} symbols scanned · {pat.totalEvents.toLocaleString()} events ·
            baseline 21d mean {fmt(pat.baselineWindows['21']?.meanPct)}%
            {pat.devCutoff ? ` · OOS after ${formatDate(pat.devCutoff)}` : ''}
          </p>
          <table>
            <thead>
              <tr>
                <th>Pattern</th><th>Dir</th><th>Events</th>
                {PAT_HORIZONS.map((h) => <th key={h}>{h}d mean (pos)</th>)}
                <th>21d excess</th><th>Evidence</th>
              </tr>
            </thead>
            <tbody>
              {pat.patterns.map((p) => (
                <Fragment key={p.pattern}>
                  <tr key={p.pattern} onClick={() => setExpanded(expanded === p.pattern ? null : p.pattern)}
                      style={{ cursor: 'pointer' }}>
                    <td>{p.pattern.replace(/_/g, ' ')}</td>
                    <td><span className={`badge ${p.direction}`}>{p.direction}</span></td>
                    <td className="num">{p.events}</td>
                    {PAT_HORIZONS.map((h) => <td key={h}><Stat s={p.windows[h]} /></td>)}
                    <td className="num">
                      {fmt(p.windows['21']?.excessPct)}%
                      {p.windows['21']?.ci95LoPct != null && (
                        <span className="muted small">
                          {' '}[{fmt(p.windows['21']?.ci95LoPct)}…{fmt(p.windows['21']?.ci95HiPct)}]
                        </span>
                      )}
                    </td>
                    <td><EvidenceBadge label={p.evidence} /></td>
                  </tr>
                  {expanded === p.pattern && (
                    <tr key={p.pattern + '-x'}>
                      <td colSpan={8}>
                        {p.direction === 'BEARISH' && Object.keys(p.dnWindows).length > 0 && (
                          <p className="small muted">
                            Direction-normalized (down move = favorable):&nbsp;
                            {PAT_HORIZONS.map((h) => (
                              <span key={h}>{h}d {fmt(p.dnWindows[h]?.meanPct)}%&nbsp;</span>
                            ))}
                          </p>
                        )}
                        {(p.oos['21']?.n ?? 0) > 0 && (
                          <p className="small muted">
                            dev 21d {fmt(p.dev['21']?.meanPct)}% vs OOS 21d {fmt(p.oos['21']?.meanPct)}%
                            {' '}(OOS excess {fmt(p.oos['21']?.excessPct)}%{p.qValue != null ? `, q=${p.qValue.toFixed(3)}` : ''})
                          </p>
                        )}
                        <table>
                          <tbody>
                            {p.splits.map((sp) => (
                              <tr key={sp.dimension + sp.bucket}>
                                <td className="muted small">{sp.dimension.replace(/_/g, ' ')}: <b>{sp.bucket.replace(/_/g, ' ')}</b></td>
                                {PAT_HORIZONS.map((h) => <td key={h}><Stat s={sp.windows[h]} /></td>)}
                                <td className="num muted small">n={sp.windows['21']?.n ?? 0}</td>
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
          {Object.keys(pat.failedSymbols).length > 0 && (
            <p className="small error">{Object.keys(pat.failedSymbols).length} symbols failed — see report</p>
          )}
          {pat.limitations.map((l, i) => <p key={i} className="small muted">• {l}</p>)}
        </div>
      )}

      {bias && (
        <div className="panel">
          <div className="section-row"><h3>Directional-bias score validation</h3></div>
          <CoverageLine c={bias.coverage} />
          <p className="small muted">
            {bias.symbolsScanned} symbols · {bias.observations.toLocaleString()} reconstructions ·
            {' '}{bias.oosObservations.toLocaleString()} out-of-sample (after {bias.oosBoundary ? formatDate(bias.oosBoundary) : 'n/a'})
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
          {bias.calibration.length > 0 && (
            <>
              <h4 className="small">Factor ablation — Spearman ρ (score vs forward return)</h4>
              <AblationTable rows={bias.calibration} />
            </>
          )}
          {Object.keys(bias.failedSymbols).length > 0 && (
            <p className="small error">{Object.keys(bias.failedSymbols).length} symbols failed</p>
          )}
          {bias.limitations.map((l, i) => <p key={i} className="small muted">• {l}</p>)}
        </div>
      )}

      {btResult && (
        <div className="panel">
          <div className="section-row"><h3>Strategy backtest — {String(btResult.strategy ?? '')}</h3></div>
          <CoverageLine c={btResult.coverage as UniverseCoverage} />
          <BacktestSummary result={btResult} />
        </div>
      )}
    </div>
  );
}

function AblationTable({ rows }: { rows: AblationRow[] }) {
  const models = [...new Set(rows.map((r) => r.model))];
  const horizons = [...new Set(rows.map((r) => r.horizon))].sort((a, b) => a - b);
  const find = (m: string, h: number) => rows.find((r) => r.model === m && r.horizon === h);
  return (
    <table>
      <thead>
        <tr><th>Model</th>{horizons.map((h) => <th key={h}>{h}d ρ (dev → OOS)</th>)}</tr>
      </thead>
      <tbody>
        {models.map((m) => (
          <tr key={m}>
            <td className="small">{m.replace(/_/g, ' ')}</td>
            {horizons.map((h) => {
              const r = find(m, h);
              const fmt3 = (v: number | null | undefined) => v == null ? '—' : v.toFixed(3);
              return <td key={h} className="num">{fmt3(r?.rhoDev)} → {fmt3(r?.rhoOos)}</td>;
            })}
          </tr>
        ))}
      </tbody>
    </table>
  );
}

function BacktestSummary({ result }: { result: Record<string, unknown> }) {
  type Agg = { symbolsTested?: number; totalTrades?: number; winRatePct?: number | null;
    avgReturnPct?: number | null; avgR?: number | null;
    equalWeightReturnPct?: number | null; avgBuyHoldReturnPct?: number | null;
    profitFactor?: number | null } | null;
  const agg = result.aggregate as Agg;
  const is = result.inSample as Agg;
  const oos = result.outOfSample as Agg;
  const row = (label: string, a: Agg) => a && (
    <tr key={label}>
      <td>{label}</td>
      <td className="num">{a.totalTrades ?? '—'}</td>
      <td className="num">{fmt(a.winRatePct)}%</td>
      <td className="num">{fmt(a.avgReturnPct)}%</td>
      <td className="num">{fmt(a.avgR)}</td>
      <td className="num">{fmt(a.profitFactor)}</td>
      <td className="num">{fmt(a.equalWeightReturnPct)}%</td>
      <td className="num">{fmt(a.avgBuyHoldReturnPct)}%</td>
    </tr>
  );
  return (
    <>
      <table>
        <thead>
          <tr><th>Segment</th><th>Trades</th><th>Win</th><th>Avg ret</th>
            <th>Avg R</th><th>PF</th><th>EqWt ret</th><th>BuyHold</th></tr>
        </thead>
        <tbody>
          {row('All', agg)}
          {row('In-sample', is)}
          {row('Out-of-sample', oos)}
        </tbody>
      </table>
      <p className="small muted">
        {(result.symbolsWithResults as number) ?? 0} symbols with results ·
        {' '}{Object.keys((result.failedSymbols as Record<string, string>) ?? {}).length} failed ·
        {' '}{Object.keys((result.skippedSymbols as Record<string, string>) ?? {}).length} skipped
      </p>
      {((result.notes as string[]) ?? []).map((n, i) => <p key={i} className="small muted">• {n}</p>)}
    </>
  );
}
