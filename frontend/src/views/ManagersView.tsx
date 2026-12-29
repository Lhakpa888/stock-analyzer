import { useCallback, useEffect, useRef, useState } from 'react';
import { api, type HoldingChange, type ManagerHolding, type ManagerSnapshot, type ManagersLoadStatus } from '../api';

const message = (e: unknown) => (e instanceof Error ? e.message : String(e));
const POLL_MS = 2000;

const CHANGE_LABEL: Record<HoldingChange, string> = {
  NEW: 'New', INCREASED: 'Increased', REDUCED: 'Reduced', UNCHANGED: 'Unchanged', SOLD_OUT: 'Sold out',
};
const CHANGE_BADGE: Record<HoldingChange, string> = {
  NEW: 'pass', INCREASED: 'pass', REDUCED: 'partial', UNCHANGED: 'na', SOLD_OUT: 'fail',
};

/** $1.2B, $340.5M, $12.3K. */
function money(v: number): string {
  const a = Math.abs(v);
  if (a >= 1e9) return `$${(v / 1e9).toFixed(1)}B`;
  if (a >= 1e6) return `$${(v / 1e6).toFixed(1)}M`;
  if (a >= 1e3) return `$${(v / 1e3).toFixed(1)}K`;
  return `$${v.toFixed(0)}`;
}

const when = (iso: string | null) => (iso ? new Date(iso).toLocaleString() : 'Never');

/** What the last finished load did, in one sentence. */
function loadSummary(s: ManagersLoadStatus, managers: ManagerSnapshot[]): string | null {
  if (s.lastError) {
    return `The last load failed: ${s.lastError}`;
  }
  const sum = s.lastSummary;
  if (!sum) {
    return null;
  }
  const name = (cik: string) => managers.find((m) => m.cik === cik)?.name ?? `CIK ${cik}`;
  const failed = sum.results.filter((r) => r.error);
  const base = `Loaded ${sum.filingsLoaded} new filing${sum.filingsLoaded === 1 ? '' : 's'} for ${sum.managers} `
    + `manager${sum.managers === 1 ? '' : 's'}.`;
  return failed.length === 0 ? `${base} No manager failed.`
    : `${base} Failed: ${failed.map((r) => `${name(r.cik)} (${r.error})`).join('; ')}.`;
}

