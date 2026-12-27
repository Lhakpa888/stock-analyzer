import { useCallback, useEffect, useState } from 'react';
import './App.css';
import RadarView from './views/RadarView';
import AnalyzeView from './views/AnalyzeView';
import MarketView from './views/MarketView';
import IngestionView from './views/IngestionView';
import BacktestView from './views/BacktestView';
import PaperView from './views/PaperView';
import ValidationView from './views/ValidationView';
import WatchlistView from './views/WatchlistView';
import { api } from './api';
import ErrorBoundary from './ErrorBoundary';

const TABS = ['Radar', 'Analyze', 'Watchlist', 'Market', 'Backtest', 'Paper', 'Validate', 'Ingestion'] as const;
type Tab = (typeof TABS)[number];

export default function App() {
  const [tab, setTab] = useState<Tab>('Radar');
  const [analyzeTicker, setAnalyzeTicker] = useState<string | undefined>(undefined);
  const [unread, setUnread] = useState(0);
  const refreshUnread = useCallback(() => {
    api.watchlistAlerts(true)
      .then((a) => setUnread(Array.isArray(a) ? a.length : 0))
      .catch(() => { /* badge is best-effort; the Watchlist tab shows real errors */ });
  }, []);
  // refresh on tab switches (cheap) so alerts from a background check show up without a reload
  useEffect(() => { refreshUnread(); }, [tab, refreshUnread]);
  return (
    <div className="app">
      <header className="header">
        <h1>Stock Research</h1>
        <nav>
          {TABS.map((t) => (
            <button key={t} className={tab === t ? 'tab active' : 'tab'}
              onClick={() => { setTab(t); if (t !== 'Analyze') setAnalyzeTicker(undefined); }}>
              {t}
              {t === 'Watchlist' && unread > 0 && <span className="count-badge">{unread}</span>}
            </button>
          ))}
        </nav>
      </header>
      <main>
        <ErrorBoundary section={tab.toLowerCase()} key={tab}>
          {tab === 'Radar' && <RadarView />}
          {tab === 'Analyze' && <AnalyzeView key={analyzeTicker ?? ''} initialTicker={analyzeTicker} />}
          {tab === 'Watchlist' && <WatchlistView onUnreadChange={setUnread} />}
          {tab === 'Market' && <MarketView />}
          {tab === 'Backtest' && (
            <BacktestView onAnalyze={(t) => { setAnalyzeTicker(t); setTab('Analyze'); }} />
          )}
          {tab === 'Paper' && <PaperView />}
          {tab === 'Validate' && <ValidationView />}
          {tab === 'Ingestion' && <IngestionView />}
        </ErrorBoundary>
      </main>
      <footer className="disclaimer">
        Research classification only — not investment advice and not a recommendation to buy or sell.
      </footer>
    </div>
  );
}
