import { describe, expect, it } from 'vitest';
import { isoDate } from './format';

describe('isoDate', () => {
  it('uses the local calendar date, not UTC', () => {
    // 00:30 local time on 12 Dec: still 11 Dec in UTC for any zone east of Greenwich (e.g. India).
    expect(isoDate(new Date(2026, 11, 12, 0, 30))).toBe('2026-12-12');
    expect(isoDate(new Date(2026, 0, 5, 23, 59))).toBe('2026-01-05');
  });
});
