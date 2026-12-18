import { Chip, ChipProps } from '@mui/material';
import type { ImportJobStatus, ImportPreset, ImportRecordStatus, ReconciliationStatus } from '../../api/types';

type Color = ChipProps['color'];

const JOB: Record<ImportJobStatus, [string, Color]> = {
  NEEDS_MAPPING: ['Needs column mapping', 'warning'],
  READY: ['Ready to review', 'info'],
  COMPLETED: ['Imported', 'success'],
  COMPLETED_WITH_ERRORS: ['Imported (some rows skipped)', 'success'],
  RECONCILED: ['Reconciled', 'info'],
  CANCELLED: ['Cancelled', 'default'],
  FAILED: ['Could not read file', 'error'],
  REVERSED: ['Undone', 'default'],
};

const ROW: Record<ImportRecordStatus, [string, Color]> = {
  VALID: ['Ready', 'success'],
  WARNING: ['Ready · check', 'warning'],
  INVALID: ['Error', 'error'],
  DUPLICATE: ['Duplicate', 'default'],
  POSSIBLE_DUPLICATE: ['Possible duplicate', 'warning'],
  SKIPPED: ['Skipped', 'default'],
  IMPORTED: ['Imported', 'success'],
  REVERSED: ['Undone', 'default'],
  STATEMENT_ROW: ['Statement row', 'info'],
};

const RECON: Record<ReconciliationStatus, [string, Color]> = {
  MATCHED: ['Matches', 'success'],
  QUANTITY_MISMATCH: ['Quantity differs', 'error'],
  MISSING_IN_LEDGER: ['Not in ledger', 'error'],
  MISSING_IN_STATEMENT: ['Not in statement', 'warning'],
  UNRESOLVED: ['Row not understood', 'warning'],
};

export function JobStatusChip({ status }: { status: ImportJobStatus }) {
  const [label, color] = JOB[status];
  return <Chip size="small" label={label} color={color} variant={color === 'default' ? 'outlined' : 'filled'} />;
}

export function RowStatusChip({ status }: { status: ImportRecordStatus }) {
  const [label, color] = ROW[status];
  return <Chip size="small" label={label} color={color} variant="outlined" />;
}

export function ReconStatusChip({ status }: { status: ReconciliationStatus }) {
  const [label, color] = RECON[status];
  return <Chip size="small" label={label} color={color} variant="outlined" />;
}

const PRESET: Record<ImportPreset, string> = {
  TEMPLATE: 'Template', ZERODHA_TRADEBOOK: 'Zerodha trade book', NUVAMA_PNL: 'Nuvama P&L report', GROWW_PNL: 'Groww P&L report',
  CAS_PDF: 'CAS (mutual funds)', CUSTOM: 'Custom spreadsheet', HOLDINGS_STATEMENT: 'Holdings statement',
};
export const presetLabel = (p: ImportPreset) => PRESET[p] ?? p;
