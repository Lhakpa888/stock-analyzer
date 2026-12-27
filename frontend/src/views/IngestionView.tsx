import { useEffect, useState } from 'react';
import { api, type IngestionStatus, type SecCheck } from '../api';

export default function IngestionView() {
  const [status, setStatus] = useState<IngestionStatus | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [symbols, setSymbols] = useState('');
  const [message, setMessage] = useState<string | null>(null);

  const load = () => api.ingestionStatus().then(setStatus).catch((e) => setError(e.message));
  useEffect(() => {
    load();
    const t = setInterval(load, 10_000);
    return () => clearInterval(t);
  }, []);

  const trigger = async () => {
    const r = await api.triggerIngestion(symbols || undefined);
    setMessage(r.accepted ? `Started${r.symbols ? ` for ${r.symbols.length} symbols` : ''}` : r.reason ?? 'Rejected');
    load();
  };

  if (error) return <p className="error">Failed to load ingestion status: {error}</p>;
  if (!status) return <p className="spinner">Loading…</p>;
  const run = status.run;
  const s = run.lastSummary;

  return (
    <>
      <div className="grid grid-3">
        <div className="panel stat">
          <div className="value">{run.running ? 'RUNNING' : 'IDLE'}</div>
          <div className="label">{run.available ? 'Ingestion available (LIVE)' : 'Ingestion unavailable (DEMO mode)'}</div>
        </div>
        <div className="panel stat">
          <div className="value">{s ? `${s.succeeded}/${s.requested}` : '—'}</div>
          <div className="label">
            Symbols succeeded{run.lastFinishedAt ? ` · finished ${run.lastFinishedAt.slice(0, 16).replace('T', ' ')}` : ''}
          </div>
        </div>
        <div className="panel stat">
          <div className="value">{s?.barsInserted ?? '—'}</div>
          <div className="label">Bars inserted last run</div>
        </div>
      </div>

      <div className="panel section-row">
        <input className="ticker" placeholder="AAPL,MSFT,…" value={symbols}
          onChange={(e) => setSymbols(e.target.value)} style={{ width: 300, textTransform: 'uppercase' }} />
        <button className="action" onClick={trigger} disabled={!run.available || run.running}>Ingest</button>
      </div>
      {message && <p className="statusline">{message}</p>}
      {run.lastError && <p className="error">Last error: {run.lastError}</p>}
      {run.universeError && <p className="error">Universe error: {run.universeError}</p>}
      {s && s.failed > 0 && (
        <div className="panel">
          <h3>Failed symbols ({s.failed})</h3>
          <ul className="evidence">
            {s.results.filter((r) => r.error).map((r) => <li key={r.symbol}>• {r.symbol}: {r.error}</li>)}
          </ul>
        </div>
      )}

      <SecDataCheck sec={status.sec} />

      <div className="panel">
        <h2>Checkpoints ({status.checkpoints.length})</h2>
        <table>
          <thead>
            <tr><th>Symbol</th><th>Last bar</th><th className="num">Bars</th><th>Outcome</th><th>Last attempt</th><th>Error</th></tr>
          </thead>
          <tbody>
            {status.checkpoints.map((c) => (
              <tr key={c.symbol}>
                <td><strong>{c.symbol}</strong></td>
                <td>{c.lastBarDate ?? '—'}</td>
                <td className="num">{c.barCount}</td>
                <td><span className={`badge ${c.lastOutcome === 'FAILED' ? 'fail' : 'pass'}`}>{c.lastOutcome}</span></td>
                <td className="muted small">{c.lastAttemptAt?.slice(0, 16).replace('T', ' ') ?? '—'}</td>
                <td className="muted small">{c.lastError ?? ''}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </>
  );
}

const when = (t: string | null | undefined) => (t ? t.slice(0, 16).replace('T', ' ') : 'never');

/** SEC earnings data check: whether SEC_USER_AGENT is set (never its value), last success and last error. */
function SecDataCheck({ sec }: { sec: SecCheck | undefined }) {
  if (!sec) return null;
  return (
    <div className="panel">
      <h3>Data check: SEC earnings data</h3>
      {!sec.used ? (
        <p className="small muted">Not used in DEMO mode.</p>
      ) : (
        <ul className="evidence">
          <li>• SEC_USER_AGENT: <strong>{sec.userAgent}</strong>
            {sec.userAgent === 'not set' && ' — every SEC request fails until it is set in secret.env and the app restarts'}</li>
          <li>• Last successful SEC request: {when(sec.lastSuccessAt)}</li>
          <li>• Last SEC error: {sec.lastError ? `${sec.lastError} (${when(sec.lastErrorAt)})` : 'none'}</li>
        </ul>
      )}
    </div>
  );
}
