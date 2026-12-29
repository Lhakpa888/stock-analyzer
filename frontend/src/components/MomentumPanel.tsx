import { useState } from 'react';
import './MomentumPanel.css';
import { api, type MomentumMetrics, type MomentumResult, type MomentumTop, type MomentumVersion } from '../api';

const MINUS = '\u2212';
const signed = (v: number, d = 1) => (v < 0 ? MINUS : '+') + Math.abs(v).toFixed(d);
const pct = (v: number | null | undefined, d = 1) => (v == null ? '—' : `${signed(v, d)}%`);
const plain = (v: number | null | undefined, d = 1, suffix = '') => (v == null ? '—' : `${v.toFixed(d)}${suffix}`);
const MIN_MONTHS = 30;
const DASHES = ['', '6 4', '2 3', '10 3 2 3', '1 4'];

/** One sentence, from the out-of-sample result after costs: momentum with the filter vs the benchmark. */
function verdict({ report: r }: MomentumResult): string {
  if (r.versions.length === 0) {
    return 'Not enough price history to test yet.';
  }
  if (r.oosAvgMonthlyExcessPct == null || r.verdict === 'TOO_EARLY_TO_TELL') {
    return `Too early to tell: the out-of-sample test has ${r.outOfSampleMonths} months after costs; `
      + `${MIN_MONTHS} are needed.`;
  }
  const x = r.oosAvgMonthlyExcessPct;
  const range = r.oosExcessCi95LoPct != null && r.oosExcessCi95HiPct != null
    ? ` (95% range ${signed(r.oosExcessCi95LoPct, 2)} to ${signed(r.oosExcessCi95HiPct, 2)})` : '';
  const lead = 'Out of sample and after costs, momentum with the market filter';
  if (r.verdict.startsWith('PROMISING')) {
    return `${lead} beat ${r.benchmark} by ${Math.abs(x).toFixed(2)} points a month on average${range}.`;
  }
  if (r.verdict === 'UNDERPERFORMED_BASELINE') {
    return `${lead} trailed ${r.benchmark} by ${Math.abs(x).toFixed(2)} points a month on average${range}.`;
  }
  return `${lead} did not clearly beat ${r.benchmark}: ${signed(x, 2)} points a month on average${range}.`;
}

/** Growth of 100 for every version on one chart; lines differ by dash pattern as well as color. */
export function GrowthChart({ versions, oosFrom }: { versions: MomentumVersion[]; oosFrom: string | null }) {
  const W = 640, H = 220, P = 30;
  const dates = versions[0].curve.map((p) => p.date);
  const values = versions.flatMap((v) => v.curve.map((p) => p.value));
  const lo = Math.min(...values), hi = Math.max(...values);
  const x = (i: number) => P + (i / Math.max(1, dates.length - 1)) * (W - 2 * P);
  const y = (v: number) => H - P - ((v - lo) / Math.max(1e-9, hi - lo)) * (H - 2 * P);
  const oosIdx = oosFrom ? dates.indexOf(oosFrom) : -1;
  const summary = versions.map((v) => `${v.name} ends at ${v.curve[v.curve.length - 1].value.toFixed(0)}`).join('; ');
  return (
    <figure className="momentum-chart">
      <svg viewBox={`0 0 ${W} ${H}`} role="img" aria-label={`Growth of 100, ${dates[0]} to ${dates[dates.length - 1]}: ${summary}`}>
        {oosIdx > 0 && (
          <g>
            <line x1={x(oosIdx)} x2={x(oosIdx)} y1={P / 2} y2={H - P} className="oos-line" />
            <text x={x(oosIdx) + 4} y={P / 2 + 10} className="chart-label">out of sample →</text>
          </g>
        )}
        {versions.map((v, k) => (
          <polyline key={v.name} className={`line-${k}`} fill="none" strokeWidth={2}
            strokeDasharray={DASHES[k % DASHES.length]}
            points={v.curve.map((p, i) => `${x(i)},${y(p.value)}`).join(' ')} />
        ))}
        <text x={P} y={H - 8} className="chart-label">{dates[0]}</text>
        <text x={W - P} y={H - 8} textAnchor="end" className="chart-label">{dates[dates.length - 1]}</text>
      </svg>
      <figcaption className="small">
        {versions.map((v, k) => (
          <span key={v.name} className="legend-item">
            <svg width="28" height="8" aria-hidden="true"><line x1="0" x2="28" y1="4" y2="4" className={`line-${k}`}
              strokeWidth={2} strokeDasharray={DASHES[k % DASHES.length]} /></svg>
            {v.name}: {v.curve[v.curve.length - 1].value.toFixed(0)}
          </span>
        ))}
      </figcaption>
    </figure>
  );
}

