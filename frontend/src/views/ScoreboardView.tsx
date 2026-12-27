import { useEffect, useState } from 'react';
import { api, type Candidate, type HorizonStats, type Scoreboard, type ScanRun } from '../api';
import PickReportView from './PickReportView';

const MINUS = '\u2212';
/** Signed number with a real minus sign, so negatives read clearly. */
const signed = (v: number, digits = 1) => (v < 0 ? MINUS : '+') + Math.abs(v).toFixed(digits);
const pct = (v: number | null) => (v == null ? 'too few' : `${signed(v)}%`);
const HEADLINE_HORIZON = 20;
/** Always on the page, whatever the server sends. */
const LIMITS = [
  'Results are before trading costs: entry at the next session\'s open, exit at the close.',
  'Past results do not predict future ones.',
  'Splitting results into many groups will show some groups that did well by luck.',
  'Radar scans used to cover only stocks priced $20 to $50. Since December 2026 they cover every price, so ' +
    'picks from before and after the change come from different groups of stocks. Each pick shows its scan date.',
];
const isStandardLimit = (n: string) => /trading costs|predict future|by luck/i.test(n);

/** One plain sentence answering: do Radar picks beat holding the benchmark? */
function headline(b: Scoreboard): string {
  const qualifiedPicks = b.picks.filter((p) => p.qualified).length;
  if (qualifiedPicks === 0) {
    return 'No LIVE Radar picks to score yet. Results appear once LIVE scans have picked stocks.';
  }
  const s = b.allPicks.find((x) => x.horizon === HEADLINE_HORIZON) ?? b.allPicks[0];
  const days = `${s.horizon} days`;
  if (s.avgExcessPct == null) {
    return `Too early to tell: ${s.scored} of the ${b.minSample} picks needed have finished ${days}.`;
  }
  const range = s.excessCi95LoPct != null && s.excessCi95HiPct != null
    ? ` (95% range ${signed(s.excessCi95LoPct)} to ${signed(s.excessCi95HiPct)})` : '';
  const x = Math.abs(s.avgExcessPct).toFixed(1);
  if (s.verdict.startsWith('PROMISING')) {
    return `Over ${days}, picks beat ${b.benchmark} by ${x} points on average${range}.`;
  }
  if (s.verdict === 'UNDERPERFORMED_BASELINE') {
    return `Over ${days}, picks trailed ${b.benchmark} by ${x} points on average${range}.`;
  }
  return `Over ${days}, there is no clear difference between picks and ${b.benchmark}: `
    + `${signed(s.avgExcessPct)} points on average${range}.`;
}

function Bar({ label, value, scale }: { label: string; value: number | null; scale: number }) {
  const width = value == null || scale === 0 ? 0 : Math.min(50, (Math.abs(value) / scale) * 50);
  return (
    <div className="board-bar">
      <span className="board-bar-label">{label}: {pct(value)}</span>
      <span className="board-bar-track" aria-hidden="true">
        <span className={`board-bar-fill ${value != null && value < 0 ? 'neg' : 'pos'}`}
          style={value != null && value < 0 ? { right: '50%', width: `${width}%` } : { left: '50%', width: `${width}%` }} />
      </span>
    </div>
  );
}

function Horizon({ picks, notQualified, benchmark }: {
  picks: HorizonStats; notQualified: HorizonStats | undefined; benchmark: string;
}) {
  const values = [picks.avgReturnPct, picks.avgBenchmarkReturnPct, notQualified?.avgReturnPct ?? null];
  const scale = Math.max(0, ...values.map((v) => (v == null ? 0 : Math.abs(v))));
  return (
    <section className="panel" aria-label={`${picks.horizon}-day results`}>
      <h3>{picks.horizon} days</h3>
      <Bar label="Picks" value={picks.avgReturnPct} scale={scale} />
      <Bar label={benchmark} value={picks.avgBenchmarkReturnPct} scale={scale} />
      <Bar label="Did not qualify" value={notQualified?.avgReturnPct ?? null} scale={scale} />
      <p className="small muted">
        {picks.scored} scored · {picks.pending} pending · {picks.missing} missing
        {picks.repeats > 0 ? ` · ${picks.repeats} repeats skipped` : ''}
      </p>
      {picks.avgExcessPct != null && (
        <p className="small">
          Ahead of {benchmark} by {signed(picks.avgExcessPct)} points
          {picks.excessCi95LoPct != null && picks.excessCi95HiPct != null
            && ` (95% range ${signed(picks.excessCi95LoPct)} to ${signed(picks.excessCi95HiPct)})`}
          {picks.pctBeatBenchmark != null && `; ${picks.pctBeatBenchmark.toFixed(0)}% of picks beat ${benchmark}`}.
          {picks.medianReturnPct != null && ` Median return ${pct(picks.medianReturnPct)}.`}
        </p>
      )}
    </section>
  );
}