function Holdings({ manager, onAnalyze, onClose }: {
  manager: ManagerSnapshot; onAnalyze?: (ticker: string) => void; onClose: () => void;
}) {
  const [rows, setRows] = useState<ManagerHolding[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    let live = true;
    api.managerHoldings(manager.cik)
      .then((r) => { if (live) setRows(r); })
      .catch((e) => { if (live) setError(message(e)); });
    return () => { live = false; };
  }, [manager.cik]);
  return (
    <div className="panel">
      <div className="section-row">
        <h3>{manager.name}: holdings{manager.latestPeriod ? ` at ${manager.latestPeriod}` : ''}</h3>
        <button className="ghost" onClick={onClose}>Close holdings</button>
      </div>
      <p className="small muted">
        Changes compare this quarter-end with the one before. Percent is of the holdings this fund reported.
      </p>
      {error && <p className="error">Could not load holdings: {error}</p>}
      {rows && rows.length === 0 && <p className="small muted">No holdings loaded for this fund yet.</p>}
      {rows && rows.length > 0 && (
        <div className="table-scroll">
          <table aria-label={`${manager.name} holdings`}>
            <thead>
              <tr>
                <th>Ticker</th><th>Company</th><th className="num">Shares</th><th className="num">Value</th>
                <th className="num">% of holdings</th><th>Change</th>
              </tr>
            </thead>
            <tbody>
              {rows.map((h) => (
                <tr key={h.cusip}>
                  <td>{h.ticker
                    ? (onAnalyze ? <button className="ghost" onClick={() => onAnalyze(h.ticker!)}>{h.ticker}</button>
                      : <strong>{h.ticker}</strong>)
                    : <span className="muted" title="No ticker is known for this security">—</span>}</td>
                  <td>{h.issuer}</td>
                  <td className="num">{h.shares.toLocaleString('en-US')}</td>
                  <td className="num">{money(h.valueUsd)}</td>
                  <td className="num">{h.weightPct == null ? '—' : `${h.weightPct.toFixed(1)}%`}</td>
                  <td><span className={`badge ${CHANGE_BADGE[h.change]}`}>{CHANGE_LABEL[h.change]}</span></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}

/** SEC 13F fund managers: what is loaded, a load button with progress, holdings per fund, add and remove. */
export default function ManagersView({ onAnalyze }: { onAnalyze?: (ticker: string) => void }) {
  const [managers, setManagers] = useState<ManagerSnapshot[] | null>(null);
  const [status, setStatus] = useState<ManagersLoadStatus | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [open, setOpen] = useState<ManagerSnapshot | null>(null);
  const [cik, setCik] = useState('');
  const [busy, setBusy] = useState(false);
  const [polling, setPolling] = useState(false);
  const mounted = useRef(true);

  const refresh = useCallback(() => Promise.all([api.managers(), api.managersLoadStatus()])
    .then(([m, s]) => { if (mounted.current) { setManagers(m); setStatus(s); } return s; }), []);

  useEffect(() => {
    mounted.current = true;
    refresh().then((s) => { if (s.running) setPolling(true); }).catch((e) => setError(message(e)));
    return () => { mounted.current = false; };
  }, [refresh]);

  // While a load runs, check its status every few seconds; stop when it ends or the tab is left (unmount).
  useEffect(() => {
    if (!polling) return undefined;
    let live = true;
    const id = setInterval(() => {
      api.managersLoadStatus()
        .then((s) => {
          if (!live) return;
          setStatus(s);
          if (!s.running) {
            setPolling(false);
            api.managers().then((m) => { if (live) setManagers(m); }).catch(() => { /* the list stays */ });
          }
        })
        .catch((e) => { if (live) { setError(message(e)); setPolling(false); } });
    }, POLL_MS);
    return () => { live = false; clearInterval(id); };
  }, [polling]);

  const load = async () => {
    setError(null); setNotice(null);
    try {
      const r = await api.loadManagers();
      if (!r.accepted) {
        setNotice(r.reason ?? 'The load was not started.');
        return;
      }
      setStatus((s) => (s ? { ...s, running: true } : s));
      setPolling(true);
    } catch (e) {
      setError(message(e));
    }
  };

  const add = async () => {
    const value = cik.trim();
    setError(null); setNotice(null);
    if (!/^\d{1,10}$/.test(value)) {
      setError('A CIK is 1 to 10 digits, for example 1067983.');
      return;
    }
    setBusy(true);
    try {
      await api.addManager(value);
      setCik('');
      setNotice(`Added CIK ${value}. Its filings are loading in the background.`);
      const s = await refresh();
      if (s.running) setPolling(true);
    } catch (e) {
      setError(`Could not add CIK ${value}: ${message(e)}`);
    } finally {
      setBusy(false);
    }
  };

  const remove = async (m: ManagerSnapshot) => {
    if (!window.confirm(`Stop tracking ${m.name}? Its loaded filings stay stored, but it will no longer be loaded `
      + 'or shown here.')) {
      return;
    }
    setError(null); setNotice(null);
    try {
      await api.removeManager(m.cik);
      if (open?.cik === m.cik) setOpen(null);
      setNotice(`Stopped tracking ${m.name}.`);
      await refresh();
    } catch (e) {
      setError(`Could not remove ${m.name}: ${message(e)}`);
    }
  };

  const off = status != null && !status.available;
  const running = status?.running ?? false;
  const nothingLoaded = managers != null && managers.every((m) => m.lastLoadedAt == null);
  const summary = status && !running && managers ? loadSummary(status, managers) : null;
  return (
    <>
      <div className="panel">
        <div className="section-row">
          <h2>Fund managers (SEC 13F)</h2>
          <button className="action" onClick={load} disabled={off || running}>
            {running ? 'Loading filings…' : 'Load filings now'}
          </button>
        </div>
        <p className="small muted">
          13F filings show what each fund held at the end of a quarter. Funds file them up to 45 days after the
          quarter ends, so they can be weeks old, and they are not live trades. The app loads new filings every
          Saturday at 8 AM New York time while it is running.
        </p>
        {off && <p className="notice-box" role="note">{status!.unavailableReason}</p>}
        {running && (
          <p role="status" className="small">
            Loading filings from SEC…{status!.lastStartedAt ? ` started ${when(status!.lastStartedAt)}.` : ''} This
            page checks again every few seconds.
          </p>
        )}
        {summary && <p role="status" className="small">{summary}</p>}
        {notice && <p className="small">{notice}</p>}
        {error && <p className="error">{error}</p>}
      </div>

      <div className="panel">
        <h3>Tracked funds{managers ? ` (${managers.length})` : ''}</h3>
        {managers == null && !error && <p className="small muted">Loading…</p>}
        {nothingLoaded && !off && (
          <p className="small">No filings are loaded yet. Press Load filings now to get them from SEC.</p>
        )}
        {managers != null && managers.length > 0 && (
          <div className="table-scroll">
            <table aria-label="Tracked funds">
              <thead>
                <tr>
                  <th>Fund</th><th>Latest quarter</th><th>Filed</th><th className="num">Holdings</th>
                  <th>Last load</th><th>Problem</th><th />
                </tr>
              </thead>
              <tbody>
                {managers.map((m) => (
                  <tr key={m.cik}>
                    <td>
                      <button className="ghost" onClick={() => setOpen(m)} aria-label={`Show holdings of ${m.name}`}>
                        {m.name}
                      </button>
                      <div className="small muted">CIK {m.cik}</div>
                    </td>
                    <td>{m.latestPeriod ?? '—'}</td>
                    <td>{m.latestFiling ?? '—'}</td>
                    <td className="num">{m.lastLoadedAt ? m.holdings : '—'}</td>
                    <td>{when(m.lastLoadedAt)}</td>
                    <td>{m.lastError ? <span className="error">Error: {m.lastError}</span> : 'None'}</td>
                    <td>
                      <button className="ghost" onClick={() => remove(m)} disabled={running}
                        aria-label={`Remove ${m.name}`}>Remove</button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>

      {open && <Holdings manager={open} onAnalyze={onAnalyze} onClose={() => setOpen(null)} />}

      <div className="panel">
        <h3>Add a fund</h3>
        <p className="small muted">
          Enter the fund's SEC number (CIK). To find it, search the fund's name in EDGAR full-text or company search
          on sec.gov; the CIK is the number shown next to the name.
        </p>
        <form className="section-row" style={{ justifyContent: 'flex-start' }}
          onSubmit={(e) => { e.preventDefault(); add(); }}>
          <label htmlFor="cik" className="small">SEC number (CIK)</label>
          <input id="cik" className="ticker" inputMode="numeric" value={cik} disabled={off}
            onChange={(e) => setCik(e.target.value)} placeholder="1067983" />
          <button className="action" type="submit" disabled={off || busy || cik.trim() === ''}>Add fund</button>
        </form>
      </div>
    </>
  );
}
