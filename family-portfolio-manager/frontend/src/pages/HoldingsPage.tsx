import { Box, Button, Card, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, Stack, Switch, Tab, Table, TableBody,
  TableCell, TableContainer, TableHead, TableRow, TableSortLabel, Tabs, TextField, Typography } from '@mui/material';
import { useMemo, useState } from 'react';
import { useParams, useSearchParams } from 'react-router-dom';
import { api } from '../api/client';
import type { Disposal, FamilyMember, Holding, Lot } from '../api/types';
import { MemberScope } from '../components/MemberScope';
import { Money, Pnl } from '../components/Money';
import { PageHeader } from '../components/PageHeader';
import { QualityChip } from '../components/QualityChip';
import { EmptyState, ErrorState, Loading } from '../components/States';
import { formatDate, formatQty, humanize, isoDate } from '../utils/format';
import { useApi } from '../utils/useApi';

const KINDS: Record<string, { title: string; assetType?: string }> = {
  stocks: { title: 'Stocks', assetType: 'STOCK' },
  'mutual-funds': { title: 'Mutual Funds', assetType: 'MUTUAL_FUND' },
  all: { title: 'All Holdings' },
};
type SortKey = 'instrumentName' | 'marketValueBase' | 'costBasisBase' | 'unrealizedPnlBase' | 'unrealizedPnlPct' | 'portfolioWeightPct';

