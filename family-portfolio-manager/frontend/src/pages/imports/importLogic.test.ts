import { describe, expect, it } from 'vitest';
import type { ImportRecordView } from '../../api/types';
import { mapRequestFor } from './importLogic';

const row = (over: Partial<ImportRecordView>): ImportRecordView => ({
  id: 1, rowNumber: 2, status: 'INVALID', raw: {}, errors: [], warnings: [], duplicates: [], ...over,
});
const job = { columnMapping: { TYPE: 'Txn', MEMBER: 'Investor', ACCOUNT: 'Folio' } };

describe('mapRequestFor', () => {
  it('maps an unknown instrument by its stable key', () => {
    const r = row({ errors: [{ code: 'UNKNOWN_INSTRUMENT', message: 'x' }], normalized: { instrumentMappingKey: 'SYMBOL:ABC@NSE', instrumentLabel: 'ABC (NSE)' } });
    expect(mapRequestFor(r, job)).toEqual({ type: 'INSTRUMENT', sourceValue: 'SYMBOL:ABC@NSE', display: 'ABC (NSE)' });
  });

  it('maps an unknown transaction description using the raw cell', () => {
    const r = row({ errors: [{ code: 'UNKNOWN_TYPE', message: 'x' }], raw: { Txn: ' Purch-Sys ' } });
    expect(mapRequestFor(r, job)).toEqual({ type: 'TRANSACTION_TYPE', sourceValue: 'Purch-Sys', display: 'Purch-Sys' });
  });

  it('maps member and account names', () => {
    expect(mapRequestFor(row({ errors: [{ code: 'UNKNOWN_MEMBER', message: 'x' }], raw: { Investor: 'A. Kumar' } }), job)?.type).toBe('MEMBER');
    expect(mapRequestFor(row({ errors: [{ code: 'AMBIGUOUS_ACCOUNT', message: 'x' }], raw: { Folio: '1234/56' } }), job)?.type).toBe('ACCOUNT');
  });

  it('returns null for problems that are not about unrecognised values', () => {
    expect(mapRequestFor(row({ errors: [{ code: 'INSUFFICIENT_HOLDINGS', message: 'x' }] }), job)).toBeNull();
    expect(mapRequestFor(row({ errors: [{ code: 'UNKNOWN_TYPE', message: 'x' }], raw: {} }), job)).toBeNull();
  });
});
