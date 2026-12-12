import { direction, formatMoney, formatPct } from './format';

describe('format', () => {
  it('uses the Indian numbering system', () => {
    expect(formatMoney(1234567.891)).toBe('₹12,34,567.89');
  });
  it('never renders a missing value as zero', () => {
    expect(formatMoney(undefined)).toBe('—');
    expect(formatMoney(null)).toBe('—');
  });
  it('signs percentages', () => {
    expect(formatPct(5)).toBe('+5.00%');
    expect(formatPct(-2.5)).toBe('-2.50%');
  });
  it('reports direction', () => {
    expect(direction(-1)).toBe('down');
    expect(direction(undefined)).toBe('none');
  });
});
