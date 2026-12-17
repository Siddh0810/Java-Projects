import { Alert, Box, Card, CardContent, CardHeader, Grid, List, ListItem, ListItemText, Stack, Typography, useTheme } from '@mui/material';
import { useState } from 'react';
import { Bar, BarChart, Cell, Legend, Pie, PieChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { api } from '../api/client';
import type { DayChange, FamilyMember, Returns, Holding, Page, PortfolioSummary, Transaction } from '../api/types';
import { ValueHistoryChart } from '../components/ValueHistoryChart';
import { MemberScope } from '../components/MemberScope';
import { Money, Pnl } from '../components/Money';
import { PageHeader } from '../components/PageHeader';
import { EmptyState, ErrorState, Loading } from '../components/States';
import { formatDate, formatMoney, formatPct, humanize } from '../utils/format';
import { useApi } from '../utils/useApi';

const PALETTE = ['#0f766e', '#4338ca', '#c2410c', '#a16207', '#be185d', '#0369a1', '#4d7c0f', '#6b7280'];

function Stat({ label, children, hint }: { label: string; children: React.ReactNode; hint?: string }) {
  return (
    <Card sx={{ height: '100%' }}>
      <CardContent>
        <Typography variant="body2" color="text.secondary">{label}</Typography>
        <Box sx={{ mt: 0.5, fontSize: 22, fontWeight: 700 }}>{children}</Box>
        {hint && <Typography variant="caption" color="text.secondary">{hint}</Typography>}
      </CardContent>
    </Card>
  );
}

export default function DashboardPage() {
  const theme = useTheme();
  const [scope, setScope] = useState<number[]>([]);
  const params = { memberIds: scope.length ? scope : undefined };
  const opts = { params, paramsSerializer: { indexes: null } };
  const members = useApi(() => api.get<FamilyMember[]>('/family-members').then((r) => r.data), []);
  const summary = useApi(() => api.get<PortfolioSummary>('/portfolio/summary', opts).then((r) => r.data), [scope.join()]);
  const holdings = useApi(() => api.get<Holding[]>('/portfolio/holdings', opts).then((r) => r.data), [scope.join()]);
  const returns = useApi(() => api.get<Returns>('/analytics/returns', opts).then((r) => r.data), [scope.join()]);
  const day = useApi(() => api.get<DayChange>('/portfolio/day-change', opts).then((r) => r.data), [scope.join()]);
  const recent = useApi(() => api.get<Page<Transaction>>('/transactions', { ...opts, params: { ...params, size: 6 } }).then((r) => r.data.content), [scope.join()]);

  if (summary.loading || members.loading) return <Loading />;
  if (summary.error) return <ErrorState message={summary.error} onRetry={summary.reload} />;
  const s = summary.data!;
  if (members.data?.length === 0) {
    return (<><PageHeader title="Dashboard" />
      <Card><EmptyState title="Welcome to Family Wealth Manager" hint="Add family members, then their accounts and transactions. Every figure here is derived from your transaction ledger." /></Card></>);
  }

  const ranked = (holdings.data ?? []).filter((h) => h.unrealizedPnlPct !== undefined && h.unrealizedPnlPct !== null)
    .sort((a, b) => (b.unrealizedPnlPct ?? 0) - (a.unrealizedPnlPct ?? 0));
  const allocation = s.byAssetType.filter((b) => b.marketValueBase > 0).map((b) => ({ name: humanize(b.label), value: Number(b.marketValueBase) }));
  const byMember = s.byMember.map((b) => ({ name: b.label, Invested: Number(b.costBasisBase), Value: Number(b.marketValueBase) }));
  const concentration = (holdings.data ?? []).filter((h) => (h.portfolioWeightPct ?? 0) >= 20);

  return (
    <>
      <PageHeader title="Dashboard" subtitle={`Values in ${s.baseCurrency} · calculated ${new Date(s.calculatedAt).toLocaleString('en-IN')}`}
                  actions={members.data && <MemberScope members={members.data} value={scope} onChange={setScope} />} />
      {!s.valuationComplete && s.openHoldings > 0 && (
        <Alert severity="warning" sx={{ mb: 2 }}>
          {s.unpricedHoldings} of {s.openHoldings} holdings have no price yet, so market value and unrealized P&L cover only priced holdings.
          The person who runs the app can see why under Platform → Market Data (usually a price source that is not set up). A family administrator can enter a price for a security only your family holds under Family admin → Manual Prices.
        </Alert>
      )}
      {s.staleHoldings > 0 && <Alert severity="info" sx={{ mb: 2 }}>{s.staleHoldings} holding(s) use stale prices.</Alert>}

      <Grid container spacing={2} sx={{ mb: 2 }}>
        <Grid item xs={6} md={3}><Stat label="Invested (cost basis)" hint={`${s.openHoldings} open holdings`}><Money value={s.investedCostBase} /></Stat></Grid>
        <Grid item xs={6} md={3}><Stat label="Current market value" hint={s.valuationComplete ? 'All holdings priced' : `${s.pricedHoldings} priced`}><Money value={s.pricedHoldings ? s.marketValueBase : null} /></Stat></Grid>
        <Grid item xs={6} md={3}><Stat label="Unrealized P&L"><Pnl value={s.pricedHoldings ? s.unrealizedPnlBase : null} pct={s.unrealizedPnlPct} variant="h6" /></Stat></Grid>
        <Grid item xs={6} md={3}><Stat label="Realized P&L (FIFO)"><Pnl value={s.realizedPnlBase} variant="h6" /></Stat></Grid>
        <Grid item xs={6} md={3}><Stat label="Dividend / IDCW income" hint={`TDS ${formatMoney(s.taxesWithheldBase)}`}><Money value={s.incomeBase} /></Stat></Grid>
        <Grid item xs={6} md={3}><Stat label="Charges expensed"><Money value={s.expensedChargesBase} /></Stat></Grid>
        <Grid item xs={6} md={3}><Stat label="Total P&L" hint="Unrealized + realized + income − charges"><Pnl value={s.totalPnlBase} variant="h6" /></Stat></Grid>
        <Grid item xs={6} md={3}>
          <Stat label="Return (XIRR)" hint={returns.data?.xirr != null ? 'Annual, on your money · details in Analytics' : returns.data?.reason}>
            {returns.loading && !returns.data ? <Typography color="text.secondary">…</Typography>
              : returns.data?.xirr != null
                ? <Typography variant="h6" fontWeight={700} color={returns.data.xirr >= 0 ? 'success.main' : 'error.main'}>{returns.data.xirr >= 0 ? '▲ ' : '▼ '}{formatPct(returns.data.xirr)}</Typography>
              : <Typography color="text.secondary">Unavailable</Typography>}
          </Stat>
        </Grid>
        <Grid item xs={6} md={3}>
          <Stat label={day.data ? `Change since ${formatDate(day.data.previousDate)}` : "Today's change"}
                hint={day.data?.note ?? (day.data ? 'At current prices' : undefined)}>
            {day.loading && !day.data ? <Typography color="text.secondary">…</Typography>
              : day.error ? <Typography color="text.secondary" variant="body2">Unavailable</Typography>
              : <Pnl value={day.data?.changeBase} pct={day.data?.changePct} variant="h6" />}
          </Stat>
        </Grid>
      </Grid>

      <ValueHistoryChart memberIds={scope} />

      <Grid container spacing={2}>
        <Grid item xs={12} md={5}>
          <Card sx={{ height: '100%' }}>
            <CardHeader title="Asset allocation" subheader="By current market value" />
            <CardContent sx={{ height: 280 }}>
              {allocation.length ? (
                <ResponsiveContainer>
                  <PieChart>
                    <Pie data={allocation} dataKey="value" nameKey="name" innerRadius={60} outerRadius={100} paddingAngle={2}>
                      {allocation.map((_, i) => <Cell key={i} fill={PALETTE[i % PALETTE.length]} />)}
                    </Pie>
                    <Tooltip formatter={(v: number) => formatMoney(v)} />
                    <Legend />
                  </PieChart>
                </ResponsiveContainer>
              ) : <Typography color="text.secondary">Allocation appears once holdings are priced.</Typography>}
            </CardContent>
          </Card>
        </Grid>
        <Grid item xs={12} md={7}>
          <Card sx={{ height: '100%' }}>
            <CardHeader title="Family member comparison" subheader="Invested vs current value" />
            <CardContent sx={{ height: 280 }}>
              <ResponsiveContainer>
                <BarChart data={byMember}>
                  <XAxis dataKey="name" stroke={theme.palette.text.secondary} />
                  <YAxis stroke={theme.palette.text.secondary} tickFormatter={(v) => `₹${(v / 100000).toFixed(1)}L`} width={70} />
                  <Tooltip formatter={(v: number) => formatMoney(v)} />
                  <Legend />
                  <Bar dataKey="Invested" fill={PALETTE[1]} radius={[4, 4, 0, 0]} />
                  <Bar dataKey="Value" fill={PALETTE[0]} radius={[4, 4, 0, 0]} />
                </BarChart>
              </ResponsiveContainer>
            </CardContent>
          </Card>
        </Grid>

        <Grid item xs={12} md={6}>
          <Card><CardHeader title="Top performers" subheader="Unrealized return on priced holdings" />
            <List dense>{ranked.slice(0, 5).map((h) => (
              <ListItem key={h.holdingId} secondaryAction={<Pnl value={h.unrealizedPnlBase} pct={h.unrealizedPnlPct} />}>
                <ListItemText primary={h.instrumentName} secondary={`${h.memberName} · ${h.accountName}`} />
              </ListItem>))}
              {!ranked.length && <ListItem><ListItemText secondary="No priced holdings yet" /></ListItem>}
            </List>
          </Card>
        </Grid>
        <Grid item xs={12} md={6}>
          <Card><CardHeader title="Bottom performers" />
            <List dense>{(ranked.length > 5 ? ranked.slice(-5).reverse() : []).map((h) => (
              <ListItem key={h.holdingId} secondaryAction={<Pnl value={h.unrealizedPnlBase} pct={h.unrealizedPnlPct} />}>
                <ListItemText primary={h.instrumentName} secondary={`${h.memberName} · ${h.accountName}`} />
              </ListItem>))}
              {ranked.length <= 5 && <ListItem><ListItemText secondary="Shown once more than five holdings are priced" /></ListItem>}
            </List>
          </Card>
        </Grid>

        <Grid item xs={12} md={6}>
          <Card><CardHeader title="Recent transactions" />
            <List dense>{(recent.data ?? []).map((t) => (
              <ListItem key={t.id} secondaryAction={<Money value={t.netAmount} currency={t.currency} />}>
                <ListItemText primary={`${humanize(t.type)} · ${t.instrumentName ?? 'Cash'}`} secondary={formatDate(t.tradeDate)} />
              </ListItem>))}
              {!recent.data?.length && <ListItem><ListItemText secondary="No transactions yet" /></ListItem>}
            </List>
          </Card>
        </Grid>
        <Grid item xs={12} md={6}>
          <Card><CardHeader title="Concentration & notes" />
            <CardContent>
              <Stack spacing={1}>
                {concentration.map((h) => (
                  <Alert key={h.holdingId} severity="info" variant="outlined">
                    {h.instrumentName} is {formatPct(h.portfolioWeightPct)} of the priced portfolio. This is an observation, not a recommendation.
                  </Alert>
                ))}
                {s.notes.map((n) => <Typography key={n} variant="body2" color="text.secondary">• {n}</Typography>)}
              </Stack>
            </CardContent>
          </Card>
        </Grid>
      </Grid>
    </>
  );
}
