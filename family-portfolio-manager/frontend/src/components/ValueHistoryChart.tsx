import { Alert, Box, Card, CardContent, CardHeader, ToggleButton, ToggleButtonGroup, Typography, useTheme } from '@mui/material';
import { useMemo, useState } from 'react';
import { Area, CartesianGrid, ComposedChart, Legend, Line, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { api } from '../api/client';
import type { HistoryPoint, PortfolioHistory } from '../api/types';
import { formatDate, formatMoney, isoDate } from '../utils/format';
import { useApi } from '../utils/useApi';

const RANGES = { '1M': 1, '3M': 3, '6M': 6, '1Y': 12, '3Y': 36, All: 0 } as const;
type Range = keyof typeof RANGES;

const iso = (d: Date) => isoDate(d);
const compact = (v: number) => Math.abs(v) >= 1e7 ? `₹${(v / 1e7).toFixed(1)}Cr` : Math.abs(v) >= 1e5 ? `₹${(v / 1e5).toFixed(1)}L` : `₹${Math.round(v / 1000)}k`;

/**
 * Portfolio value over time from stored daily values. Value covers priced holdings only, so it is
 * compared with the cost of those same holdings; days with unpriced holdings are flagged, never
 * plotted as a drop to zero.
 */
export function ValueHistoryChart({ memberIds }: { memberIds: number[] }) {
  const theme = useTheme();
  const [range, setRange] = useState<Range>('1Y');
  const from = useMemo(() => {
    const months = RANGES[range];
    if (!months) return undefined;
    const d = new Date();
    d.setMonth(d.getMonth() - months);
    return iso(d);
  }, [range]);
  const history = useApi(() => api.get<PortfolioHistory>('/portfolio/history', {
    params: { memberIds: memberIds.length ? memberIds : undefined, from }, paramsSerializer: { indexes: null },
  }).then((r) => r.data), [memberIds.join(), from]);

  const data = (history.data?.points ?? []).map((p: HistoryPoint) => ({
    date: p.date,
    Value: Number(p.marketValueBase),
    'Cost of priced holdings': Number(p.marketValueBase) - Number(p.unrealizedPnlBase),
    total: Number(p.totalPnlBase),
    unpriced: p.unpricedPositions,
    complete: p.complete,
  }));
  const incompleteDays = data.filter((d) => !d.complete).length;

  return (
    <Card sx={{ mb: 2 }}>
      <CardHeader title="Value over time" subheader="End-of-day values on weekdays, from your ledger and stored prices"
                  action={<ToggleButtonGroup size="small" exclusive value={range} onChange={(_, v) => v && setRange(v)}>
                    {(Object.keys(RANGES) as Range[]).map((r) => <ToggleButton key={r} value={r}>{r}</ToggleButton>)}
                  </ToggleButtonGroup>} />
      <CardContent>
        {history.data?.updating && <Alert severity="info" sx={{ mb: 1 }}>Recent changes are still being applied to the history; it refreshes within a few minutes.</Alert>}
        {incompleteDays > 0 && (
          <Alert severity="warning" sx={{ mb: 1 }}>
            {incompleteDays} day(s) in this range include holdings without a price. On those days the value covers priced holdings only
            (compared with their cost). Common causes: shares credited before they started trading (IPO allotments, demergers dated with
            the original purchase), or price history not loaded yet (Platform → Market Data, for the person who runs the app). Hover a day to see how many holdings it affects.
          </Alert>)}
        {history.loading && !history.data ? <Typography color="text.secondary">Loading…</Typography> : !data.length ? (
          <Typography color="text.secondary">No history yet. It is built automatically a few minutes after transactions are recorded.</Typography>
        ) : (
          <Box sx={{ height: 300 }}>
            <ResponsiveContainer>
              <ComposedChart data={data} margin={{ left: 8, right: 8 }}>
                <CartesianGrid strokeDasharray="3 3" stroke={theme.palette.divider} vertical={false} />
                <XAxis dataKey="date" tickFormatter={(d: string) => formatDate(d)} minTickGap={40} stroke={theme.palette.text.secondary} />
                <YAxis tickFormatter={compact} width={70} stroke={theme.palette.text.secondary} />
                <Tooltip content={({ active, payload, label }) => {
                           if (!active || !payload?.length) return null;
                           const row = payload[0].payload as (typeof data)[number];
                           return (
                             <Box sx={{ bgcolor: 'background.paper', border: 1, borderColor: 'divider', p: 1, borderRadius: 1 }}>
                               <Typography variant="caption" color="text.secondary">{formatDate(label as string)}</Typography>
                               <Typography variant="body2">Value: {formatMoney(row.Value)}</Typography>
                               <Typography variant="body2">Cost of priced holdings: {formatMoney(row['Cost of priced holdings'])}</Typography>
                               <Typography variant="body2">Total P&L to date: {formatMoney(row.total)}</Typography>
                               {!row.complete && <Typography variant="caption" color="warning.main">{row.unpriced} holding(s) without a price</Typography>}
                             </Box>);
                         }} />
                <Legend />
                <Area type="monotone" dataKey="Value" stroke={theme.palette.primary.main} fill={theme.palette.primary.main} fillOpacity={0.15} dot={false} />
                <Line type="stepAfter" dataKey="Cost of priced holdings" stroke={theme.palette.text.secondary} strokeDasharray="5 4" dot={false} />
              </ComposedChart>
            </ResponsiveContainer>
          </Box>
        )}
      </CardContent>
    </Card>
  );
}
