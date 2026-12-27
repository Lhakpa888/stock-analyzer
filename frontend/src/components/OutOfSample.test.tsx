import { describe, it, expect } from 'vitest';
import '@testing-library/jest-dom/vitest';
import { render, screen } from '@testing-library/react';
import OutOfSample from './OutOfSample';

const agg = (trades: number, avg: number, strat: number | null, bh: number) => ({
  symbolsTested: 2, totalTrades: trades, winRatePct: 50, avgReturnPct: avg, avgR: 0.4,
  equalWeightReturnPct: strat, avgBuyHoldReturnPct: bh, profitFactor: 1.3,
});

describe('OutOfSample', () => {
  it('shows held-out rows, the cutoff, purged trades, the range and the windows', () => {
    render(<OutOfSample all={agg(40, 1.2, 12, 20)} inSample={agg(28, 1.5, 9, 14)}
      outOfSample={agg(10, 0.4, 2, 5)} cutoff="2025-06-02" purgedTrades={2}
      oosCi95LoPct={-1.1} oosCi95HiPct={2.0} oosEvidence="INSUFFICIENT_SAMPLE"
      windows={[
        { from: '2024-01-02', to: '2024-06-30', stats: agg(12, 2.0, 8, 4) },
        { from: '2024-07-01', to: '2024-12-31', stats: agg(0, 0, 0, 3) },
      ]}
      windowSummary="Average trade return positive in 1 of 2 windows (1 with no trades)" />);

    expect(screen.getByText('Out-of-sample')).toBeInTheDocument();
    expect(screen.getByText(/Held out from 2025-06-02/)).toHaveTextContent('2 trades open at the cutoff');
    expect(screen.getByText(/Held out from/)).toHaveTextContent('-1.1% to 2.0%');
    expect(screen.getByTestId('oos-evidence')).toHaveTextContent('Too few held-out trades');
    expect(screen.getByText('2024-01-02 → 2024-06-30')).toBeInTheDocument();
    expect(screen.getByText(/positive in 1 of 2 windows/)).toBeInTheDocument();
  });

  it('leaves out held-out details when no cutoff was set', () => {
    render(<OutOfSample all={agg(5, 1, 3, 4)} windows={[]} />);
    expect(screen.queryByText('Out-of-sample')).not.toBeInTheDocument();
    expect(screen.queryByText(/Held out from/)).not.toBeInTheDocument();
    expect(screen.queryByText('Walk-forward windows')).not.toBeInTheDocument();
  });
});
