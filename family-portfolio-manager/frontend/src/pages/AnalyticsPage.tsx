import { Alert, Box, Card, CardContent, CardHeader, Chip, FormControlLabel, Grid, Stack, Switch, Table, TableBody, TableCell, TableContainer,
  TableHead, TableRow, TableSortLabel, Tooltip, Typography, useTheme } from '@mui/material';
import { useMemo, useState } from 'react';
import { Bar, BarChart, Cell, LabelList, ResponsiveContainer, XAxis, YAxis } from 'recharts';
import { api } from '../api/client';
import type { FamilyMember, HoldingReturn, Returns } from '../api/types';
import { MemberScope } from '../components/MemberScope';
import { Money, Pnl } from '../components/Money';
import { PageHeader } from '../components/PageHeader';
import { ErrorState, Loading } from '../components/States';
import { formatDate, formatPct, humanize } from '../utils/format';
import { useApi } from '../utils/useApi';

/** An XIRR value, or "unavailable" with the reason on hover. Never shown as 0%. */
function Rate({ value, reason, strong }: { value?: number | null; reason?: string | null; strong?: boolean }) {
  if (value === undefined || value === null) {
    return <Tooltip title={reason ?? 'Not available'}><Typography component="span" variant="body2" color="text.secondary" sx={{ cursor: 'help' }}>unavailable</Typography></Tooltip>;
  }
  return <Typography component="span" fontWeight={strong ? 700 : 500} color={value >= 0 ? 'success.main' : 'error.main'}>{formatPct(value)}</Typography>;
}

function Stat({ label, children, hint }: { label: string; children: React.ReactNode; hint?: string }) {
  return (
    <Card sx={{ height: '100%' }}><CardContent>
      <Typography variant="body2" color="text.secondary">{label}</Typography>
      <Box sx={{ mt: 0.5, fontSize: 22, fontWeight: 700 }}>{children}</Box>
      {hint && <Typography variant="caption" color="text.secondary">{hint}</Typography>}
    </CardContent></Card>
  );
}

type SortKey = 'xirr' | 'absoluteReturnPct' | 'gain' | 'days' | 'instrumentName';

