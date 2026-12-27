import { useEffect, useMemo, useState } from 'react';
import { api, type Candidate, type ComponentScore, type MarketRegime, type PickReport, type ScanRun } from '../api';
import CandleChart, { type SavedChart } from '../components/CandleChart';
import { fmt, label, money, pct, relativeSeries, splitPicks, whatCouldGoWrong, whyPicked } from './pickReport';

type Loaded = { status: 'loading' } | { status: 'ok'; data: PickReport } | { status: 'missing'; message: string }
  | { status: 'error'; message: string };

function Sparkline({ closes, label: name }: { closes: number[]; label: string }) {
  if (closes.length < 2) return <span className="muted small">No price line</span>;
  const lo = Math.min(...closes);
  const hi = Math.max(...closes);
  const pts = closes.map((c, i) => `${(i / (closes.length - 1)) * 100},${hi === lo ? 15 : 28 - ((c - lo) / (hi - lo)) * 26}`).join(' ');
  const up = closes[closes.length - 1] >= closes[0];
  return (
    <svg className="sparkline" viewBox="0 0 100 30" preserveAspectRatio="none" role="img"
      aria-label={`${name} price over the last ${closes.length} sessions, ${up ? 'up' : 'down'} ${pct(((closes[closes.length - 1] / closes[0]) - 1) * 100)}`}>
      <polyline points={pts} fill="none" stroke={up ? 'var(--pass)' : 'var(--fail)'} strokeWidth="1.5" vectorEffect="non-scaling-stroke" />
    </svg>
  );
}

function ScoreCompare({ picks }: { picks: Candidate[] }) {
  return (
    <div className="panel avoid-break">
      <h3>Scores, ranked</h3>
      <p className="small muted">
        CAN SLIM and technical scores out of 100 for each pick, highest CAN SLIM first.
        {picks.length > 0 && ` Highest: ${picks[0].ticker} at ${picks[0].canSlimScore.toFixed(0)} CAN SLIM.`}
      </p>
      <div className="hbars">
        {[...picks].sort((a, b) => b.canSlimScore - a.canSlimScore).map((c) => (
          <div key={c.ticker} className="hbar-row">
            <span className="hbar-name">{c.ticker}</span>
            <div className="hbar-pair">
              <div className="hbar"><div className="hbar-fill canslim" style={{ width: `${Math.max(0, Math.min(100, c.canSlimScore))}%` }} />
                <span className="hbar-val">CAN SLIM {c.canSlimScore.toFixed(0)}</span></div>
              <div className="hbar"><div className="hbar-fill tech" style={{ width: `${Math.max(0, Math.min(100, c.technicalScore))}%` }} />
                <span className="hbar-val">Technical {c.technicalScore.toFixed(0)}</span></div>
            </div>
          </div>
        ))}
      </div>
    </div>
  );
}

function PriceFacts({ p }: { p: PickReport }) {
  const s = p.report.tradeSetup;
  const t = p.report.technical;
  const last = t?.lastClose ?? s?.currentPrice ?? null;
  const best = s?.scenarios?.length ? Math.max(...s.scenarios.map((x) => x.riskReward)) : null;
  const range = last != null && t?.high52w != null && t?.low52w != null && t.high52w > t.low52w
    ? ((last - t.low52w) / (t.high52w - t.low52w)) * 100 : null;
  return (
    <div className="panel avoid-break">
      <h3>Price facts</h3>
      <table>
        <tbody>
          <tr><td>Last price</td><td className="num">{fmt(last)}</td></tr>
          <tr><td>Entry</td><td className="num">{fmt(s?.entry)}</td></tr>
          <tr><td>Stop</td><td className="num">{fmt(s?.stop)}</td></tr>
          <tr><td>Risk per share</td><td className="num">{fmt(s?.riskPerShare)}{s?.riskPct != null ? ` (${fmt(s.riskPct, 1)}%)` : ''}</td></tr>
          {(s?.scenarios ?? []).map((x) => (
            <tr key={x.label}><td>Target {x.label}</td><td className="num">{fmt(x.target)} · R:R {fmt(x.riskReward, 1)}</td></tr>
          ))}
          <tr><td>Best reward-to-risk</td><td className="num">{fmt(best, 1)}</td></tr>
          <tr>
            <td>52-week range</td>
            <td className="num">
              {range == null ? '—' : (
                <span aria-label={`${range.toFixed(0)}% of the way from the 52-week low to the high`}>
                  {fmt(t.low52w)} <span className="bar-track"><span className="bar-fill" style={{ display: 'block', width: `${range}%`, background: 'var(--accent)' }} /></span>
                  {fmt(t.high52w)} · {range.toFixed(0)}% of range
                </span>
              )}
            </td>
          </tr>
        </tbody>
      </table>
    </div>
  );
}

