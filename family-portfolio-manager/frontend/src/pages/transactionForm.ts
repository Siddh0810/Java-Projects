import { z } from 'zod';
import { isoDate } from '../utils/format';
import { CASH_TXN_TYPES, MF_TXN_TYPES, SECURITY_TXN_TYPES, type AssetType, type TransactionType } from '../api/types';

export type FieldKey = 'quantity' | 'price' | 'grossAmount' | 'charges' | 'taxes' | 'ratio';

const ACQUIRE = ['BUY', 'RIGHTS_ISSUE', 'LUMP_SUM_PURCHASE', 'SIP_PURCHASE', 'ADDITIONAL_PURCHASE', 'SWITCH_IN', 'IDCW_REINVESTMENT'];
const DISPOSE = ['SELL', 'PARTIAL_REDEMPTION', 'SWITCH_OUT'];
const AMOUNT_ONLY = ['DIVIDEND', 'IDCW_PAYOUT', 'DIVIDEND_RECEIPT', 'CHARGES', 'STAMP_DUTY', 'FEES', 'TAX', 'DEPOSIT', 'WITHDRAWAL', 'CASH_ADJUSTMENT'];

/** Which inputs a transaction type needs. The backend re-validates everything; this only drives the form. */
export function fieldsFor(type: TransactionType): FieldKey[] {
  if (ACQUIRE.includes(type) || DISPOSE.includes(type)) return ['quantity', 'price', 'grossAmount', 'charges', 'taxes'];
  if (type === 'FULL_REDEMPTION') return ['quantity', 'grossAmount', 'charges', 'taxes'];
  if (AMOUNT_ONLY.includes(type)) return ['grossAmount', 'charges', 'taxes'];
  if (type === 'STOCK_SPLIT') return ['ratio'];
  if (type === 'BONUS_SHARES') return ['quantity', 'ratio'];
  if (type === 'OTHER_ADJUSTMENT') return ['quantity', 'grossAmount'];
  if (type === 'TRANSFER_IN') return ['quantity', 'price', 'grossAmount', 'charges'];
  if (type === 'TRANSFER_OUT') return ['quantity'];
  return [];
}

export function typesFor(assetType?: AssetType | null): readonly TransactionType[] {
  if (!assetType) return CASH_TXN_TYPES;
  return assetType === 'MUTUAL_FUND' ? MF_TXN_TYPES : SECURITY_TXN_TYPES;
}

export const HELP: Partial<Record<TransactionType, string>> = {
  BUY: 'Brokerage, STT, exchange charges and stamp duty are added to cost.',
  SELL: 'Charges and taxes are deducted from proceeds. Lots are matched FIFO.',
  SIP_PURCHASE: 'Record each installment actually debited. Units as per the statement.',
  FULL_REDEMPTION: 'Leave units blank to redeem everything held on that date.',
  IDCW_REINVESTMENT: 'Gross IDCW in amount, TDS in taxes, units allotted in quantity.',
  STOCK_SPLIT: 'Ratio from:to, e.g. face value 10 to 2 is 1:5.',
  BONUS_SHARES: 'Enter shares credited, or the ratio (e.g. 1:1 = 1 bonus per 1 held).',
  OTHER_ADJUSTMENT: 'Negative quantity removes units. Explain in notes.',
  TRANSFER_IN: 'From outside the tracked family: enter original cost. For family transfers use "Transfer between members".',
  TRANSFER_OUT: 'Gift/transfer to someone outside the family. No gain is realized.',
};

/**
 * Amounts and quantities stay exactly as typed (as decimal text) all the way to the server, which uses
 * BigDecimal. Converting to a JavaScript number first would silently change long decimals
 * (123456789.123456789 becomes 123456789.12345679). Thousands separators are accepted: 1,23,456.50.
 */
// The form field holds text, so its input type is string (zod 4 would otherwise call a preprocessed input "unknown").
export const decimalText = z.preprocess(
  (v) => (typeof v === 'number' ? String(v) : typeof v === 'string' ? v.trim().replace(/,/g, '') : v),
  z.union([z.literal(''), z.string().regex(/^-?\d+(\.\d+)?$/, 'Enter a number, e.g. 1234.50')]),
) as unknown as z.ZodType<string, string>;

const num = decimalText.optional();

