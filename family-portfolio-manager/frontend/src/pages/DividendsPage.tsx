import { Button, Card, CardContent, CardHeader, Chip, Grid, Stack, Table, TableBody, TableCell, TableContainer, TableHead, TableRow,
  Typography, useTheme } from '@mui/material';
import DownloadIcon from '@mui/icons-material/DownloadOutlined';
import { useState } from 'react';
import { Bar, BarChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { api, download } from '../api/client';
import type { Dividends, FamilyMember } from '../api/types';
import { MemberScope } from '../components/MemberScope';
import { Money } from '../components/Money';
import { PageHeader } from '../components/PageHeader';
import { EmptyState, ErrorState, Loading } from '../components/States';
import { YearPicker } from '../components/YearPicker';
import { formatDate, formatMoney, formatPct, humanize } from '../utils/format';
import { useApi } from '../utils/useApi';

function Stat({ label, value, hint }: { label: string; value: React.ReactNode; hint?: string }) {
  return (
    <Card sx={{ height: '100%' }}><CardContent>
      <Typography variant="body2" color="text.secondary">{label}</Typography>
      <Typography sx={{ mt: 0.5, fontSize: 22, fontWeight: 700 }}>{value}</Typography>
      {hint && <Typography variant="caption" color="text.secondary">{hint}</Typography>}
    </CardContent></Card>
  );
}

export default function DividendsPage() {
  const theme = useTheme();
  const [scope, setScope] = useState<number[]>([]);
  const [fy, setFy] = useState<string>('');
  const params = { memberIds: scope.length ? scope : undefined, fy: fy || undefined };
  const members = useApi(() => api.get<FamilyMember[]>('/family-members').then((r) => r.data), []);
  const d = useApi(() => api.get<Dividends>('/reports/dividends', { params, paramsSerializer: { indexes: null } }).then((r) => r.data), [scope.join(), fy]);

  if (d.loading && !d.data) return <Loading />;
  if (d.error || !d.data) return <ErrorState message={d.error ?? 'Unavailable'} onRetry={d.reload} />;
  const x = d.data;
  return (
    <>
      <PageHeader title="Dividends" subtitle={`Dividend and IDCW income, ${x.financialYear} (April to March)`}
                  actions={<Stack direction="row" spacing={1} alignItems="center">
                    <YearPicker years={x.availableYears} value={x.financialYear} onChange={setFy} />
                    {members.data && <MemberScope members={members.data} value={scope} onChange={setScope} />}
                    <Button startIcon={<DownloadIcon />} onClick={() => download('/reports/dividends.csv', { ...params, fy: x.financialYear }, `dividends-${x.financialYear.replace(' ', '-')}.csv`)}>CSV</Button>
                  </Stack>} />
      {!x.rows.length ? <Card><EmptyState title={`No dividends recorded in ${x.financialYear}`} hint="Dividends come from imports (e.g. the Nuvama report) or manual DIVIDEND / IDCW entries." /></Card> : (<>
        <Grid container spacing={2} sx={{ mb: 2 }}>
          <Grid item xs={6} md={3}><Stat label="Gross income" value={formatMoney(x.gross)} hint={`${x.rows.length} payment(s)`} /></Grid>
          <Grid item xs={6} md={3}><Stat label="Tax deducted (TDS)" value={formatMoney(x.tds)} hint="Credit against your tax" /></Grid>
          <Grid item xs={6} md={3}><Stat label="Net received" value={formatMoney(x.net)} /></Grid>
          <Grid item xs={6} md={3}><Stat label="Paying investments" value={x.byInstrument.length} /></Grid>
        </Grid>
        <Grid container spacing={2} sx={{ mb: 2 }}>
          <Grid item xs={12} md={7}>
            <Card sx={{ height: '100%' }}>
              <CardHeader title="By month" subheader="Gross income" />
              <CardContent sx={{ height: 260 }}>
                <ResponsiveContainer>
                  <BarChart data={x.byMonth.map((m) => ({ name: m.label.split(' ')[0], gross: Number(m.gross) }))}>
                    <XAxis dataKey="name" stroke={theme.palette.text.secondary} />
                    <YAxis tickFormatter={(v: number) => `₹${v >= 1000 ? `${(v / 1000).toFixed(1)}k` : v}`} width={60} stroke={theme.palette.text.secondary} />
                    <Tooltip formatter={(v: number) => formatMoney(v)} />
                    <Bar dataKey="gross" name="Gross" fill={theme.palette.primary.main} radius={[4, 4, 0, 0]} />
                  </BarChart>
                </ResponsiveContainer>
              </CardContent>
            </Card>
          </Grid>
          <Grid item xs={12} md={5}>
            <Card sx={{ height: '100%' }}>
              <CardHeader title="By investment" />
              <TableContainer sx={{ maxHeight: 280 }}><Table size="small" stickyHeader>
                <TableHead><TableRow><TableCell>Investment</TableCell><TableCell align="right">Payments</TableCell><TableCell align="right">Gross</TableCell></TableRow></TableHead>
                <TableBody>{x.byInstrument.map((g) => (
                  <TableRow key={g.key}><TableCell>{g.label}</TableCell><TableCell align="right">{g.payments}</TableCell><TableCell align="right"><Money value={g.gross} /></TableCell></TableRow>))}
                </TableBody>
              </Table></TableContainer>
            </Card>
          </Grid>
        </Grid>
        {x.byMember.length > 1 && (
          <Card sx={{ mb: 2 }}><CardHeader title="By family member" />
            <TableContainer><Table size="small">
              <TableHead><TableRow><TableCell>Member</TableCell><TableCell align="right">Gross</TableCell><TableCell align="right">TDS</TableCell><TableCell align="right">Net</TableCell></TableRow></TableHead>
              <TableBody>{x.byMember.map((g) => (
                <TableRow key={g.key}><TableCell>{g.label}</TableCell><TableCell align="right"><Money value={g.gross} /></TableCell>
                  <TableCell align="right"><Money value={g.tds} /></TableCell><TableCell align="right"><Money value={g.net} /></TableCell></TableRow>))}
              </TableBody>
            </Table></TableContainer>
          </Card>)}
        <Card sx={{ mb: 2 }}><CardHeader title="Payments" />
          <TableContainer><Table size="small">
            <TableHead><TableRow><TableCell>Date</TableCell><TableCell>Investment</TableCell><TableCell>Member · account</TableCell><TableCell>Type</TableCell>
              <TableCell align="right">Gross</TableCell><TableCell align="right">TDS</TableCell><TableCell align="right">Net</TableCell></TableRow></TableHead>
            <TableBody>{x.rows.map((r) => (
              <TableRow key={r.transactionId}>
                <TableCell>{formatDate(r.date)}</TableCell><TableCell>{r.instrumentName}</TableCell><TableCell>{r.memberName} · {r.accountName}</TableCell>
                <TableCell>{humanize(r.type)}{r.reinvested && <Chip size="small" label="Reinvested" sx={{ ml: 1 }} />}</TableCell>
                <TableCell align="right"><Money value={r.gross} /></TableCell><TableCell align="right"><Money value={r.tds} /></TableCell><TableCell align="right"><Money value={r.net} /></TableCell>
              </TableRow>))}
            </TableBody>
          </Table></TableContainer>
        </Card>
      </>)}
      {x.yields.length > 0 && (
        <Card sx={{ mb: 2 }}><CardHeader title="Dividend yield" subheader="Income over the last 12 months, on what you paid and on today's value" />
          <TableContainer><Table size="small">
            <TableHead><TableRow><TableCell>Investment</TableCell><TableCell>Held by</TableCell><TableCell align="right">Last 12 months</TableCell>
              <TableCell align="right">Yield on cost</TableCell><TableCell align="right">Current yield</TableCell></TableRow></TableHead>
            <TableBody>{x.yields.map((y) => (
              <TableRow key={y.instrumentId}><TableCell>{y.instrumentName}</TableCell><TableCell>{y.memberName}</TableCell>
                <TableCell align="right"><Money value={y.incomeLast12Months} /></TableCell>
                <TableCell align="right">{y.yieldOnCostPct != null ? formatPct(y.yieldOnCostPct) : '—'}</TableCell>
                <TableCell align="right">{y.currentYieldPct != null ? formatPct(y.currentYieldPct) : '—'}</TableCell></TableRow>))}
            </TableBody>
          </Table></TableContainer>
        </Card>)}
      <Stack spacing={0.5}>{x.notes.map((n) => <Typography key={n} variant="caption" color="text.secondary">• {n}</Typography>)}</Stack>
    </>
  );
}
