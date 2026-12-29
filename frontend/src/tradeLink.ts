/** What Analyze hands to the Trade tab; read once when Trade opens. Nothing is ordered until the user reviews it. */
export interface TradeDraft { ticker: string; entry: number | null; stop: number | null; }

let pending: TradeDraft | undefined;

export function openOnTrade(draft: TradeDraft) {
  pending = draft;
}

export function takePendingTrade(): TradeDraft | undefined {
  const d = pending;
  pending = undefined;
  return d;
}
