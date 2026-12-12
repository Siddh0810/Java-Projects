import { Chip, Tooltip } from '@mui/material';
import type { DataQuality } from '../api/types';
import { formatDate } from '../utils/format';

const COLORS: Record<string, 'success' | 'info' | 'warning' | 'error' | 'default' | 'secondary'> = {
  LIVE: 'success', DELAYED: 'info', END_OF_DAY: 'info', LAST_KNOWN: 'warning', STALE: 'warning', MISSING: 'error', INVALID: 'error', MANUAL: 'secondary',
};

/** Shows the freshness/source of every valuation (spec test 14). */
export function QualityChip({ quality, date, provider }: { quality: DataQuality; date?: string; provider?: string }) {
  const label = quality === 'MISSING' ? 'No price' : quality.replace(/_/g, ' ').toLowerCase();
  return (
    <Tooltip title={quality === 'MISSING' ? 'No price recorded: excluded from market value' : `${provider ?? ''} · as of ${formatDate(date)}`}>
      <Chip size="small" variant="outlined" color={COLORS[quality] ?? 'default'} label={label} sx={{ textTransform: 'capitalize' }} />
    </Tooltip>
  );
}
