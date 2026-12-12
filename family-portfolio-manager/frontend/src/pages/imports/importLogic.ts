import type { ImportJob, ImportMappingType, ImportRecordView } from '../../api/types';

export interface MapRequest { type: ImportMappingType; sourceValue: string; display: string }

/**
 * For a row rejected because a value in the file is not recognised, what the user should map
 * (and the exact value to remember). Null when the row's problem is not a mapping problem.
 */
export function mapRequestFor(r: ImportRecordView, job: Pick<ImportJob, 'columnMapping'>): MapRequest | null {
  const codes = new Set(r.errors.map((e) => e.code));
  const rawOf = (f: 'TYPE' | 'MEMBER' | 'ACCOUNT') => {
    const header = job.columnMapping?.[f];
    const v = header ? r.raw[header]?.trim() : undefined;
    return v ? v : undefined;
  };
  if ((codes.has('UNKNOWN_INSTRUMENT') || codes.has('AMBIGUOUS_INSTRUMENT')) && r.normalized?.instrumentMappingKey) {
    return { type: 'INSTRUMENT', sourceValue: r.normalized.instrumentMappingKey, display: r.normalized.instrumentLabel ?? r.normalized.instrumentMappingKey };
  }
  const t = rawOf('TYPE');
  if (codes.has('UNKNOWN_TYPE') && t) return { type: 'TRANSACTION_TYPE', sourceValue: t, display: t };
  const m = rawOf('MEMBER');
  if ((codes.has('UNKNOWN_MEMBER') || codes.has('AMBIGUOUS_MEMBER')) && m) return { type: 'MEMBER', sourceValue: m, display: m };
  const a = rawOf('ACCOUNT');
  if ((codes.has('UNKNOWN_ACCOUNT') || codes.has('AMBIGUOUS_ACCOUNT')) && a) return { type: 'ACCOUNT', sourceValue: a, display: a };
  return null;
}
