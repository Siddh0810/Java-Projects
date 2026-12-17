import { Alert, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, InputAdornment, Stack, Table, TableBody,
  TableCell, TableContainer, TableHead, TableRow, TextField, Tooltip, Typography } from '@mui/material';
import EditIcon from '@mui/icons-material/EditOutlined';
import { useEffect, useState } from 'react';
import { api, errorMessage } from '../../api/client';
import { ASSET_CLASSES, type AllocationTarget, type AllocationView, type AssetClass } from '../../api/types';
import { useAuth } from '../../auth/AuthContext';
import { Money } from '../../components/Money';
import { EmptyState, ErrorState, Loading } from '../../components/States';
import { humanize } from '../../utils/format';
import { useApi } from '../../utils/useApi';
import { Notes, Section, pct, scoped } from './shared';

const STATUS = {
  IN_BAND: { label: 'On target', color: 'success' },
  OVER: { label: 'Above target', color: 'warning' },
  UNDER: { label: 'Below target', color: 'warning' },
  NO_TARGET: { label: 'No target', color: 'default' },
} as const;

export function AllocationTab({ scope }: { scope: number[] }) {
  const { canWrite } = useAuth();
  const [newMoney, setNewMoney] = useState('');
  const [amount, setAmount] = useState<number | undefined>();
  useEffect(() => {                                   // wait for the user to stop typing before asking again
    const t = setTimeout(() => setAmount(Number(newMoney) > 0 ? Number(newMoney) : undefined), 400);
    return () => clearTimeout(t);
  }, [newMoney]);
  const a = useApi(() => api.get<AllocationView>('/insights/allocation', scoped(scope, { newMoney: amount })).then((r) => r.data), [scope.join(), amount]);
  const [editing, setEditing] = useState(false);
  if (a.loading && !a.data) return <Loading />;
  if (a.error || !a.data) return <ErrorState message={a.error ?? 'Unavailable'} onRetry={a.reload} />;
  const v = a.data;
  const hasTargets = v.targets.length > 0;

  return (
    <>
      <Section title="Asset mix" subtitle="Investments and other assets (deposits, gold, property) by type, against the mix your family aims for."
               action={canWrite && <Button variant="outlined" startIcon={<EditIcon />} onClick={() => setEditing(true)}>{hasTargets ? 'Change target mix' : 'Set target mix'}</Button>}>
        {!hasTargets && <Alert severity="info" sx={{ mb: 2 }}>Set a target mix (for example 70% equity, 30% debt) to see how far you are from it.</Alert>}
        {v.plan.rebalanceNeeded && <Alert severity="warning" sx={{ mb: 2 }}>Some asset types are outside your band.</Alert>}
        <Box sx={{ mb: 2, maxWidth: 320 }}>
          <TextField fullWidth size="small" label="Money to invest now" type="number" value={newMoney} onChange={(e) => setNewMoney(e.target.value)}
                     helperText="Shows how to split it to move towards your target, without selling."
                     InputProps={{ startAdornment: <InputAdornment position="start">₹</InputAdornment> }} inputProps={{ min: 0 }} />
        </Box>
        {!v.plan.rows.length ? <EmptyState title="Nothing to show yet" hint="Add investments or other assets (deposits, gold, property) to see your mix." /> : <>
        <TableContainer><Table size="small" aria-label="Asset mix">
          <TableHead><TableRow>
            <TableCell>Type</TableCell><TableCell align="right">Value</TableCell><TableCell align="right">Now</TableCell>
            <TableCell align="right">Target</TableCell><TableCell>Status</TableCell><TableCell align="right">To be on target</TableCell>
            {amount !== undefined && <TableCell align="right">Put new money</TableCell>}
          </TableRow></TableHead>
          <TableBody>{v.plan.rows.map((r) => (
            <TableRow key={r.assetClass}>
              <TableCell>
                <Tooltip title={(v.contents[r.assetClass] ?? []).join(', ')}><span>{humanize(r.assetClass)}</span></Tooltip>
              </TableCell>
              <TableCell align="right"><Money value={r.value} /></TableCell>
              <TableCell align="right">{pct(r.pct, 1)}</TableCell>
              <TableCell align="right">{r.targetPct === undefined ? '—' : `${pct(r.targetPct, 0)} ± ${pct(r.bandPct, 0)}`}</TableCell>
              <TableCell><Chip size="small" label={STATUS[r.status].label} color={STATUS[r.status].color} variant={r.status === 'NO_TARGET' ? 'outlined' : 'filled'} /></TableCell>
              <TableCell align="right">{r.toTarget === undefined ? '—' : <>{r.toTarget > 0 ? 'add ' : r.toTarget < 0 ? 'reduce ' : ''}<Money value={Math.abs(r.toTarget)} /></>}</TableCell>
              {amount !== undefined && <TableCell align="right">{r.fromNewMoney ? <Money value={r.fromNewMoney} /> : '—'}</TableCell>}
            </TableRow>
          ))}</TableBody>
        </Table></TableContainer>
        <Typography variant="body2" sx={{ mt: 1 }}>Total <strong><Money value={v.plan.total} /></strong></Typography>
        </>}
        <Notes notes={v.notes} />
      </Section>
      {editing && <TargetsDialog current={v.targets} onClose={() => setEditing(false)} onSaved={() => { setEditing(false); a.reload(); }} />}
    </>
  );
}

