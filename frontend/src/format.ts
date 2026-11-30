/**
 * A calendar date from the API: normally an ISO string ("2025-12-29"). Validation job
 * results stored before the backend switched to ISO dates hold [year, month, day] arrays.
 */
export type ApiDate = string | number[];

const pad = (n: number): string => String(n).padStart(2, '0');

/** Render an API date as YYYY-MM-DD; '—' when missing. */
export function formatDate(v: ApiDate | null | undefined): string {
  if (v == null) return '—';
  if (typeof v === 'string') return v;
  if (v.length < 3) return '—';
  const [y, m, d] = v;
  return `${y}-${pad(m)}-${pad(d)}`;
}
