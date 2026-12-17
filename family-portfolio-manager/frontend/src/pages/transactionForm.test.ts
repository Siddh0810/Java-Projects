import { afterEach, describe, expect, it, vi } from 'vitest';
import { decimalText, fieldsFor, toPayload, transactionSchema, typesFor } from './transactionForm';

const base = { familyMemberId: 1, accountId: 2, instrumentId: 3, tradeDate: '2024-01-10' };

describe('transaction form', () => {
  it('offers mutual fund types only for mutual funds', () => {
    expect(typesFor('MUTUAL_FUND')).toContain('SIP_PURCHASE');
    expect(typesFor('STOCK')).not.toContain('SIP_PURCHASE');
    expect(typesFor(null)).toContain('DEPOSIT');
  });

  it('requires quantity and a price or amount for a buy', () => {
    const r = transactionSchema.safeParse({ ...base, type: 'BUY', quantity: '', price: '' });
    expect(r.success).toBe(false);
    expect(transactionSchema.safeParse({ ...base, type: 'BUY', quantity: '10', price: '100' }).success).toBe(true);
  });

  it('rejects negative charges and future dates', () => {
    expect(transactionSchema.safeParse({ ...base, type: 'BUY', quantity: '1', price: '1', charges: '-1' }).success).toBe(false);
    expect(transactionSchema.safeParse({ ...base, type: 'BUY', quantity: '1', price: '1', tradeDate: '2999-01-01' }).success).toBe(false);
  });

  it('needs a ratio for splits and an explanation for adjustments', () => {
    expect(transactionSchema.safeParse({ ...base, type: 'STOCK_SPLIT' }).success).toBe(false);
    expect(transactionSchema.safeParse({ ...base, type: 'STOCK_SPLIT', ratioFrom: '1', ratioTo: '5' }).success).toBe(true);
    expect(transactionSchema.safeParse({ ...base, type: 'OTHER_ADJUSTMENT', quantity: '-2' }).success).toBe(false);
  });

  it('drops fields the type does not use from the payload', () => {
    const p = toPayload({ ...base, type: 'DIVIDEND', quantity: 5, price: 10, grossAmount: 100 } as never);
    expect(p.quantity).toBeNull();
    expect(p.price).toBeNull();
    expect(p.grossAmount).toBe('100');
    expect(fieldsFor('STOCK_SPLIT')).toEqual(['ratio']);
  });
});

describe('exact decimals', () => {
  const base = { familyMemberId: 10, accountId: 100, instrumentId: 1, type: 'BUY', tradeDate: '2026-12-01', currency: 'INR' };

  it('sends amounts exactly as typed, never through a float', () => {
    const v = transactionSchema.parse({ ...base, quantity: '0.123456789012345678', price: '123456789.123456789', charges: '1,234.50' });
    const p = toPayload(v);
    expect(p.quantity).toBe('0.123456789012345678');
    expect(p.price).toBe('123456789.123456789');
    expect(p.charges).toBe('1234.50');
  });

  it('rejects text that is not a number', () => {
    const r = transactionSchema.safeParse({ ...base, quantity: '12a', price: '100' });
    expect(r.success).toBe(false);
    expect(JSON.stringify(r.error?.issues)).toContain('Enter a number');
  });

  it('still checks signs and required amounts', () => {
    const r = transactionSchema.safeParse({ ...base, quantity: '-5', price: '' });
    expect(r.success).toBe(false);
    const msgs = r.error!.issues.map((i) => i.message);
    expect(msgs).toContain('Must be greater than zero');
    expect(msgs).toContain('Enter price/NAV or amount');
  });

  it('rejects years that are clearly typos', () => {
    const r = transactionSchema.safeParse({ ...base, tradeDate: '0025-03-01', quantity: '1', price: '100' });
    expect(r.success).toBe(false);
    expect(JSON.stringify(r.error?.issues)).toContain('Check the year');
  });

  it('accepts numbers when correcting an existing transaction', () => {
    expect(decimalText.parse(1234.5)).toBe('1234.5');
    expect(decimalText.parse(' 1,00,000 ')).toBe('100000');
  });
});

describe('trade date', () => {
  afterEach(() => vi.useRealTimers());

  it("accepts today's date just after midnight (India is ahead of UTC)", () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    vi.setSystemTime(new Date(2026, 11, 13, 0, 30));          // 00:30 local time
    const r = transactionSchema.safeParse({ familyMemberId: 1, accountId: 2, instrumentId: 3, type: 'BUY', quantity: '1', price: '1', tradeDate: '2026-12-13' });
    expect(r.success).toBe(true);
    expect(transactionSchema.safeParse({ familyMemberId: 1, accountId: 2, instrumentId: 3, type: 'BUY', quantity: '1', price: '1', tradeDate: '2026-12-14' }).success).toBe(false);
  });
});