export default function ScoreboardView() {
  const [board, setBoard] = useState<Scoreboard | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [horizon, setHorizon] = useState(HEADLINE_HORIZON);
  const [report, setReport] = useState<{ run: ScanRun; candidates: Candidate[]; focus: string } | null>(null);
  const [reportError, setReportError] = useState<string | null>(null);

  useEffect(() => {
    api.scoreboard().then(setBoard).catch((e: Error) => setError(e.message));
  }, []);

  const openReport = (runId: number, ticker: string) => {
    setReportError(null);
    Promise.all([api.scan(runId), api.scanCandidates(runId)])
      .then(([run, candidates]) => setReport({ run, candidates, focus: ticker }))
      .catch((e: Error) => setReportError(`Could not open the Pick Report: ${e.message}`));
  };

  if (error) return <p className="error">Failed to load the scoreboard: {error}</p>;
  if (!board) return <p className="spinner">Loading…</p>;
  if (report) {
    return <PickReportView run={report.run} regime={null} candidates={report.candidates} focus={report.focus}
      onClose={() => setReport(null)} />;
  }

  const rows = board.picks.filter((p) => p.qualified);
  const i = board.horizons.indexOf(horizon);
  return (
    <>
      <div className="panel">
        <h2>{headline(board)}</h2>
        <p className="small muted">
          Radar picks from LIVE scans, compared with {board.benchmark} over the same dates
          {board.dataThrough ? `. Prices through ${board.dataThrough}.` : '.'}
        </p>
      </div>

      <div className="grid grid-3">
        {board.allPicks.map((s) => (
          <Horizon key={s.horizon} picks={s} benchmark={board.benchmark}
            notQualified={board.didNotQualify.find((d) => d.horizon === s.horizon)} />
        ))}
      </div>

      <div className="panel">
        <h3>Limits</h3>
        <ul className="evidence">
          {[...LIMITS, ...board.notes.filter((n) => !isStandardLimit(n))].map((n) => <li key={n}>• {n}</li>)}
        </ul>
      </div>

      <div className="panel">
        <div className="section-row">
          <h3>Picks ({rows.length})</h3>
          <div role="group" aria-label="Horizon">
            {board.horizons.map((h) => (
              <button key={h} className={h === horizon ? 'tab active' : 'tab'} aria-pressed={h === horizon}
                onClick={() => setHorizon(h)}>{h} days</button>
            ))}
          </div>
        </div>
        {reportError && <p className="error">{reportError}</p>}
        {rows.length === 0 ? <p className="muted small">No picks yet.</p> : (
          <div className="table-scroll">
            <table>
              <thead>
                <tr>
                  <th>Scan date</th><th>Ticker</th><th>State</th><th className="num">Entry</th>
                  <th className="num">Return</th><th className="num">{board.benchmark}</th>
                  <th className="num">Difference (points)</th><th>Report</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((p) => {
                  const o = p.outcomes[i];
                  const scored = o?.status === 'SCORED';
                  return (
                    <tr key={`${p.scanRunId}-${p.ticker}`}>
                      <td>{p.asOf}</td>
                      <td><strong>{p.ticker}</strong></td>
                      <td><span className={`badge ${p.state}`}>{p.state.replace(/_/g, ' ')}</span></td>
                      <td className="num">{scored && o.entryPrice != null ? o.entryPrice.toFixed(2) : ''}</td>
                      <td className="num">{scored && o.returnPct != null ? pct(o.returnPct) : (o?.status ?? '').toLowerCase()}</td>
                      <td className="num">{scored && o.benchmarkReturnPct != null ? pct(o.benchmarkReturnPct) : ''}</td>
                      <td className="num">{scored && o.excessPct != null ? signed(o.excessPct) : ''}</td>
                      <td>{p.hasReport && (
                        <button className="ghost" onClick={() => openReport(p.scanRunId, p.ticker)}>Report</button>
                      )}</td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
      </div>
    </>
  );
}