function VsMarket({ p }: { p: PickReport }) {
  const rows = relativeSeries(p);
  if (!p.benchmarkSymbol || rows.length < 2) {
    return <div className="panel avoid-break"><h3>Compared with the market</h3><p className="muted small">No benchmark data was saved with this pick.</p></div>;
  }
  const vals = rows.flatMap((r) => [r.stock, r.bench]);
  const lo = Math.min(...vals);
  const hi = Math.max(...vals);
  const y = (v: number) => 95 - ((v - lo) / (hi - lo || 1)) * 90;
  const line = (k: 'stock' | 'bench') => rows.map((r, i) => `${(i / (rows.length - 1)) * 100},${y(r[k])}`).join(' ');
  const last = rows[rows.length - 1];
  const summary = `Both start at 100 on ${rows[0].date}. By ${last.date} ${p.ticker} is at ${last.stock.toFixed(1)} and ${p.benchmarkSymbol} at ${last.bench.toFixed(1)}.`;
  return (
    <div className="panel avoid-break">
      <h3>Compared with the market</h3>
      <p className="small muted">{summary}</p>
      <svg className="linechart" viewBox="0 0 100 100" preserveAspectRatio="none" role="img" aria-label={summary}>
        <line x1="0" x2="100" y1={y(100)} y2={y(100)} className="baseline" vectorEffect="non-scaling-stroke" />
        <polyline points={line('bench')} fill="none" stroke="var(--muted)" strokeWidth="1.5" strokeDasharray="4 3" vectorEffect="non-scaling-stroke" />
        <polyline points={line('stock')} fill="none" stroke="var(--accent)" strokeWidth="2" vectorEffect="non-scaling-stroke" />
      </svg>
      <p className="small legend"><span className="key solid" /> {p.ticker} (solid) <span className="key dashed" /> {p.benchmarkSymbol} (dashed)</p>
    </div>
  );
}

