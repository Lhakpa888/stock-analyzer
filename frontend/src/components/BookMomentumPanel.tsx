import { useState } from 'react';
import './MomentumPanel.css';
import { api, type BookCandidate, type BookComparison, type BookRanking, type BookResult, type BookVersion,
  type MomentumMetrics } from '../api';
import { GrowthChart } from './MomentumPanel';

const MINUS = '\u2212';
const signed = (v: number, d = 1) => (v < 0 ? MINUS : '+') + Math.abs(v).toFixed(d);
const pct = (v: number | null | undefined, d = 1) => (v == null ? '—' : `${signed(v, d)}%`);
const plain = (v: number | null | undefined, d = 1, suffix = '') => (v == null ? '—' : `${v.toFixed(d)}${suffix}`);
const MIN_MONTHS = 30;
const BOOK = 'Book momentum';
const PLAIN = 'Momentum without filter';
const NOT_SMOOTH = 'In the less smooth half';

const BEAT = (v: BookComparison) => v.verdict.startsWith('PROMISING');
const TRAIL = (v: BookComparison) => v.verdict === 'UNDERPERFORMED_BASELINE';

/** One sentence: does the book version beat plain momentum and the benchmark, out of sample, after costs? */
export function bookVerdict({ report: r }: BookResult): string {
  if (r.versions.length === 0) {
    return 'Not enough price history to test the book version yet.';
  }
  const spy = r.verdicts.find((v) => v.against === r.benchmark);
  const mom = r.verdicts.find((v) => v.against === PLAIN);
  if (!spy || !mom || spy.verdict === 'TOO_EARLY_TO_TELL' || mom.verdict === 'TOO_EARLY_TO_TELL') {
    return `Too early to tell: the out-of-sample test has ${r.outOfSampleMonths} months and `
      + `${spy?.oosRebalances ?? 0} rebalances after costs; ${MIN_MONTHS} months are needed.`;
  }
  const word = (v: BookComparison) => (BEAT(v) ? 'beat' : TRAIL(v) ? 'trailed' : 'did not clearly beat');
  const by = (v: BookComparison) => (v.oosAvgMonthlyExcessPct == null ? ''
    : ` (${signed(v.oosAvgMonthlyExcessPct, 2)} points a month)`);
  return `Out of sample and after costs, the book version ${word(mom)} plain momentum${by(mom)} and `
    + `${word(spy)} ${r.benchmark}${by(spy)}.`;
}

/** Smooth or Jumpy, from the book's own step: the smoother half of the momentum winners is kept. */
function smoothLabel(c: BookCandidate): string {
  return c.removedBy === NOT_SMOOTH ? 'Jumpy' : 'Smooth';
}

const ROWS: [string, (m: MomentumMetrics) => string][] = [
  ['Yearly return', (m) => pct(m.yearlyReturnPct)],
  ['Worst drop', (m) => pct(m.worstDropPct)],
  ['Volatility', (m) => plain(m.volatilityPct, 1, '%')],
  ['Sharpe ratio', (m) => plain(m.sharpe, 2)],
  ['Total costs', (m) => plain(m.totalCostsPct, 1, '%')],
  ['Months ahead of SPY', (m) => plain(m.pctMonthsAheadOfBenchmark, 0, '%')],
  ['Time in cash', (m) => plain(m.pctTimeInCash, 0, '%')],
];

