const inr = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR', minimumFractionDigits: 2, maximumFractionDigits: 2 });

/** Formats INR in the Indian numbering system (₹12,34,567.89). Undefined/null renders as an em dash, never ₹0. */
export function formatMoney(v: number | null | undefined, currency = 'INR'): string {
  if (v === null || v === undefined || Number.isNaN(v)) return '—';
  if (currency === 'INR') return inr.format(v);
  return new Intl.NumberFormat('en-IN', { style: 'currency', currency }).format(v);
}

export function formatQty(v: number | null | undefined): string {
  if (v === null || v === undefined) return '—';
  return new Intl.NumberFormat('en-IN', { maximumFractionDigits: 4 }).format(v);
}

export function formatPct(v: number | null | undefined): string {
  if (v === null || v === undefined) return '—';
  return `${v > 0 ? '+' : ''}${v.toFixed(2)}%`;
}

/** Direction with a text symbol so colour is never the only indicator. */
export function direction(v: number | null | undefined): 'up' | 'down' | 'flat' | 'none' {
  if (v === null || v === undefined) return 'none';
  return v > 0 ? 'up' : v < 0 ? 'down' : 'flat';
}

export function humanize(code: string): string {
  return code.toLowerCase().split('_').map((w) => w.charAt(0).toUpperCase() + w.slice(1)).join(' ');
}

export function formatDate(d?: string): string {
  if (!d) return '—';
  return new Date(d.length === 10 ? `${d}T00:00:00` : d).toLocaleDateString('en-IN', { day: '2-digit', month: 'short', year: 'numeric' });
}

/** yyyy-mm-dd in the user's own time zone. (toISOString() is UTC: in India it gives yesterday until 5:30 am.) */
export function isoDate(d: Date = new Date()): string {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}