const ROWS: [string, (m: MomentumMetrics) => string][] = [
  ['Yearly return', (m) => pct(m.yearlyReturnPct)],
  ['Worst drop', (m) => pct(m.worstDropPct)],
  ['Volatility', (m) => plain(m.volatilityPct, 1, '%')],
  ['Sharpe ratio', (m) => plain(m.sharpe, 2)],
  ['Monthly turnover', (m) => plain(m.avgMonthlyTurnoverPct, 0, '%')],
  ['Total costs', (m) => plain(m.totalCostsPct, 1, '%')],
  ['Months ahead of SPY', (m) => plain(m.pctMonthsAheadOfBenchmark, 0, '%')],
  ['Time in cash', (m) => plain(m.pctTimeInCash, 0, '%')],
];

function Segment({ title, versions, pick }: {
  title: string; versions: MomentumVersion[]; pick: (v: MomentumVersion) => MomentumMetrics;
}) {
  return (
    <div className="momentum-scroll">
      <table aria-label={title}>
        <caption className="small">{title}</caption>
        <thead><tr><th />{versions.map((v) => <th key={v.name} className="num">{v.name}</th>)}</tr></thead>
        <tbody>
          {ROWS.map(([label, f]) => (
            <tr key={label}><td>{label}</td>{versions.map((v) => <td key={v.name} className="num">{f(pick(v))}</td>)}</tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

/** Monthly momentum test: four versions side by side, in-sample and out-of-sample apart, and today's top 20. */
export default function MomentumPanel({ onAnalyze }: { onAnalyze?: (ticker: string) => void }) {
  const [result, setResult] = useState<MomentumResult | null>(null);
  const [top, setTop] = useState<MomentumTop | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const run = async () => {
    setBusy(true); setError(null);
    try {
      const [r, t] = await Promise.all([api.momentumBacktest(), api.momentumTop()]);
      setResult(r); setTop(t);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  };

  const r = result?.report;
  const survivor = r?.notes.find((n) => n.startsWith('Survivor limit'));
  return (
    <div className="panel">
      <div className="section-row">
        <h2>Monthly momentum</h2>
        <button className="action" onClick={run} disabled={busy}>
          {busy ? 'Running…' : 'Run monthly momentum test'}
        </button>
      </div>
      <p className="small muted">
        Each month, hold the 20 strongest stocks by their 12-month return skipping the latest month; cash when SPY is
        below its 200-day average. Fixed rules, after 5 bps cost and 5 bps slippage. A clear "no" is a useful answer.
      </p>
      {error && <p className="error">Momentum test failed: {error}</p>}
      {result && r && (
        <>
          <h3>{verdict(result)}</h3>
          {survivor && <p className="momentum-note" role="note">{survivor}</p>}
          {r.versions.length === 0 ? (
            <ul className="evidence">
              {[...r.notes.filter((n) => n !== survivor), ...result.history.notes].map((n) => <li key={n}>• {n}</li>)}
            </ul>
          ) : (
            <>
              <GrowthChart versions={r.versions} oosFrom={r.outOfSampleFrom} />
              <div className="grid grid-2">
                <Segment title={`In-sample results (${r.inSampleMonths} months)`} versions={r.versions}
                  pick={(v) => v.inSample} />
                <Segment title={`Out-of-sample results (${r.outOfSampleMonths} months${r.outOfSampleFrom ? `, from ${r.outOfSampleFrom}` : ''})`}
                  versions={r.versions} pick={(v) => v.outOfSample} />
              </div>
              {r.stoppedTrading.length > 0 && (
                <p className="small">
                  {r.stoppedTrading.length} holding(s) stopped trading and were sold at their last price: {' '}
                  {[...new Set(r.stoppedTrading.map((s) => s.symbol))].join(', ')}.
                </p>
              )}
              <ul className="evidence">
                {[...r.notes.filter((n) => n !== survivor), ...result.history.notes].map((n) => <li key={n}>• {n}</li>)}
              </ul>
            </>
          )}
          {top && top.top.length > 0 && (
            <div className="momentum-scroll">
              <table aria-label={`Today's top 20 by momentum, ${top.date ?? ''}`}>
                <caption className="small">
                  Today's top 20 by momentum ({top.date}). SPY is {top.belowFilter ? 'below' : 'above'} its 200-day
                  average, so the filtered version would {top.belowFilter ? 'hold cash' : 'hold these'}. This is a
                  ranking for research, not a suggestion to buy.
                </caption>
                <thead><tr><th className="num">Rank</th><th>Stock</th><th className="num">12-1 month return</th></tr></thead>
                <tbody>
                  {top.top.map((t) => (
                    <tr key={t.symbol}>
                      <td className="num">{t.rank}</td>
                      <td>{onAnalyze
                        ? <button className="ghost" onClick={() => onAnalyze(t.symbol)}>{t.symbol}</button>
                        : <strong>{t.symbol}</strong>}</td>
                      <td className="num">{pct(t.momentumPct)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </>
      )}
    </div>
  );
}
