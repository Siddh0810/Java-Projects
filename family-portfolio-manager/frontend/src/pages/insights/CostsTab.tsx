import { Alert, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, IconButton, InputAdornment, Stack, Table, TableBody, TableCell,
  TableContainer, TableHead, TableRow, TextField, Tooltip, Typography } from '@mui/material';
import EditIcon from '@mui/icons-material/EditOutlined';
import { useEffect, useState } from 'react';
import { api, errorMessage } from '../../api/client';
import type { CostView, FundCost } from '../../api/types';
import { useAuth } from '../../auth/AuthContext';
import { Money } from '../../components/Money';
import { EmptyState, ErrorState, Loading } from '../../components/States';
import { useApi } from '../../utils/useApi';
import { Notes, Section, Stat, pct, scoped } from './shared';

export function CostsTab({ scope }: { scope: number[] }) {
  const { canWrite } = useAuth();
  const [returnText, setReturnText] = useState('12');
  const [returnPct, setReturnPct] = useState(12);
  useEffect(() => {
    const t = setTimeout(() => { const n = Number(returnText); if (returnText !== '' && n >= 0 && n <= 30) setReturnPct(n); }, 400);
    return () => clearTimeout(t);
  }, [returnText]);
  const c = useApi(() => api.get<CostView>('/insights/costs', scoped(scope, { returnPct })).then((r) => r.data), [scope.join(), returnPct]);
  const [editing, setEditing] = useState<FundCost | null>(null);
  if (c.loading && !c.data) return <Loading />;
  if (c.error || !c.data) return <ErrorState message={c.error ?? 'Unavailable'} onRetry={c.reload} />;
  const v = c.data;

  return (
    <>
      <Section title="What your funds cost" subtitle="Funds take a yearly fee (the expense ratio) out of your money. Regular plans pay a distributor and cost more than direct plans.">
        <Stack direction="row" sx={{ flexWrap: 'wrap', gap: 1.5, mb: 2 }}>
          <Stat label="Yearly fees" value={<Money value={v.totalAnnualCost} />} hint={`average ${pct(v.weightedTerPct)}`} />
          <Stat label="In regular plans" value={<Money value={v.regularValue} />} />
          <Stat label={`Extra cost of regular plans over ${v.years} years`} value={<Money value={v.extraOverYears} />} hint={`if funds grow ${v.assumedReturnPct}% a year`} />
        </Stack>
        <TextField size="small" type="number" label="Assumed yearly growth" value={returnText} onChange={(e) => setReturnText(e.target.value)} sx={{ mb: 2, width: 220 }}
                   InputProps={{ endAdornment: <InputAdornment position="end">%</InputAdornment> }} inputProps={{ min: 0, max: 30 }} />
        {!v.funds.length ? <EmptyState title="No funds held" /> : (
          <TableContainer><Table size="small" aria-label="Fund costs">
            <TableHead><TableRow>
              <TableCell>Fund</TableCell><TableCell>Plan</TableCell><TableCell align="right">Value</TableCell><TableCell align="right">Expense ratio</TableCell>
              <TableCell align="right">Yearly fee</TableCell><TableCell align="right">Extra vs direct, per year</TableCell>
              <TableCell align="right">Over {v.years} years</TableCell><TableCell />
            </TableRow></TableHead>
            <TableBody>{v.funds.map((f) => (
              <TableRow key={f.instrumentId}>
                <TableCell>{f.name}</TableCell>
                <TableCell><Chip size="small" label={f.plan === 'UNKNOWN' ? 'Not known' : f.plan === 'REGULAR' ? 'Regular' : 'Direct'}
                                 color={f.plan === 'REGULAR' ? 'warning' : 'default'} variant="outlined" /></TableCell>
                <TableCell align="right"><Money value={f.value} /></TableCell>
                <TableCell align="right">{pct(f.expenseRatioPct)}{f.directExpenseRatioPct !== undefined && f.plan === 'REGULAR' &&
                  <Typography variant="caption" display="block" color="text.secondary">direct {pct(f.directExpenseRatioPct)}</Typography>}</TableCell>
                <TableCell align="right"><Money value={f.annualCost} /></TableCell>
                <TableCell align="right"><Money value={f.extraPerYear} /></TableCell>
                <TableCell align="right"><Money value={f.extraOverYears} /></TableCell>
                <TableCell align="right">{canWrite && (
                  <Tooltip title="Enter expense ratio"><IconButton size="small" aria-label={`Expense ratio of ${f.name}`} onClick={() => setEditing(f)}><EditIcon fontSize="small" /></IconButton></Tooltip>
                )}</TableCell>
              </TableRow>
            ))}</TableBody>
          </Table></TableContainer>
        )}
        <Notes notes={v.notes} />
      </Section>
      {editing && <TerDialog fund={editing} onClose={() => setEditing(null)} onSaved={() => { setEditing(null); c.reload(); }} />}
    </>
  );
}

function TerDialog({ fund, onClose, onSaved }: { fund: FundCost; onClose: () => void; onSaved: () => void }) {
  const [ter, setTer] = useState(fund.expenseRatioPct?.toString() ?? '');
  const [direct, setDirect] = useState(fund.directExpenseRatioPct?.toString() ?? '');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const valid = (s: string) => s !== '' && Number(s) >= 0 && Number(s) <= 5;

  const run = async (fn: () => Promise<unknown>) => {
    setBusy(true); setError(null);
    try { await fn(); onSaved(); } catch (e) { setError(errorMessage(e)); } finally { setBusy(false); }
  };

  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xs">
      <DialogTitle>Expense ratio</DialogTitle>
      <DialogContent>
        <Typography variant="body2" sx={{ mb: 2 }}>{fund.name}</Typography>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        <Stack spacing={2}>
          <TextField label="This plan's expense ratio" type="number" value={ter} onChange={(e) => setTer(e.target.value)} error={ter !== '' && !valid(ter)}
                     helperText="From the fund's factsheet, between 0 and 5" InputProps={{ endAdornment: <InputAdornment position="end">%</InputAdornment> }}
                     inputProps={{ min: 0, max: 5, step: 0.01 }} />
          {fund.plan !== 'DIRECT' && (
            <TextField label="Direct plan's expense ratio" type="number" value={direct} onChange={(e) => setDirect(e.target.value)} error={direct !== '' && !valid(direct)}
                       helperText="Optional: to see what switching would save" InputProps={{ endAdornment: <InputAdornment position="end">%</InputAdornment> }}
                       inputProps={{ min: 0, max: 5, step: 0.01 }} />
          )}
        </Stack>
      </DialogContent>
      <DialogActions>
        {fund.expenseRatioPct !== undefined && <Button color="error" disabled={busy} onClick={() => run(() => api.delete(`/insights/costs/${fund.instrumentId}`))}>Clear</Button>}
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={busy || !valid(ter) || (direct !== '' && !valid(direct))}
                onClick={() => run(() => api.put(`/insights/costs/${fund.instrumentId}`, { expenseRatioPct: Number(ter), directExpenseRatioPct: direct === '' ? undefined : Number(direct) }))}>
          Save
        </Button>
      </DialogActions>
    </Dialog>
  );
}
