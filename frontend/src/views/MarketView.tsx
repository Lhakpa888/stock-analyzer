import { useEffect, useState } from 'react';
import { api, type MarketBreadth, type MarketRegime } from '../api';

function pct(n: number | null) {
  return n == null ? '—' : `${n.toFixed(1)}%`;
}

export default function MarketView() {
  const [breadth, setBreadth] = useState<MarketBreadth | null>(null);
  const [regime, setRegime] = useState<MarketRegime | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    api.breadth().then(setBreadth).catch((e) => setError(e.message));
    api.regime().then(setRegime).catch(() => {});
  }, []);

  if (error) return <p className="error">Failed to load market data: {error}</p>;
  return (
    <>
      <div className="grid grid-2">
        <div className="panel">
          <h2>Market regime</h2>
          {regime ? (
            <>
              <div className="score-big">{regime.regime}
                {regime.asOf && <span className="score-max"> · {regime.asOf}</span>}
              </div>
              <table style={{ marginTop: 12 }}>
                <thead>
                  <tr><th>Index</th><th className="num">Close</th><th className="num">SMA50</th><th className="num">SMA200</th><th className="num">Dist days</th><th className="num">Health</th></tr>
                </thead>
                <tbody>
                  {regime.indexes.map((i) => (
                    <tr key={i.symbol}>
                      <td>{i.symbol}</td>
                      <td className="num">{i.close?.toFixed(2) ?? '—'}</td>
                      <td className="num">{i.sma50?.toFixed(2) ?? '—'}</td>
                      <td className="num">{i.sma200?.toFixed(2) ?? '—'}</td>
                      <td className="num">{i.distributionDays25 ?? '—'}</td>
                      <td className="num">{i.healthPoints}/4</td>
                    </tr>
                  ))}
                </tbody>
              </table>
              <ul className="evidence">{regime.evidence.map((e, i) => <li key={i}>• {e}</li>)}</ul>
            </>
          ) : <p className="spinner">Loading…</p>}
        </div>

        <div className="panel">
          <h2>Breadth {breadth?.asOf ? `· ${breadth.asOf}` : ''}</h2>
          {breadth ? (
            <>
              <p className="small muted">{breadth.universeLabel}</p>
              <div className="grid grid-3" style={{ marginTop: 8 }}>
                <div className="stat"><div className="value">{pct(breadth.pctAboveSma50)}</div><div className="label">Above SMA50 ({breadth.sma50Eligible})</div></div>
                <div className="stat"><div className="value">{pct(breadth.pctAboveSma200)}</div><div className="label">Above SMA200 ({breadth.sma200Eligible})</div></div>
                <div className="stat"><div className="value">{breadth.advanceDeclineRatio?.toFixed(2) ?? '—'}</div><div className="label">Adv/Dec ratio</div></div>
              </div>
              <table style={{ marginTop: 12 }}>
                <tbody>
                  <tr><td>Advancers / Decliners / Unchanged</td><td className="num">{breadth.advancers} / {breadth.decliners} / {breadth.unchanged}</td></tr>
                  <tr><td>52-week highs / lows</td><td className="num">{breadth.newHighs52w} / {breadth.newLows52w} ({breadth.highLowEligible} eligible)</td></tr>
                  <tr><td>Measured / universe</td><td className="num">{breadth.measured} / {breadth.universeSize}</td></tr>
                </tbody>
              </table>
              <ul className="evidence">{breadth.notes.map((n, i) => <li key={i}>• {n}</li>)}</ul>
            </>
          ) : <p className="spinner">Loading…</p>}
        </div>
      </div>
    </>
  );
}
