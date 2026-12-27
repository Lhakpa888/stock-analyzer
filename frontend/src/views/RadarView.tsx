import { useEffect, useState } from 'react';
import { api, type Radar, type Candidate } from '../api';
import PickReportView from './PickReportView';

function fmt(n: number | null, d = 2) {
  return n == null ? '—' : n.toFixed(d);
}

export default function RadarView() {
  const [radar, setRadar] = useState<Radar | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [scanMessage, setScanMessage] = useState<string | null>(null);
  const [report, setReport] = useState<{ focus: string | null } | null>(null);
  const [selected, setSelected] = useState<Candidate | null>(null);

  const load = () => api.radar()
    .then((r) => { setRadar(r); setError(null); })
    .catch((e) => {
      // First-run state: backend returns 404 until any scan has completed.
      if (e instanceof Error && e.message.startsWith('404')) {
        setRadar({ run: null, regime: null, candidates: [], latest: null });
      } else {
        setError(e instanceof Error ? e.message : String(e));
      }
    });
  useEffect(() => {
    load();
    const t = setInterval(load, 15_000);
    return () => clearInterval(t);
  }, []);

  const trigger = async () => {
    setBusy(true);
    setScanMessage(null);
    try {
      await api.triggerScan();
      await load();
    } catch (e) {
      // e.g. 409 "A scan is already running…": tell the user, keep the results on screen
      setScanMessage(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  };

  if (error) return <p className="error">Failed to load radar: {error}</p>;
  if (!radar) return <p className="spinner">Loading radar…</p>;

  const run = radar.run;
  const latest = radar.latest;
  if (report && run) {
    return <PickReportView run={run} regime={radar.regime} candidates={radar.candidates}
      focus={report.focus} onClose={() => setReport(null)} />;
  }
  return (
    <>
      {scanMessage && <p className="panel small" role="note">{scanMessage}</p>}
      {latest?.status === 'RUNNING' && (
        <p className="panel small" role="status">
          Scan in progress (run #{latest.id}{latest.startedAt ? `, started ${latest.startedAt.slice(0, 16).replace('T', ' ')}` : ''}).
          {run ? ` Showing results from run #${run.id} until it finishes.` : ' Results appear when it finishes.'}
        </p>
      )}
      {latest?.status === 'FAILED' && (
        <p className="panel small error" role="alert">
          Latest scan (run #{latest.id}) failed{latest.errorMessage ? `: ${latest.errorMessage}` : '.'}
          {run ? ` Showing results from run #${run.id}.` : ''}
        </p>
      )}
      <div className="grid grid-3">
        <div className="panel stat">
          <div className="value">{radar.regime?.regime ?? '—'}</div>
          <div className="label">Market regime{radar.regime?.asOf ? ` · ${radar.regime.asOf}` : ''}</div>
        </div>
        <div className="panel stat">
          <div className="value">{radar.candidates.length}</div>
          <div className="label">
            Candidates{run ? ` · run #${run.id} ${run.status}` : ''}
            {run?.startedAt ? ` · ${run.startedAt.slice(0, 10)}` : ''}
          </div>
        </div>
        <div className="panel stat">
          <div className="value">{run ? `${run.analyzedCount}/${run.universeSize}` : '—'}</div>
          <div className="label">
            Universe analyzed
            <button className="ghost" style={{ marginLeft: 12 }} onClick={trigger} disabled={busy}>
              {busy ? 'Starting…' : 'Run scan'}
            </button>
          </div>
        </div>
      </div>

      {run && (run.insufficientDataCount ?? 0) > 0 && (
        <p className="panel small" role="status">
          {run.insufficientDataCount} of {run.universeSize} scanned stocks lacked enough data.
          {run.insufficientDataTopReason
            ? ` Most common reason (${run.insufficientDataTopCount} ${run.insufficientDataTopCount === 1 ? 'stock' : 'stocks'}): ${run.insufficientDataTopReason}.`
            : ''}
        </p>
      )}

      <div className="panel">
        <div className="section-row">
          <h2>Candidates</h2>
          {run && <button className="ghost" onClick={() => setReport({ focus: null })}>View report</button>}
        </div>
        {radar.candidates.length === 0 && (
          <p className="muted small">
            {run ? 'No candidates in the latest completed run.'
              : latest ? 'No scan has completed yet.' : 'No scan has run yet — use Run scan above.'}
          </p>
        )}
        {radar.candidates.length > 0 && (
          <table>
            <thead>
              <tr>
                <th>#</th><th>Ticker</th><th>Company</th><th>State</th>
                <th className="num">CAN SLIM</th><th className="num">Tech</th><th className="num">Inst</th>
                <th className="num">Price</th><th className="num">Entry</th><th className="num">Stop</th>
                <th className="num">R:R</th>
              </tr>
            </thead>
            <tbody>
              {radar.candidates.map((c) => (
                <tr key={c.ticker} className="clickable" onClick={() => setSelected(c)}>
                  <td className="num">{c.rank}</td>
                  <td><strong>{c.ticker}</strong></td>
                  <td className="muted">{c.companyName}</td>
                  <td><span className={`badge ${c.state}`}>{c.state.replace(/_/g, ' ')}</span>
                    <span className="muted small">{c.assetType ? ` · ${c.assetType}` : ''}</span>
                    {c.state === 'INSUFFICIENT_DATA' && c.reasons[0] && (
                      <div className="small muted">{c.reasons[0]}</div>
                    )}</td>
                  <td className="num">{c.canSlimScore.toFixed(0)}</td>
                  <td className="num">{c.technicalScore.toFixed(0)}</td>
                  <td className="num">{c.institutionalScore.toFixed(0)}</td>
                  <td className="num">{fmt(c.lastPrice)}</td>
                  <td className="num">{fmt(c.entryLevel)}</td>
                  <td className="num">{fmt(c.invalidationLevel)}</td>
                  <td className="num">{fmt(c.bestRiskReward, 1)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      {selected && (
        <div className="panel">
          <h2>
            {selected.ticker} — {selected.companyName}
            <button className="ghost" style={{ float: 'right' }} onClick={() => setSelected(null)}>Close</button>
            <button className="ghost" style={{ float: 'right', marginRight: 8 }}
              onClick={() => setReport({ focus: selected.ticker })}>View in report</button>
          </h2>
          <ul className="evidence">
            {selected.reasons.map((r, i) => <li key={i}>• {r}</li>)}
          </ul>
          <p className="small muted">
            Scored on {selected.asOfDate} · completeness {selected.completenessPct.toFixed(0)}%
            {selected.setupPattern ? ` · setup ${selected.setupPattern.replace(/_/g, ' ')}` : ''}
          </p>
        </div>
      )}
    </>
  );
}