function Segment({ title, versions, pick, rebalances }: {
  title: string; versions: BookVersion[]; pick: (v: BookVersion) => MomentumMetrics;
  rebalances: (v: BookVersion) => string;
}) {
  return (
    <div className="momentum-scroll">
      <table aria-label={title}>
        <caption className="small">{title}</caption>
        <thead><tr><th />{versions.map((v) => <th key={v.version.name} className="num">{v.version.name}</th>)}</tr></thead>
        <tbody>
          <tr><td>Rebalances</td>{versions.map((v) => <td key={v.version.name} className="num">{rebalances(v)}</td>)}</tr>
          {ROWS.map(([label, f]) => (
            <tr key={label}>
              <td>{label}</td>
              {versions.map((v) => <td key={v.version.name} className="num">{f(pick(v))}</td>)}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

/** Where this test differs from the book, stated plainly on the page. */
const DIFFERENCES = [
  'Smaller stock list: the 500 most-traded stocks, where the book starts from about 1,000 large ones.',
  'Fewer holdings: about 23 stocks, where the book holds about 50.',
  'Trading volume instead of company size: the app has no market values for past dates.',
  'Short history with no failed companies: stored prices go back a few years and leave out companies that '
    + 'stopped trading, which flatters the results.',
  'Two of the book\'s steps are left out: removing the weakest 5% on 6-month or 9-month momentum, and holding '
    + 'at most 20% in one industry.',
];

/**
 * Book momentum (Quantitative Momentum, Gray and Vogel): five versions on one chart, the out-of-sample verdict
 * against plain momentum and SPY, and today's momentum winners labeled by smoothness.
 */
export default function BookMomentumPanel({ onAnalyze }: { onAnalyze?: (ticker: string) => void }) {
  const [result, setResult] = useState<BookResult | null>(null);
  const [top, setTop] = useState<BookRanking | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const run = async () => {
    setBusy(true); setError(null);
    try {
      const [r, t] = await Promise.all([api.bookMomentumBacktest(), api.bookMomentumTop()]);
      setResult(r); setTop(t);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  };

  const r = result?.report;
  const oosBook = r?.verdicts[0]?.oosRebalances ?? 0;
  const notes = r ? r.notes.filter((n) => !n.startsWith('Differences from the book')
    && !n.startsWith('Versions tried')) : [];
  const winners = top ? [...top.held, ...top.removed.filter((c) => c.removedBy === NOT_SMOOTH)]
    .sort((a, b) => b.momentumPct - a.momentumPct || a.symbol.localeCompare(b.symbol)) : [];
  return (
    <div className="panel">
      <div className="section-row">
        <h2>Book momentum</h2>
        <button className="action" onClick={run} disabled={busy}>
          {busy ? 'Running…' : 'Run book momentum test'}
        </button>
      </div>
      <p className="small muted">
        The version in the book Quantitative Momentum: drop the highest-beta 10%, keep the top 10% by 12-month
        return skipping the latest month, then the smoother half of those. Rebalanced four times a year, after the
        last close of February, May, August and November. Fixed rules, after 5 bps cost and 5 bps slippage.
      </p>
      {error && <p className="error">Book momentum test failed: {error}</p>}
      {result && r && (
        <>
          <h3>{bookVerdict(result)}</h3>
          <p className="small">
            {r.versions.length > 0
              ? `${r.months} months from ${r.from} to ${r.to}, with ${r.rebalances} book rebalances. `
              : `${result.testableRebalances} book rebalances can be tested with the stored history. `}
            Versions tried on this data so far: {r.versionsTried}. The more versions are tested, the more likely one
            wins by luck.
          </p>
          {r.versions.length > 0 && (
            <>
              <GrowthChart versions={r.versions.map((v) => v.version)} oosFrom={r.outOfSampleFrom} />
              <div className="grid grid-2">
                <Segment title={`In-sample results (${r.inSampleMonths} months)`} versions={r.versions}
                  pick={(v) => v.version.inSample}
                  rebalances={(v) => (v.version.name.startsWith(BOOK) ? String(v.rebalances - oosBook)
                    : v.version.name === r.benchmark ? '1' : String(r.inSampleMonths))} />
                <Segment title={`Out-of-sample results (${r.outOfSampleMonths} months${r.outOfSampleFrom ? `, from ${r.outOfSampleFrom}` : ''})`}
                  versions={r.versions} pick={(v) => v.version.outOfSample}
                  rebalances={(v) => (v.version.name.startsWith(BOOK) ? String(oosBook)
                    : v.version.name === r.benchmark ? '0' : String(r.outOfSampleMonths))} />
              </div>
            </>
          )}
          <h3>Differences from the book</h3>
          <ul className="evidence">{DIFFERENCES.map((d) => <li key={d}>• {d}</li>)}</ul>
          <ul className="evidence">
            {[...notes, ...result.history.notes].map((n) => <li key={n}>• {n}</li>)}
          </ul>
          {top && winners.length > 0 && (
            <div className="momentum-scroll">
              <table aria-label={`Today's momentum winners, ${top.date ?? ''}`}>
                <caption className="small">
                  Today's momentum winners ({top.date}): {top.held.length} held, the smoother half. Smoothness is the
                  percent of down days minus the percent of up days; lower is smoother. This is a ranking for
                  research, not a suggestion to buy.
                </caption>
                <thead>
                  <tr>
                    <th>Stock</th><th className="num">12-1 month return</th><th>Smoothness</th>
                    <th className="num">Beta</th><th>Book version</th>
                  </tr>
                </thead>
                <tbody>
                  {winners.map((c) => (
                    <tr key={c.symbol}>
                      <td>{onAnalyze
                        ? <button className="ghost" onClick={() => onAnalyze(c.symbol)}>{c.symbol}</button>
                        : <strong>{c.symbol}</strong>}</td>
                      <td className="num">{pct(c.momentumPct)}</td>
                      <td>{smoothLabel(c)} ({c.smoothness == null ? '—' : signed(c.smoothness, 0)})</td>
                      <td className="num">{plain(c.beta, 2)}</td>
                      <td>{c.removedBy ? 'Not held' : 'Held'}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
          {top && winners.length === 0 && (
            <p className="small muted">No stock passes the book's steps on the latest stored day.</p>
          )}
        </>
      )}
    </div>
  );
}
