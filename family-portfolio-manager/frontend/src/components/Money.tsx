import { Box, Typography, TypographyProps } from '@mui/material';
import ArrowDropUpIcon from '@mui/icons-material/ArrowDropUp';
import ArrowDropDownIcon from '@mui/icons-material/ArrowDropDown';
import { direction, formatMoney, formatPct } from '../utils/format';

/** Gain/loss with colour AND an arrow symbol plus sign, so colour is never the only cue. */
export function Pnl({ value, pct, variant = 'body2' }: { value?: number | null; pct?: number | null; variant?: TypographyProps['variant'] }) {
  const d = direction(value);
  const color = d === 'up' ? 'success.main' : d === 'down' ? 'error.main' : 'text.secondary';
  return (
    <Box component="span" sx={{ display: 'inline-flex', alignItems: 'center', color, whiteSpace: 'nowrap' }}
         aria-label={d === 'up' ? 'gain' : d === 'down' ? 'loss' : undefined}>
      {d === 'up' && <ArrowDropUpIcon fontSize="small" />}
      {d === 'down' && <ArrowDropDownIcon fontSize="small" />}
      <Typography component="span" variant={variant} sx={{ fontWeight: 600, fontVariantNumeric: 'tabular-nums' }}>
        {value !== null && value !== undefined && value > 0 ? '+' : ''}{formatMoney(value)}
        {pct !== undefined && pct !== null && ` (${formatPct(pct)})`}
      </Typography>
    </Box>
  );
}

export function Money({ value, currency }: { value?: number | null; currency?: string }) {
  return <Box component="span" sx={{ fontVariantNumeric: 'tabular-nums', whiteSpace: 'nowrap' }}>{formatMoney(value, currency)}</Box>;
}
