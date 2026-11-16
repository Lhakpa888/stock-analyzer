import { useState } from 'react';
import './App.css';
import RadarView from './views/RadarView';
import AnalyzeView from './views/AnalyzeView';
import MarketView from './views/MarketView';
import IngestionView from './views/IngestionView';
import BacktestView from './views/BacktestView';
import PaperView from './views/PaperView';
import ValidationView from './views/ValidationView';
import ErrorBoundary from './ErrorBoundary';

const TABS = ['Radar', 'Analyze', 'Market', 'Backtest', 'Paper', 'Validate', 'Ingestion'] as const;
type Tab = (typeof TABS)[number];

export default function App() {
  const [tab, setTab] = useState<Tab>('Radar');
  return (
    <div className="app">
      <header className="header">
        <h1>Stock Research</h1>
        <nav>
          {TABS.map((t) => (
            <button key={t} className={tab === t ? 'tab active' : 'tab'} onClick={() => setTab(t)}>
              {t}
            </button>
          ))}
        </nav>
      </header>
      <main>
        <ErrorBoundary section={tab.toLowerCase()} key={tab}>
          {tab === 'Radar' && <RadarView />}
          {tab === 'Analyze' && <AnalyzeView />}
          {tab === 'Market' && <MarketView />}
          {tab === 'Backtest' && <BacktestView />}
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
