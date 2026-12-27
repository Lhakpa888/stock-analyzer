import type { Candidate, PickReport } from '../api';

/** Radar states that count as picks, in report order. Anything else is listed under "Did not qualify". */
export const PICK_STATES = ['READY_FOR_REVIEW', 'APPROACHING_ENTRY', 'WATCHLIST'] as const;

export const fmt = (n: number | null | undefined, d = 2) => (n == null || !Number.isFinite(n) ? '—' : n.toFixed(d));
export const pct = (n: number | null | undefined, d = 1) => (n == null || !Number.isFinite(n) ? '—' : `${n >= 0 ? '+' : ''}${n.toFixed(d)}%`);
export const label = (s: string) => s.replace(/_/g, ' ');
export const money = (n: number) => {
  const a = Math.abs(n);
  const sign = n < 0 ? '-' : '';
  if (a >= 1e9) return `${sign}$${(a / 1e9).toFixed(2)}B`;
  if (a >= 1e6) return `${sign}$${(a / 1e6).toFixed(1)}M`;
  return `${sign}$${a.toFixed(0)}`;
};

export function splitPicks(candidates: Candidate[]) {
  const order = (s: string) => PICK_STATES.indexOf(s as (typeof PICK_STATES)[number]);
  const picks = candidates.filter((c) => order(c.state) >= 0)
    .sort((a, b) => order(a.state) - order(b.state) || a.rank - b.rank);
  const others = candidates.filter((c) => order(c.state) < 0);
  return { picks, others };
}

/** 3 to 5 strongest reasons, each taken verbatim from the scan's own evidence (never written here). */
export function whyPicked(r: PickReport['report'], candidate: Candidate): string[] {
  const out: string[] = [];
  const add = (s: string | null | undefined) => {
    if (s && !out.includes(s) && out.length < 5) out.push(s);
  };
  const passed = [...r.canSlim.components, r.technicalScore]
    .filter((c) => c.status === 'PASS' && c.evidence.length > 0)
    .sort((a, b) => b.points / (b.maxPoints || 1) - a.points / (a.maxPoints || 1));
  passed.slice(0, 3).forEach((c) => add(`${c.name}: ${c.evidence[0]}`));
  if (r.tradeSetup?.entryRationale) add(`Setup: ${r.tradeSetup.entryRationale}`);
  candidate.reasons.forEach((reason) => { if (out.length < 3) add(reason); });
  passed.slice(3).forEach((c) => add(`${c.name}: ${c.evidence[0]}`));
  return out;
}

export function whatCouldGoWrong(r: PickReport['report']): string[] {
  const out = new Set<string>();
  r.classification.riskFlags.forEach((f) => out.add(f));
  r.weaknesses.forEach((w) => out.add(w));
  r.explanation.whatInvalidates.forEach((w) => out.add(`Cancels the setup: ${w}`));
  if (r.tradeSetup?.stop != null) {
    out.add(`Cancels the setup: a close below the stop at ${fmt(r.tradeSetup.stop)}${r.tradeSetup.stopRationale ? ` (${r.tradeSetup.stopRationale})` : ''}`);
  }
  r.dataWarnings.forEach((w) => out.add(`Data warning: ${w}`));
  return [...out];
}

export function relativeSeries(p: PickReport) {
  const bench = new Map(p.benchmark.map((b) => [b.date, b.close]));
  const rows = p.bars.map((b) => ({ date: b.date, stock: b.close, bench: bench.get(b.date) ?? null }))
    .filter((r) => r.bench != null) as { date: string; stock: number; bench: number }[];
  if (rows.length < 2) return [];
  const s0 = rows[0].stock;
  const b0 = rows[0].bench;
  return rows.map((r) => ({ date: r.date, stock: (r.stock / s0) * 100, bench: (r.bench / b0) * 100 }));
}