function TargetsDialog({ current, onClose, onSaved }: { current: AllocationTarget[]; onClose: () => void; onSaved: () => void }) {
  const [rows, setRows] = useState<Record<AssetClass, { target: string; band: string }>>(() => Object.fromEntries(ASSET_CLASSES.map((c) => {
    const t = current.find((x) => x.assetClass === c);
    return [c, { target: t ? String(t.targetPct) : '', band: t ? String(t.bandPct) : '5' }];
  })) as Record<AssetClass, { target: string; band: string }>);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const total = ASSET_CLASSES.reduce((s, c) => s + (Number(rows[c].target) || 0), 0);
  const ok = total === 0 || Math.abs(total - 100) < 0.01;

  const save = async () => {
    setBusy(true); setError(null);
    const targets = ASSET_CLASSES.filter((c) => Number(rows[c].target) > 0)
      .map((c) => ({ assetClass: c, targetPct: Number(rows[c].target), bandPct: Number(rows[c].band) || 0 }));
    try { await api.put('/insights/allocation/targets', { targets }); onSaved(); }
    catch (e) { setError(errorMessage(e)); }
    finally { setBusy(false); }
  };

  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Target mix</DialogTitle>
      <DialogContent>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        <Stack spacing={1.5} sx={{ mt: 1 }}>
          {ASSET_CLASSES.map((c) => (
            <Stack key={c} direction="row" spacing={1.5} sx={{ alignItems: 'center' }}>
              <Typography sx={{ flex: 1 }}>{humanize(c)}</Typography>
              <TextField size="small" type="number" label={`${humanize(c)} target`} value={rows[c].target} sx={{ width: 140 }}
                         onChange={(e) => setRows({ ...rows, [c]: { ...rows[c], target: e.target.value } })}
                         InputProps={{ endAdornment: <InputAdornment position="end">%</InputAdornment> }} inputProps={{ min: 0, max: 100 }} />
              <TextField size="small" type="number" label="± band" value={rows[c].band} sx={{ width: 110 }}
                         onChange={(e) => setRows({ ...rows, [c]: { ...rows[c], band: e.target.value } })}
                         InputProps={{ endAdornment: <InputAdornment position="end">%</InputAdornment> }} inputProps={{ min: 0, max: 50 }} />
            </Stack>
          ))}
        </Stack>
        <Typography sx={{ mt: 2 }} color={ok ? 'text.primary' : 'error'} role="status">
          Total {total.toFixed(2)}%{ok ? '' : ' — must add up to 100%'}
        </Typography>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" onClick={save} disabled={!ok || busy}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}