export default function AnalyticsPage() {
  const theme = useTheme();
  const [scope, setScope] = useState<number[]>([]);
  const [showClosed, setShowClosed] = useState(false);
  const [sort, setSort] = useState<{ key: SortKey; desc: boolean }>({ key: 'gain', desc: true });
  const members = useApi(() => api.get<FamilyMember[]>('/family-members').then((r) => r.data), []);
  const r = useApi(() => api.get<Returns>('/analytics/returns', {
    params: { memberIds: scope.length ? scope : undefined, detail: true }, paramsSerializer: { indexes: null },
  }).then((x) => x.data), [scope.join()]);

  const holdings = useMemo(() => {
    const list = (r.data?.holdings ?? []).filter((h) => showClosed || h.open);
    const v = (h: HoldingReturn) => sort.key === 'instrumentName' ? h.instrumentName : (h[sort.key] as number | undefined) ?? -Infinity;
    return [...list].sort((a, b) => {
      const x = v(a), y = v(b);
      const c = typeof x === 'string' ? x.localeCompare(y as string) : (x as number) - (y as number);
      return sort.desc ? -c : c;
    });
  }, [r.data, showClosed, sort]);

  if (r.loading && !r.data) return <Loading />;
  if (r.error || !r.data) return <ErrorState message={r.error ?? 'Unavailable'} onRetry={r.reload} />;
  const d = r.data;
  const chart = [
    { name: 'Your portfolio', value: d.xirr ?? null, mine: true },
    ...d.benchmarks.map((b) => ({ name: b.name, value: b.xirr ?? null, mine: false })),
  ].filter((x) => x.value !== null) as { name: string; value: number; mine: boolean }[];
  const head = (key: SortKey, label: string, align: 'left' | 'right' = 'right') => (
    <TableCell align={align} sortDirection={sort.key === key ? (sort.desc ? 'desc' : 'asc') : false}>
      <TableSortLabel active={sort.key === key} direction={sort.desc ? 'desc' : 'asc'}
                      onClick={() => setSort((s) => ({ key, desc: s.key === key ? !s.desc : true }))}>{label}</TableSortLabel>
    </TableCell>
  );

  return (
    <>
      <PageHeader title="Analytics" subtitle={`Returns on your money from the ledger${d.since ? ` since ${formatDate(d.since)}` : ''}, valued ${formatDate(d.asOf)}`}
                  actions={members.data && <MemberScope members={members.data} value={scope} onChange={setScope} />} />
      {d.unpricedHoldings > 0 && <Alert severity="warning" sx={{ mb: 2 }}>{d.unpricedHoldings} holding(s) have no price, so today's value and the XIRR cannot be computed. The person who runs the app can see why under Platform → Market Data; a family administrator can price a security only your family holds under Family admin → Manual Prices.</Alert>}

      <Grid container spacing={2} sx={{ mb: 2 }}>
        <Grid item xs={6} md={3}><Stat label="Your return (XIRR)" hint="Annual, money-weighted"><Rate value={d.xirr} reason={d.reason} strong /></Stat></Grid>
        <Grid item xs={6} md={3}><Stat label="Money put in" hint="Purchases, fees and taxes"><Money value={d.moneyIn} /></Stat></Grid>
        <Grid item xs={6} md={3}><Stat label="Money taken out" hint="Sale proceeds and dividends"><Money value={d.moneyOut} /></Stat></Grid>
        <Grid item xs={6} md={3}><Stat label="Gain" hint="Taken out + value today − put in"><Pnl value={d.gain} variant="h6" /></Stat></Grid>
      </Grid>

      <Grid container spacing={2} sx={{ mb: 2 }}>
        <Grid item xs={12} md={6}>
          <Card sx={{ height: '100%' }}>
            <CardHeader title="Against the market" subheader="If every rupee had gone into the index on the same days" />
            <CardContent>
              <TableContainer><Table size="small">
                <TableHead><TableRow><TableCell>Index</TableCell><TableCell align="right">Value today</TableCell><TableCell align="right">XIRR</TableCell><TableCell align="right">You vs index</TableCell></TableRow></TableHead>
                <TableBody>
                  <TableRow sx={{ '& td': { fontWeight: 600 } }}>
                    <TableCell>Your portfolio</TableCell><TableCell align="right"><Money value={d.currentValue} /></TableCell>
                    <TableCell align="right"><Rate value={d.xirr} reason={d.reason} /></TableCell><TableCell />
                  </TableRow>
                  {d.benchmarks.map((b) => (
                    <TableRow key={b.symbol}>
                      <TableCell>{b.name}<Typography component="span" variant="caption" color="text.secondary"> · {b.symbol}</Typography></TableCell>
                      <TableCell align="right">{b.valueToday != null ? <Money value={b.valueToday} /> : '—'}</TableCell>
                      <TableCell align="right"><Rate value={b.xirr} reason={b.reason} /></TableCell>
                      <TableCell align="right">{d.xirr != null && b.xirr != null
                        ? <Typography component="span" variant="body2" color={d.xirr - b.xirr >= 0 ? 'success.main' : 'error.main'}>
                            {d.xirr - b.xirr >= 0 ? '+' : ''}{(d.xirr - b.xirr).toFixed(2)} pts</Typography> : '—'}</TableCell>
                    </TableRow>))}
                </TableBody>
              </Table></TableContainer>
              <Typography variant="caption" color="text.secondary" display="block" sx={{ mt: 1 }}>
                Indices are tracked through NSE-listed index ETFs (e.g. NIFTYBEES for Nifty 50), so they include the fund's small expense ratio.
                Your figures include the brokerage and taxes you paid; the index figures do not.
              </Typography>
            </CardContent>
          </Card>
        </Grid>
        <Grid item xs={12} md={6}>
          <Card sx={{ height: '100%' }}>
            <CardHeader title="Annual return compared" subheader="XIRR on the same cash flows" />
            <CardContent sx={{ height: 260 }}>
              {chart.length < 2 ? <Typography color="text.secondary">Shown once your return and at least one index can be computed.</Typography> : (
                <ResponsiveContainer>
                  <BarChart data={chart} layout="vertical" margin={{ left: 20, right: 56 }}>
                    <XAxis type="number" tickFormatter={(v: number) => `${v}%`} stroke={theme.palette.text.secondary} />
                    <YAxis type="category" dataKey="name" width={130} stroke={theme.palette.text.secondary} />
                    <Bar dataKey="value" radius={[0, 4, 4, 0]}>
                      {chart.map((c) => <Cell key={c.name} fill={c.mine ? theme.palette.primary.main : theme.palette.text.disabled} />)}
                      <LabelList dataKey="value" position="right" formatter={(v: number) => `${v.toFixed(1)}%`} fill={theme.palette.text.primary} />
                    </Bar>
                  </BarChart>
                </ResponsiveContainer>
              )}
            </CardContent>
          </Card>
        </Grid>
      </Grid>

      {d.byMember.length > 1 && (
        <Card sx={{ mb: 2 }}>
          <CardHeader title="By family member" subheader="Transfers between members count as money in/out for each member" />
          <TableContainer><Table size="small">
            <TableHead><TableRow><TableCell>Member</TableCell><TableCell align="right">Put in</TableCell><TableCell align="right">Taken out</TableCell>
              <TableCell align="right">Value today</TableCell><TableCell align="right">Gain</TableCell><TableCell align="right">XIRR</TableCell></TableRow></TableHead>
            <TableBody>{d.byMember.map((m) => (
              <TableRow key={m.memberId}>
                <TableCell>{m.name}</TableCell><TableCell align="right"><Money value={m.moneyIn} /></TableCell><TableCell align="right"><Money value={m.moneyOut} /></TableCell>
                <TableCell align="right"><Money value={m.currentValue} /></TableCell><TableCell align="right"><Pnl value={m.gain} /></TableCell>
                <TableCell align="right"><Rate value={m.xirr} reason={m.reason} /></TableCell>
              </TableRow>))}
            </TableBody>
          </Table></TableContainer>
        </Card>
      )}

      <Card sx={{ mb: 2 }}>
        <CardHeader title="By holding" action={<FormControlLabel control={<Switch checked={showClosed} onChange={(e) => setShowClosed(e.target.checked)} />} label="Include sold" />} />
        <TableContainer><Table size="small">
          <TableHead><TableRow>
            {head('instrumentName', 'Investment', 'left')}<TableCell>Member · account</TableCell>{head('days', 'Held since')}
            <TableCell align="right">Put in</TableCell><TableCell align="right">Taken out</TableCell><TableCell align="right">Value today</TableCell>
            {head('gain', 'Gain')}{head('absoluteReturnPct', 'Return')}{head('xirr', 'XIRR')}
          </TableRow></TableHead>
          <TableBody>{holdings.map((h) => (
            <TableRow key={h.holdingId} hover>
              <TableCell>{h.instrumentName}{!h.open && <Chip size="small" label="Sold" sx={{ ml: 1 }} />}
                <Typography component="span" variant="caption" color="text.secondary"> · {humanize(h.assetType)}</Typography></TableCell>
              <TableCell>{h.memberName} · {h.accountName}</TableCell>
              <TableCell align="right">{formatDate(h.since)}<Typography variant="caption" color="text.secondary" display="block">{h.days} days</Typography></TableCell>
              <TableCell align="right"><Money value={h.moneyIn} /></TableCell><TableCell align="right"><Money value={h.moneyOut} /></TableCell>
              <TableCell align="right">{h.open ? <Money value={h.currentValue} /> : '—'}</TableCell>
              <TableCell align="right"><Pnl value={h.gain} /></TableCell>
              <TableCell align="right">{h.absoluteReturnPct != null ? formatPct(h.absoluteReturnPct) : '—'}</TableCell>
              <TableCell align="right">{h.days < 365 && h.xirr != null
                ? <Tooltip title="Annualised from less than a year; the return column is more telling"><span><Rate value={h.xirr} reason={h.reason} />*</span></Tooltip>
                : <Rate value={h.xirr} reason={h.reason} />}</TableCell>
            </TableRow>))}
            {!holdings.length && <TableRow><TableCell colSpan={9}>No holdings in this view.</TableCell></TableRow>}
          </TableBody>
        </Table></TableContainer>
      </Card>
      <Stack spacing={0.5}>{d.notes.map((n) => <Typography key={n} variant="caption" color="text.secondary">• {n}</Typography>)}</Stack>
    </>
  );
}
