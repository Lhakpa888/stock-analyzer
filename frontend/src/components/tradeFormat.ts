function dollars(v: number | null | undefined, maxDecimals: number): string {
  return v == null ? '—' : v.toLocaleString('en-US',
    { style: 'currency', currency: 'USD', minimumFractionDigits: 2, maximumFractionDigits: maxDecimals });
}

/** An amount of money, in cents. */
export const usd = (v: number | null | undefined) => dollars(v, 2);

/** A price per share. Alpaca prices stocks below $1 with four decimals. */
export const price = (v: number | null | undefined) => dollars(v, v != null && Math.abs(v) < 1 ? 4 : 2);

const NEW_YORK = 'America/New_York';

/** A date without a time ("2027-03-29") or an instant, as the calendar day in New York. */
export function day(iso: string | null): string {
  if (!iso) return '—';
  const at = iso.length === 10 ? new Date(`${iso}T12:00:00Z`) : new Date(iso);
  return at.toLocaleDateString('en-US', { timeZone: NEW_YORK, month: 'short', day: 'numeric', year: 'numeric' });
}

export function dateTime(iso: string | null): string {
  if (!iso) return '—';
  return `${new Date(iso).toLocaleString('en-US', { timeZone: NEW_YORK, month: 'short', day: 'numeric',
    hour: 'numeric', minute: '2-digit', second: '2-digit' })} ET`;
}

/** Rounds a price to what Alpaca accepts: cents from $1 up, four decimals below. */
export function orderPrice(v: number | null): string {
  if (v == null) return '';
  return v >= 1 ? v.toFixed(2) : v.toFixed(4);
}
