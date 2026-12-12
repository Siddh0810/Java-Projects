import { Alert, Button, Card, CardContent, CardHeader, Chip, Grid, Stack, Table, TableBody, TableCell, TableContainer, TableHead, TableRow,
  Tooltip, Typography } from '@mui/material';
import DownloadIcon from '@mui/icons-material/DownloadOutlined';
import WarningIcon from '@mui/icons-material/WarningAmberOutlined';
import { useState } from 'react';
import { Link as RouterLink } from 'react-router-dom';
import { api, download } from '../api/client';
import type { CapitalGains, FamilyMember, GainTerm } from '../api/types';
import { MemberScope } from '../components/MemberScope';
import { Money, Pnl } from '../components/Money';
import { PageHeader } from '../components/PageHeader';
import { EmptyState, ErrorState, Loading } from '../components/States';
import { YearPicker } from '../components/YearPicker';
import { formatDate, formatQty } from '../utils/format';
import { useApi } from '../utils/useApi';

const TERM: Record<GainTerm, [string, 'info' | 'success' | 'warning' | 'default']> = {
  SHORT_TERM: ['Short term', 'info'], LONG_TERM: ['Long term', 'success'], INTRADAY: ['Intraday', 'warning'], UNCLASSIFIED: ['Needs a check', 'warning'],
};

export default function ReportsPage() {
  const [scope, setScope] = useState<number[]>([]);
  const [fy, setFy] = useState('');
  const params = { memberIds: scope.length ? scope : undefined, fy: fy || undefined };
  const members = useApi(() => api.get<FamilyMember[]>('/family-members').then((r) => r.data), []);
  const g = useApi(() => api.get<CapitalGains>('/reports/capital-gains', { params, paramsSerializer: { indexes: null } }).then((r) => r.data), [scope.join(), fy]);

  return (
    <>
      <PageHeader title="Reports" subtitle="Tax-year reports from your ledger"
                  actions={members.data && <MemberScope members={members.data} value={scope} onChange={setScope} />} />
      <Grid container spacing={2} sx={{ mb: 2 }}>
        {[
          { title: 'Capital gains', text: 'Sales in a financial year, short or long term (below).' },
          { title: 'Dividend register', text: 'Dividends and IDCW with TDS, by year.', to: '/dividends' },
          { title: 'Transactions', text: 'Every ledger transaction as CSV, with filters.', to: '/transactions' },
        ].map((c) => (
          <Grid item xs={12} md={4} key={c.title}>
            <Card sx={{ height: '100%' }}><CardContent>
              <Typography fontWeight={600}>{c.title}</Typography>
              <Typography variant="body2" color="text.secondary">{c.text}</Typography>
              {c.to && <Button size="small" component={RouterLink} to={c.to} sx={{ mt: 1, px: 0 }}>Open</Button>}
            </CardContent></Card>
          </Grid>))}
      </Grid>

      {g.loading && !g.data ? <Loading /> : g.error || !g.data ? <ErrorState message={g.error ?? 'Unavailable'} onRetry={g.reload} /> : (
        <Card>
          <CardHeader title={`Capital gains · ${g.data.financialYear}`} subheader="Sales matched to purchases first-in first-out"
                      action={<Stack direction="row" spacing={1} alignItems="center">
                        <YearPicker years={g.data.availableYears} value={g.data.financialYear} onChange={setFy} />
                        <Button startIcon={<DownloadIcon />} onClick={() => download('/reports/capital-gains.csv', { ...params, fy: g.data!.financialYear },
                          `capital-gains-${g.data!.financialYear.replace(' ', '-')}.csv`)}>CSV</Button>
                      </Stack>} />
          <CardContent>
            {!g.data.rows.length ? <EmptyState title={`No sales in ${g.data.financialYear}`} /> : (<>
              <TableContainer sx={{ mb: 2 }}><Table size="small">
                <TableHead><TableRow><TableCell>Term</TableCell><TableCell>Category</TableCell><TableCell align="right">Sales</TableCell>
                  <TableCell align="right">Cost</TableCell><TableCell align="right">Proceeds</TableCell><TableCell align="right">Gains</TableCell>
                  <TableCell align="right">Losses</TableCell><TableCell align="right">Net</TableCell></TableRow></TableHead>
                <TableBody>{g.data.totals.map((t) => (
                  <TableRow key={`${t.term}-${t.category}`}>
                    <TableCell><Chip size="small" variant="outlined" color={TERM[t.term][1]} label={TERM[t.term][0]} /></TableCell>
                    <TableCell>{t.category}</TableCell><TableCell align="right">{t.sales}</TableCell>
                    <TableCell align="right"><Money value={t.cost} /></TableCell><TableCell align="right"><Money value={t.proceeds} /></TableCell>
                    <TableCell align="right"><Money value={t.gains} /></TableCell><TableCell align="right"><Money value={t.losses} /></TableCell>
                    <TableCell align="right"><Pnl value={t.gain} /></TableCell>
                  </TableRow>))}
                </TableBody>
              </Table></TableContainer>
              {g.data.rows.some((r) => r.flag) && <Alert severity="warning" sx={{ mb: 2 }}>Some sales need a check before filing; they are marked with ⚠.</Alert>}
              <TableContainer><Table size="small">
                <TableHead><TableRow><TableCell>Sold</TableCell><TableCell>Investment</TableCell><TableCell>Member</TableCell><TableCell>Bought</TableCell>
                  <TableCell align="right">Days</TableCell><TableCell align="right">Qty</TableCell><TableCell align="right">Cost</TableCell>
                  <TableCell align="right">Proceeds</TableCell><TableCell align="right">Gain</TableCell><TableCell>Term</TableCell></TableRow></TableHead>
                <TableBody>{g.data.rows.map((r) => (
                  <TableRow key={r.disposalId} hover>
                    <TableCell>{formatDate(r.soldOn)}</TableCell><TableCell>{r.instrumentName}</TableCell><TableCell>{r.memberName}</TableCell>
                    <TableCell>{formatDate(r.acquiredOn)}</TableCell><TableCell align="right">{r.holdingDays}</TableCell>
                    <TableCell align="right">{formatQty(r.quantity)}</TableCell><TableCell align="right"><Money value={r.cost} /></TableCell>
                    <TableCell align="right"><Money value={r.proceeds} /></TableCell><TableCell align="right"><Pnl value={r.gain} /></TableCell>
                    <TableCell sx={{ whiteSpace: 'nowrap' }}>
                      <Tooltip title={r.rule}><Chip size="small" variant="outlined" color={TERM[r.term][1]} label={TERM[r.term][0]} /></Tooltip>
                      {r.flag && <Tooltip title={r.flag}><WarningIcon fontSize="small" color="warning" sx={{ ml: 0.5, verticalAlign: 'middle' }} /></Tooltip>}
                    </TableCell>
                  </TableRow>))}
                </TableBody>
              </Table></TableContainer>
            </>)}
            <Stack spacing={0.5} sx={{ mt: 2 }}>{g.data.notes.map((n) => <Typography key={n} variant="caption" color="text.secondary">• {n}</Typography>)}</Stack>
          </CardContent>
        </Card>
      )}
    </>
  );
}