export const transactionSchema = z.object({
  familyMemberId: z.coerce.number<number>().positive('Select a family member'),
  accountId: z.coerce.number<number>().positive('Select an account'),
  instrumentId: z.number().nullable().optional(),
  type: z.string().min(1, 'Select a type'),
  // Compare calendar dates (YYYY-MM-DD): new Date('2026-12-13') is midnight UTC, which in India is 5:30 am, so today would look like the future.
  tradeDate: z.string().min(1, 'Required').refine((d) => d <= isoDate(), 'Cannot be in the future')
    .refine((d) => d >= '1950-01-01', 'Check the year: dates before 1950 are not accepted'),
  quantity: num, price: num, grossAmount: num, charges: num, taxes: num,
  ratioFrom: num, ratioTo: num,
  currency: z.string().optional(), fxRate: num,
  externalReference: z.string().max(100).optional(),
  notes: z.string().max(2000).optional(),
}).superRefine((v, ctx) => {
  const f = fieldsFor(v.type as TransactionType);
  const has = (x: unknown) => x !== '' && x !== undefined && x !== null;
  const pos = (x: unknown) => has(x) && Number(x) > 0;
  for (const k of ['price', 'grossAmount', 'charges', 'taxes', 'fxRate'] as const) {
    if (has(v[k]) && Number(v[k]) < 0) ctx.addIssue({ code: 'custom', path: [k], message: 'Cannot be negative' });
  }
  const needsQty = ACQUIRE.includes(v.type) || DISPOSE.includes(v.type) || v.type === 'TRANSFER_IN' || v.type === 'TRANSFER_OUT';
  if (needsQty && !pos(v.quantity)) ctx.addIssue({ code: 'custom', path: ['quantity'], message: 'Must be greater than zero' });
  if (v.type === 'OTHER_ADJUSTMENT') {
    if (!has(v.quantity) || Number(v.quantity) === 0) ctx.addIssue({ code: 'custom', path: ['quantity'], message: 'Non-zero quantity required' });
    if (!v.notes?.trim()) ctx.addIssue({ code: 'custom', path: ['notes'], message: 'Explain the adjustment' });
  }
  if ((ACQUIRE.includes(v.type) || DISPOSE.includes(v.type)) && !pos(v.price) && !pos(v.grossAmount)) {
    ctx.addIssue({ code: 'custom', path: ['price'], message: 'Enter price/NAV or amount' });
  }
  if ((AMOUNT_ONLY.includes(v.type) || v.type === 'FULL_REDEMPTION') && !pos(v.grossAmount)) {
    ctx.addIssue({ code: 'custom', path: ['grossAmount'], message: 'Amount must be greater than zero' });
  }
  if (v.type === 'STOCK_SPLIT' && (!pos(v.ratioFrom) || !pos(v.ratioTo))) ctx.addIssue({ code: 'custom', path: ['ratioTo'], message: 'Enter the split ratio' });
  if (v.type === 'BONUS_SHARES' && !pos(v.quantity) && (!pos(v.ratioFrom) || !pos(v.ratioTo))) {
    ctx.addIssue({ code: 'custom', path: ['quantity'], message: 'Enter shares received or the ratio' });
  }
  if (f.length && v.currency && v.currency !== 'INR' && !pos(v.fxRate)) ctx.addIssue({ code: 'custom', path: ['fxRate'], message: `${v.currency}/INR rate required` });
});
export type TransactionForm = z.infer<typeof transactionSchema>;

/** Converts form values to the API payload, dropping blanks and fields the type does not use. */
export function toPayload(v: TransactionForm) {
  const f = fieldsFor(v.type as TransactionType);
  const n = (x: unknown) => (x === '' || x === undefined || x === null ? null : String(x));
  return {
    familyMemberId: v.familyMemberId, accountId: v.accountId, instrumentId: v.instrumentId ?? null, type: v.type, tradeDate: v.tradeDate,
    quantity: f.includes('quantity') ? n(v.quantity) : null,
    price: f.includes('price') ? n(v.price) : null,
    grossAmount: f.includes('grossAmount') ? n(v.grossAmount) : null,
    charges: f.includes('charges') ? n(v.charges) : null,
    taxes: f.includes('taxes') ? n(v.taxes) : null,
    ratioFrom: f.includes('ratio') ? n(v.ratioFrom) : null,
    ratioTo: f.includes('ratio') ? n(v.ratioTo) : null,
    currency: v.currency || null, fxRate: v.currency && v.currency !== 'INR' ? n(v.fxRate) : null,
    externalReference: v.externalReference || null, notes: v.notes || null,
  };
}
