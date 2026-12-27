/** A ticker another tab asked the Analyze tab to open; read once when Analyze mounts. */
let pending: string | undefined;

export function openOnAnalyze(ticker: string) {
  pending = ticker;
}

export function takePendingAnalyze(): string | undefined {
  const t = pending;
  pending = undefined;
  return t;
}