function ScoreBreakdown({ components }: { components: ComponentScore[] }) {
  return (
    <div className="panel avoid-break">
      <h3>CAN SLIM score breakdown</h3>
      <p className="small muted">Points for each letter out of its maximum. "No data" means the score could not be measured, which is not the same as a low score.</p>
      <table>
        <tbody>
          {components.map((c) => {
            const noData = c.status === 'INSUFFICIENT_DATA';
            return (
              <tr key={c.key}>
                <td><strong>{c.key}</strong> <span className="muted small">{c.name}</span></td>
                <td style={{ width: '45%' }}>
                  {noData ? <span className="nodata">No data</span> : (
                    <span className="bar-track wide"><span className="bar-fill" style={{
                      display: 'block', width: `${c.maxPoints ? (c.points / c.maxPoints) * 100 : 0}%`,
                      background: c.status === 'PASS' ? 'var(--pass)' : c.status === 'FAIL' ? 'var(--fail)' : 'var(--partial)',
                    }} /></span>
                  )}
                </td>
                <td className="num">{noData ? '—' : `${c.points.toFixed(0)} / ${c.maxPoints.toFixed(0)}`}</td>
                <td><span className={`badge ${noData ? 'na' : c.status === 'PASS' ? 'pass' : c.status === 'FAIL' ? 'fail' : 'partial'}`}>{noData ? 'NO DATA' : label(c.status)}</span></td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

function QuarterBars({ title, values, dates, format }:
  { title: string; values: (number | null)[]; dates: string[]; format: (n: number) => string }) {
  const known = values.filter((v): v is number => v != null);
  if (known.length === 0) return <p className="muted small">{title}: no figures on file at the scan date.</p>;
  const max = Math.max(0, ...known);
  const min = Math.min(0, ...known);
  const span = max - min || 1;
  const zero = (max / span) * 100;
  const losses = known.filter((v) => v < 0).length;
  const summary = `${title} for ${values.length} quarters, from ${dates[0]} to ${dates[dates.length - 1]}: latest ${values[values.length - 1] == null ? 'not on file' : format(values[values.length - 1] as number)}${losses ? `, ${losses} quarter${losses > 1 ? 's' : ''} with a loss` : ''}.`;
  return (
    <div className="avoid-break">
      <p className="small"><strong>{title}</strong> <span className="muted">{summary}</span></p>
      <div className="qbars" role="img" aria-label={summary}>
        {values.map((v, i) => (
          <div key={dates[i]} className="qbar-col" title={`${dates[i]}: ${v == null ? 'n/a' : format(v)}`}>
            <div className="qbar-area">
              {v == null ? <span className="qbar-na">n/a</span> : (
                <div className={`qbar ${v < 0 ? 'neg' : 'pos'}`} style={v < 0
                  ? { top: `${zero}%`, height: `${(-v / span) * 100}%` }
                  : { bottom: `${100 - zero}%`, height: `${(v / span) * 100}%` }} />
              )}
              <div className="qbar-zero" style={{ top: `${zero}%` }} />
            </div>
            <span className="qbar-val">{v == null ? 'n/a' : format(v)}{v != null && v < 0 ? ' (loss)' : ''}</span>
            <span className="qbar-date">{dates[i].slice(0, 7)}</span>
          </div>
        ))}
      </div>
    </div>
  );
}

function Growth({ p }: { p: PickReport }) {
  const q = p.quarters;
  return (
    <div className="panel avoid-break">
      <h3>Growth</h3>
      {q.length === 0 ? <p className="muted small">No quarterly EPS or revenue was on file at the scan date.</p> : (
        <div className="grid grid-2">
          <QuarterBars title="Quarterly EPS" values={q.map((x) => x.eps)} dates={q.map((x) => x.periodEnd)} format={(n) => n.toFixed(2)} />
          <QuarterBars title="Quarterly revenue" values={q.map((x) => x.revenue)} dates={q.map((x) => x.periodEnd)} format={money} />
        </div>
      )}
    </div>
  );
}

function PickSection({ candidate, loaded }: { candidate: Candidate; loaded: Loaded | undefined }) {
  const head = (
    <h2>
      {candidate.ticker} — {candidate.companyName}{' '}
      <span className={`badge ${candidate.state}`}>{label(candidate.state)}</span>
    </h2>
  );
  if (!loaded || loaded.status === 'loading') {
    return <section id={`pick-${candidate.ticker}`} className="panel pick-section">{head}<p className="spinner">Loading report…</p></section>;
  }
  if (loaded.status !== 'ok') {
    return (
      <section id={`pick-${candidate.ticker}`} className="panel pick-section">
        {head}
        <p className={loaded.status === 'error' ? 'error' : 'muted small'}>
          {loaded.status === 'error' ? `Could not load this report: ${loaded.message}` : loaded.message}
        </p>
      </section>
    );
  }
  const p = loaded.data;
  const r = p.report;
  const s = r.tradeSetup;
  const lines: SavedChart['priceLines'] = [];
  if (s?.entry != null) lines.push({ price: s.entry, title: 'Entry', color: '#58a6ff' });
  if (s?.stop != null) lines.push({ price: s.stop, title: 'Stop', color: '#f85149' });
  (s?.scenarios ?? []).slice(0, 3).forEach((x) => lines.push({ price: x.target, title: `Target ${x.label}`, color: '#3fb950' }));
  const saved: SavedChart = { candles: p.bars, sma: { short: p.smaShort, mid: p.smaMid, long: p.smaLong }, priceLines: lines };
  const chartSummary = p.bars.length
    ? `${p.bars.length} daily bars from ${p.bars[0].date} to ${p.bars[p.bars.length - 1].date}, with the ${p.maShortPeriod}, ${p.maMidPeriod} and ${p.maLongPeriod}-day averages`
      + `${s?.entry != null ? `, entry ${fmt(s.entry)}` : ''}${s?.stop != null ? `, stop ${fmt(s.stop)}` : ''}.`
    : 'No price bars were saved with this pick.';
  const reasons = whyPicked(r, candidate);
  const risks = whatCouldGoWrong(r);
  return (
    <section id={`pick-${candidate.ticker}`} className="panel pick-section">
      {head}
      <p className="small muted">Data as of {r.asOf} · scored on scan date {p.scanDate}{r.synthetic ? ' · DEMO data (synthetic prices)' : ''}</p>
      <div className="avoid-break">
        <CandleChart ticker={candidate.ticker} saved={saved} title="Price chart" summary={chartSummary} />
      </div>
      <div className="grid grid-2">
        <PriceFacts p={p} />
        <VsMarket p={p} />
      </div>
      <div className="grid grid-2 avoid-break">
        <div className="panel">
          <h3>Why it was picked</h3>
          {reasons.length === 0 ? <p className="muted small">The saved data lists no passing evidence.</p> : (
            <ul className="reasons">{reasons.map((x) => <li key={x}>{x}</li>)}</ul>
          )}
        </div>
        <div className="panel">
          <h3>What could go wrong</h3>
          {risks.length === 0 ? <p className="muted small">No risk flags were recorded.</p> : (
            <ul className="reasons risks">{risks.map((x) => <li key={x}>{x}</li>)}</ul>
          )}
          {r.unavailableMetrics.length > 0 && (
            <>
              <p className="small"><strong>Missing data</strong></p>
              <ul className="evidence">{r.unavailableMetrics.map((m) => <li key={m}>• {m}</li>)}</ul>
            </>
          )}
          {(r.noSourceMetrics ?? []).length > 0 && (
            <>
              <p className="small"><strong>No source in this app</strong></p>
              <ul className="evidence">{r.noSourceMetrics!.map((m) => <li key={m}>• {m}</li>)}</ul>
            </>
          )}
        </div>
      </div>
      <ScoreBreakdown components={r.canSlim.components} />
      <Growth p={p} />
    </section>
  );
}

export default function PickReportView({ run, regime, candidates, onClose, focus }: {
  run: ScanRun; regime: MarketRegime | null; candidates: Candidate[]; onClose: () => void; focus?: string | null;
}) {
  const { picks, others } = useMemo(() => splitPicks(candidates), [candidates]);
  const [loaded, setLoaded] = useState<Record<string, Loaded>>({});

  // Radar re-polls every 15s with fresh arrays; refetch only when the scan or its picks change.
  const tickers = picks.map((c) => c.ticker).join(',');
  useEffect(() => {
    if (run.id == null || !tickers) return;
    let live = true;
    const id = run.id;
    tickers.split(',').forEach((ticker) => {
      const c = { ticker };
      api.pickReport(id, c.ticker)
        .then((res) => res.status === 'ok' ? { status: 'ok' as const, data: res.data } : { status: 'missing' as const, message: res.message })
        .catch((e: unknown) => ({ status: 'error' as const, message: e instanceof Error ? e.message : String(e) }))
        .then((v) => { if (live) setLoaded((m) => ({ ...m, [c.ticker]: v })); });
    });
    return () => { live = false; };
  }, [run.id, tickers]);

  useEffect(() => {
    if (focus) document.getElementById(`pick-${focus}`)?.scrollIntoView?.({ behavior: 'smooth' });
  }, [focus, loaded]);

  const reports = Object.values(loaded).flatMap((l) => (l.status === 'ok' ? [l.data] : []));
  const demo = run.dataMode === 'DEMO' || reports.some((p) => p.report.synthetic);
  const dataDate = reports.map((p) => p.report.asOf).sort().at(-1);
  const disclaimer = reports[0]?.report.disclaimer
    ?? 'Research classification only — not investment advice and not a recommendation to buy or sell.';
  const jump = (t: string) => document.getElementById(`pick-${t}`)?.scrollIntoView?.({ behavior: 'smooth' });

  return (
    <div className="pick-report">
      <div className="section-row no-print">
        <button className="ghost" onClick={onClose}>← Back to Radar</button>
        <button className="action" onClick={() => window.print()}>Print / Save as PDF</button>
      </div>
      <div className="panel">
        <h2>
          Pick Report · scan #{run.id}
          {demo && <span className="badge demo" style={{ marginLeft: 8 }}>DEMO DATA</span>}
        </h2>
        <div className="grid grid-4">
          <div className="stat"><div className="value">{run.startedAt?.slice(0, 10) ?? '—'}</div><div className="label">Scan date</div></div>
          <div className="stat"><div className="value">{regime?.regime ? label(regime.regime) : '—'}</div><div className="label">Market regime</div></div>
          <div className="stat"><div className="value">{run.analyzedCount}/{run.universeSize}</div><div className="label">Stocks scanned</div></div>
          <div className="stat"><div className="value">{picks.length}</div><div className="label">Picks</div></div>
        </div>
        <p className="small muted">
          {dataDate ? `Prices as of ${dataDate}. ` : ''}This report shows why each stock was picked by the scan and what could go wrong. It is not a recommendation to buy.
        </p>
      </div>

      {picks.length === 0 ? (
        <div className="panel"><p className="muted">No picks in this scan. Nothing reached Ready for review, Approaching entry or Watchlist.</p></div>
      ) : (
        <>
          <ScoreCompare picks={picks} />
          <div className="cards">
            {picks.map((c) => {
              const l = loaded[c.ticker];
              const closes = l?.status === 'ok' ? l.data.bars.slice(-60).map((b) => b.close) : [];
              return (
                <button key={c.ticker} className="card" onClick={() => jump(c.ticker)} aria-label={`Jump to ${c.ticker}`}>
                  <span className="card-head"><strong>{c.ticker}</strong> <span className={`badge ${c.state}`}>{label(c.state)}</span></span>
                  <span className="muted small card-name">{c.companyName}</span>
                  <span className="card-price">{fmt(c.lastPrice)}</span>
                  <Sparkline closes={closes} label={c.ticker} />
                </button>
              );
            })}
          </div>
          {picks.map((c) => <PickSection key={c.ticker} candidate={c} loaded={loaded[c.ticker]} />)}
        </>
      )}

      {others.length > 0 && (
        <div className="panel avoid-break">
          <h2>Did not qualify</h2>
          <p className="small muted">On the Radar, but not picks: their setup is invalidated or the data was insufficient.</p>
          <table>
            <tbody>
              {others.map((c) => (
                <tr key={c.ticker}>
                  <td><strong>{c.ticker}</strong> <span className="muted small">{c.companyName}</span></td>
                  <td><span className={`badge ${c.state}`}>{label(c.state)}</span></td>
                  <td className="small muted">{c.reasons[0] ?? ''}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      <p className="small muted report-disclaimer">{disclaimer}</p>
    </div>
  );
}