export default function HoldingsPage() {
  const { kind = 'all' } = useParams();
  const [search] = useSearchParams();
  const cfg = KINDS[kind] ?? KINDS.all;
  const initialMember = search.get('member');
  const [scope, setScope] = useState<number[]>(initialMember ? [Number(initialMember)] : []);
  const [tab, setTab] = useState(0);
  const [includeClosed, setIncludeClosed] = useState(false);
  const [q, setQ] = useState('');
  const [sort, setSort] = useState<{ key: SortKey; dir: 'asc' | 'desc' }>({ key: 'marketValueBase', dir: 'desc' });
  const [lotsOf, setLotsOf] = useState<Holding | null>(null);
  const opts = { paramsSerializer: { indexes: null } };
  const members = useApi(() => api.get<FamilyMember[]>('/family-members').then((r) => r.data), []);
  const holdings = useApi(() => api.get<Holding[]>('/portfolio/holdings', { ...opts, params: {
    memberIds: scope.length ? scope : undefined, assetType: cfg.assetType, includeClosed } }).then((r) => r.data), [scope.join(), cfg.assetType, includeClosed]);

  const rows = useMemo(() => {
    const filtered = (holdings.data ?? []).filter((h) => !q || `${h.instrumentName} ${h.symbol ?? ''} ${h.schemeCode ?? ''}`.toLowerCase().includes(q.toLowerCase()));
    const val = (h: Holding) => h[sort.key] ?? (sort.key === 'instrumentName' ? '' : -Infinity);
    return [...filtered].sort((a, b) => {
      const x = val(a), y = val(b);
      const c = typeof x === 'string' ? x.localeCompare(String(y)) : Number(x) - Number(y);
      return sort.dir === 'asc' ? c : -c;
    });
  }, [holdings.data, q, sort]);

  const head = (key: SortKey, label: string, align: 'left' | 'right' = 'right') => (
    <TableCell align={align} sortDirection={sort.key === key ? sort.dir : false}>
      <TableSortLabel active={sort.key === key} direction={sort.key === key ? sort.dir : 'desc'}
                      onClick={() => setSort({ key, dir: sort.key === key && sort.dir === 'desc' ? 'asc' : 'desc' })}>{label}</TableSortLabel>
    </TableCell>
  );
  const isMf = cfg.assetType === 'MUTUAL_FUND';

  return (
    <>
      <PageHeader title={cfg.title} subtitle="Derived from the transaction ledger. Values in INR."
                  actions={members.data && <MemberScope members={members.data} value={scope} onChange={setScope} />} />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2 }}>
        <Tab label="Holdings" />
        <Tab label="Realized gains" />
      </Tabs>
      {tab === 0 ? (<>
        <Stack direction="row" spacing={2} sx={{ mb: 2 }} alignItems="center">
          <TextField size="small" label="Search" value={q} onChange={(e) => setQ(e.target.value)} />
          <FormControlLabel control={<Switch checked={includeClosed} onChange={(e) => setIncludeClosed(e.target.checked)} />} label="Show closed positions" />
        </Stack>
        <Card>
          {holdings.loading ? <Loading /> : holdings.error ? <ErrorState message={holdings.error} onRetry={holdings.reload} /> : !rows.length ? (
            <EmptyState title="No holdings" hint="Holdings appear automatically when you record purchase transactions." />
          ) : (
            <TableContainer>
              <Table size="small">
                <TableHead>
                  <TableRow>
                    {head('instrumentName', isMf ? 'Fund' : 'Investment', 'left')}
                    <TableCell>Member · Account</TableCell>
                    <TableCell align="right">{isMf ? 'Units' : 'Qty'}</TableCell>
                    <TableCell align="right">{isMf ? 'Avg NAV' : 'Avg cost'}</TableCell>
                    <TableCell align="right">{isMf ? 'Latest NAV' : 'Price'}</TableCell>
                    {head('costBasisBase', 'Invested')}
                    {head('marketValueBase', 'Current value')}
                    {head('unrealizedPnlBase', 'Unrealized P&L')}
                    <TableCell align="right">Realized</TableCell>
                    <TableCell align="right">Income</TableCell>
                    {head('portfolioWeightPct', 'Weight')}
                    <TableCell>Price status</TableCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  {rows.map((h) => (
                    <TableRow key={h.holdingId} hover sx={{ cursor: 'pointer' }} onClick={() => setLotsOf(h)}>
                      <TableCell>
                        <Typography fontWeight={600}>{h.instrumentName}</Typography>
                        <Typography variant="caption" color="text.secondary">
                          {h.symbol ? `${h.symbol}${h.exchange ? ' · ' + h.exchange : ''}` : h.schemeCode ? `AMFI ${h.schemeCode}` : ''}
                          {h.category ? ` · ${humanize(h.category)}` : h.sector ? ` · ${h.sector}` : ''}
                          {!cfg.assetType && ` · ${humanize(h.assetType)}`}
                        </Typography>
                      </TableCell>
                      <TableCell>{h.memberName}<Typography variant="caption" display="block" color="text.secondary">{h.accountName}</Typography></TableCell>
                      <TableCell align="right">{formatQty(h.quantity)}</TableCell>
                      <TableCell align="right"><Money value={h.averageCost} currency={h.currency} /></TableCell>
                      <TableCell align="right"><Money value={h.price} currency={h.currency} /></TableCell>
                      <TableCell align="right"><Money value={h.costBasisBase} /></TableCell>
                      <TableCell align="right"><Money value={h.marketValueBase} /></TableCell>
                      <TableCell align="right">{h.unrealizedPnlBase === undefined || h.unrealizedPnlBase === null ? '—' : <Pnl value={h.unrealizedPnlBase} pct={h.unrealizedPnlPct} />}</TableCell>
                      <TableCell align="right"><Pnl value={h.realizedPnlBase} /></TableCell>
                      <TableCell align="right"><Money value={h.incomeBase} /></TableCell>
                      <TableCell align="right">{h.portfolioWeightPct !== undefined && h.portfolioWeightPct !== null ? `${h.portfolioWeightPct}%` : '—'}</TableCell>
                      <TableCell>{h.valuationStatus === 'CLOSED' ? 'Closed' : <QualityChip quality={h.priceQuality} date={h.priceDate} provider={h.priceProvider} />}</TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </TableContainer>
          )}
        </Card>
      </>) : <RealizedGains scope={scope} assetType={cfg.assetType} />}
      {lotsOf && <LotsDialog holding={lotsOf} onClose={() => setLotsOf(null)} />}
    </>
  );
}

function LotsDialog({ holding, onClose }: { holding: Holding; onClose: () => void }) {
  const lots = useApi(() => api.get<Lot[]>(`/portfolio/holdings/${holding.holdingId}/lots`).then((r) => r.data), [holding.holdingId]);
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{holding.instrumentName} · acquisition lots</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          Sales and redemptions consume the oldest lots first (FIFO). Bonus lots have zero cost; transferred and merged lots keep their original dates.
        </Typography>
        {lots.loading ? <Loading /> : lots.error ? <ErrorState message={lots.error} /> : (
          <TableContainer><Table size="small">
            <TableHead><TableRow><TableCell>Acquired</TableCell><TableCell>Origin</TableCell><TableCell align="right">Original qty</TableCell>
              <TableCell align="right">Remaining qty</TableCell><TableCell align="right">Original cost</TableCell><TableCell align="right">Remaining cost (INR)</TableCell><TableCell>Txn</TableCell></TableRow></TableHead>
            <TableBody>
              {lots.data?.map((l) => (
                <TableRow key={l.id} sx={{ opacity: l.remainingQuantity === 0 ? 0.5 : 1 }}>
                  <TableCell>{formatDate(l.acquiredOn)}</TableCell><TableCell>{humanize(l.origin)}</TableCell>
                  <TableCell align="right">{formatQty(l.originalQuantity)}</TableCell><TableCell align="right">{formatQty(l.remainingQuantity)}</TableCell>
                  <TableCell align="right"><Money value={l.originalCost} currency={holding.currency} /></TableCell>
                  <TableCell align="right"><Money value={l.remainingCostBase} /></TableCell><TableCell>#{l.sourceTransactionId}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table></TableContainer>
        )}
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  );
}

function RealizedGains({ scope, assetType }: { scope: number[]; assetType?: string }) {
  const fyStart = (() => { const d = new Date(); const y = d.getMonth() >= 3 ? d.getFullYear() : d.getFullYear() - 1; return `${y}-04-01`; })();
  const [from, setFrom] = useState(fyStart);
  const [to, setTo] = useState(isoDate());
  const data = useApi(() => api.get<Disposal[]>('/portfolio/realized', { params: { memberIds: scope.length ? scope : undefined, from, to },
    paramsSerializer: { indexes: null } }).then((r) => r.data), [scope.join(), from, to]);
  const rows = (data.data ?? []).filter((d) => !assetType || d.assetType === assetType);
  const total = rows.reduce((s, d) => s + Number(d.realizedPnlBase), 0);
  return (
    <>
      <Stack direction="row" spacing={2} sx={{ mb: 2 }} alignItems="center">
        <TextField size="small" type="date" label="From" InputLabelProps={{ shrink: true }} value={from} onChange={(e) => setFrom(e.target.value)} />
        <TextField size="small" type="date" label="To" InputLabelProps={{ shrink: true }} value={to} onChange={(e) => setTo(e.target.value)} />
        <Box sx={{ flexGrow: 1 }} />
        <Typography>Total realized: <Pnl value={total} /></Typography>
      </Stack>
      <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mb: 1 }}>
        Lot-level FIFO matching. Cost includes purchase charges; proceeds are net of sale charges. Verify against broker / RTA capital-gains statements.
        Tax classification (STCG/LTCG, grandfathering) comes with the capital gains report in Phase 7.
      </Typography>
      <Card>
        {data.loading ? <Loading /> : data.error ? <ErrorState message={data.error} /> : !rows.length ? <EmptyState title="No realized gains in this period" /> : (
          <TableContainer><Table size="small">
            <TableHead><TableRow><TableCell>Investment</TableCell><TableCell>Acquired</TableCell><TableCell>Sold</TableCell><TableCell align="right">Days held</TableCell>
              <TableCell align="right">Qty</TableCell><TableCell align="right">Cost</TableCell><TableCell align="right">Proceeds</TableCell><TableCell align="right">Gain / loss</TableCell></TableRow></TableHead>
            <TableBody>{rows.map((d) => (
              <TableRow key={d.id}>
                <TableCell>{d.instrumentName}</TableCell><TableCell>{formatDate(d.acquiredOn)}</TableCell><TableCell>{formatDate(d.disposedOn)}</TableCell>
                <TableCell align="right">{d.holdingPeriodDays}</TableCell><TableCell align="right">{formatQty(d.quantity)}</TableCell>
                <TableCell align="right"><Money value={d.costBase} /></TableCell><TableCell align="right"><Money value={d.proceedsBase} /></TableCell>
                <TableCell align="right"><Pnl value={d.realizedPnlBase} /></TableCell>
              </TableRow>))}
            </TableBody>
          </Table></TableContainer>
        )}
      </Card>
    </>
  );
}
