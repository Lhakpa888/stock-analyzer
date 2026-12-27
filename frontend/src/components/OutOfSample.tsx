import { formatDate, type ApiDate } from '../format';
import type { BacktestAggregate, BacktestWindow } from '../api';

/** Plain-words names for the held-out evidence labels (StatMethods.Evidence). */
const EVIDENCE: Record<string, string> = {
  PROMISING_OUT_OF_SAMPLE: 'Promising: held-out trades averaged above 0% with the whole range above 0',
  PROMISING_IN_SAMPLE_ONLY: 'Promising in-sample only',
  INCONCLUSIVE: 'Inconclusive: the range includes 0%',
  NO_DEMONSTRATED_EDGE: 'No demonstrated edge over cash',
  UNDERPERFORMED_BASELINE: 'Underperformed cash: the whole range is below 0%',
  INSUFFICIENT_SAMPLE: 'Too few held-out trades to judge (under 30)',
};

export interface OutOfSampleProps {
  all?: BacktestAggregate | null;
  inSample?: BacktestAggregate | null;
  outOfSample?: BacktestAggregate | null;
  cutoff?: ApiDate | null;
  purgedTrades?: number | null;
  oosCi95LoPct?: number | null;
  oosCi95HiPct?: number | null;
  oosEvidence?: string | null;
  windows?: BacktestWindow[] | null;
  windowSummary?: string | null;
}

function pct(v: number | null | undefined): string {
  return v == null ? '—' : `${v.toFixed(1)}%`;
}

function num(v: number | null | undefined): string {
  return v == null ? '—' : v.toFixed(2);
}

function Row({ label, a }: { label: string; a?: BacktestAggregate | null }) {
  if (!a) return null;
  return (
    <tr>
      <td>{label}</td>
      <td className="num">{a.totalTrades ?? '—'}</td>
      <td className="num">{pct(a.winRatePct)}</td>
      <td className="num">{pct(a.avgReturnPct)}</td>
      <td className="num">{num(a.avgR)}</td>
      <td className="num">{num(a.profitFactor)}</td>
      <td className="num">{pct(a.equalWeightReturnPct)}</td>
      <td className="num">{pct(a.avgBuyHoldReturnPct)}</td>
    </tr>
  );
}

const HEAD = (
  <tr><th>Segment</th><th className="num">Trades</th><th className="num">Win</th><th className="num">Avg ret</th>
    <th className="num">Avg R</th><th className="num">PF</th><th className="num">Strategy ret</th>
    <th className="num">Buy-hold</th></tr>
);

/** In-sample vs held-out rows, the held-out confidence range, and the walk-forward windows. */
export default function OutOfSample(p: OutOfSampleProps) {
  const windows = p.windows ?? [];
  return (
    <>
      <table>
        <thead>{HEAD}</thead>
        <tbody>
          <Row label="All" a={p.all} />
          <Row label="In-sample" a={p.inSample} />
          <Row label="Out-of-sample" a={p.outOfSample} />
        </tbody>
      </table>
      {p.cutoff != null && (
        <p className="small muted">
          Held out from {formatDate(p.cutoff)}
          {p.purgedTrades ? ` · ${p.purgedTrades} trades open at the cutoff left out of in-sample` : ''}
          {p.oosCi95LoPct != null && p.oosCi95HiPct != null
            ? ` · held-out avg trade 95% range ${pct(p.oosCi95LoPct)} to ${pct(p.oosCi95HiPct)}` : ''}
        </p>
      )}
      {p.oosEvidence && <p className="small" data-testid="oos-evidence">{EVIDENCE[p.oosEvidence] ?? p.oosEvidence}</p>}
      {windows.length > 0 && (
        <>
          <h3>Walk-forward windows</h3>
          <table>
            <thead>{HEAD}</thead>
            <tbody>
              {windows.map((w) => (
                <Row key={formatDate(w.from)} label={`${formatDate(w.from)} → ${formatDate(w.to)}`} a={w.stats} />
              ))}
            </tbody>
          </table>
          {p.windowSummary && <p className="small muted">{p.windowSummary}</p>}
        </>
      )}
    </>
  );
}
