import { Alert, Box, Button, Card, CardContent, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, IconButton, InputAdornment,
  LinearProgress, List, ListItem, ListSubheader, Stack, TextField, Tooltip, Typography } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import EditIcon from '@mui/icons-material/EditOutlined';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import LinkIcon from '@mui/icons-material/LinkOutlined';
import { useState } from 'react';
import { api, errorMessage } from '../../api/client';
import type { Goal, GoalLinkKind, GoalsOverview, Holding, NetWorth, SipOverview } from '../../api/types';
import { useAuth } from '../../auth/AuthContext';
import { ConfirmDialog } from '../../components/ConfirmDialog';
import { Money } from '../../components/Money';
import { EmptyState, ErrorState, Loading } from '../../components/States';
import { formatDate, formatMoney, isoDate } from '../../utils/format';
import { useApi } from '../../utils/useApi';
import { Notes, pct } from './shared';

const STATUS = {
  ON_TRACK: { label: 'On track', color: 'success' },
  BEHIND: { label: 'Behind', color: 'warning' },
  DUE: { label: 'Due now', color: 'info' },
  NO_INVESTMENTS: { label: 'Nothing set aside', color: 'default' },
} as const;

export function GoalsTab() {
  const { canWrite } = useAuth();
  const g = useApi(() => api.get<GoalsOverview>('/insights/goals').then((r) => r.data), []);
  const [editing, setEditing] = useState<Goal | 'new' | null>(null);
  const [linking, setLinking] = useState<Goal | null>(null);
  const [removing, setRemoving] = useState<Goal | null>(null);
  const [error, setError] = useState<string | null>(null);
  if (g.loading && !g.data) return <Loading />;
  if (g.error || !g.data) return <ErrorState message={g.error ?? 'Unavailable'} onRetry={g.reload} />;

  return (
    <>
      <Box sx={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', mb: 2, gap: 1, flexWrap: 'wrap' }}>
        <Typography variant="body2" color="text.secondary">Set a goal in today's money, link the investments meant for it, and see whether you are on track.</Typography>
        {canWrite && <Button variant="contained" startIcon={<AddIcon />} onClick={() => setEditing('new')}>Add goal</Button>}
      </Box>
      {error && <Alert severity="error" onClose={() => setError(null)} sx={{ mb: 2 }}>{error}</Alert>}
      {!g.data.goals.length ? (
        <Card><EmptyState title="No goals yet" hint="For example: a child's education, a house, retirement."
                          action={canWrite && <Button variant="contained" onClick={() => setEditing('new')}>Add goal</Button>} /></Card>
      ) : (
        <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr', md: '1fr 1fr' } }}>
          {g.data.goals.map((goal) => (
            <GoalCard key={goal.id} goal={goal} canWrite={canWrite}
                      onEdit={() => setEditing(goal)} onLink={() => setLinking(goal)} onDelete={() => setRemoving(goal)} />
          ))}
        </Box>
      )}
      <Notes notes={g.data.notes} />
      {editing && <GoalDialog goal={editing === 'new' ? null : editing} onClose={() => setEditing(null)} onSaved={() => { setEditing(null); g.reload(); }} />}
      {linking && <LinksDialog goal={linking} onClose={() => setLinking(null)} onSaved={() => { setLinking(null); g.reload(); }} />}
      <ConfirmDialog open={!!removing} title="Delete goal?" danger confirmLabel="Delete"
                     message={removing ? `"${removing.name}" will be deleted. Your investments are not touched.` : ''}
                     onCancel={() => setRemoving(null)}
                     onConfirm={async () => {
                       try { await api.delete(`/insights/goals/${removing!.id}`); } catch (e) { setError(errorMessage(e)); }
                       setRemoving(null); g.reload();
                     }} />
    </>
  );
}

function GoalCard({ goal, canWrite, onEdit, onLink, onDelete }: { goal: Goal; canWrite: boolean; onEdit: () => void; onLink: () => void; onDelete: () => void }) {
  const p = goal.projection;
  const s = STATUS[p.status];
  return (
    <Card component="article" aria-label={goal.name}>
      <CardContent>
        <Box sx={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', gap: 1 }}>
          <Box>
            <Typography variant="h6" component="h2">{goal.name}</Typography>
            <Typography variant="body2" color="text.secondary">
              {formatMoney(goal.targetAmount)} in today's money by {formatDate(goal.targetDate)}
            </Typography>
          </Box>
          <Chip size="small" label={s.label} color={s.color} />
        </Box>
        <Box sx={{ my: 2 }}>
          <LinearProgress variant="determinate" value={Math.min(100, Number(p.fundedPct))} aria-label={`${goal.name} funded`} sx={{ height: 8, borderRadius: 4 }} />
          <Typography variant="caption" color="text.secondary">{pct(p.fundedPct, 0)} of the goal on current course</Typography>
        </Box>
        <Stack spacing={0.5}>
          <Row label={`Needed then (with ${goal.inflationPct}% inflation)`} value={<Money value={p.targetFuture} />} />
          <Row label="Set aside now" value={<Money value={p.corpus} />} />
          <Row label={`Expected then (at ${goal.expectedReturnPct}% a year)`} value={<Money value={p.projected} />} />
          {p.shortfall > 0 && <>
            <Row label="Short by" value={<Money value={p.shortfall} />} />
            <Row label="Extra monthly SIP to close the gap" value={<strong><Money value={p.extraMonthlySip} /></strong>} />
            <Row label="or a lumpsum today of" value={<Money value={p.lumpsumToday} />} />
          </>}
        </Stack>
        {goal.links.length > 0 && (
          <Box sx={{ mt: 1.5 }}>
            <Typography variant="caption" color="text.secondary">Linked</Typography>
            {goal.links.map((l) => (
              <Typography key={`${l.kind}-${l.refId}`} variant="body2">
                {l.label}{Number(l.sharePct) < 100 ? ` (${pct(l.sharePct, 0)})` : ''}: {l.kind === 'SIP' ? (l.monthly ? `${formatMoney(l.monthly)} a month` : l.note) : (l.value !== undefined ? formatMoney(l.value) : l.note)}
              </Typography>
            ))}
          </Box>
        )}
        {canWrite && (
          <Box sx={{ display: 'flex', gap: 0.5, mt: 1.5 }}>
            <Button size="small" startIcon={<LinkIcon />} onClick={onLink}>Link investments</Button>
            <Box sx={{ flex: 1 }} />
            <Tooltip title="Edit"><IconButton size="small" aria-label={`Edit ${goal.name}`} onClick={onEdit}><EditIcon fontSize="small" /></IconButton></Tooltip>
            <Tooltip title="Delete"><IconButton size="small" aria-label={`Delete ${goal.name}`} onClick={onDelete}><DeleteIcon fontSize="small" /></IconButton></Tooltip>
          </Box>
        )}
      </CardContent>
    </Card>
  );
}

function Row({ label, value }: { label: string; value: React.ReactNode }) {
  return (
    <Box sx={{ display: 'flex', justifyContent: 'space-between', gap: 2 }}>
      <Typography variant="body2" color="text.secondary">{label}</Typography>
      <Typography variant="body2" sx={{ fontVariantNumeric: 'tabular-nums', whiteSpace: 'nowrap' }}>{value}</Typography>
    </Box>
  );
}

function GoalDialog({ goal, onClose, onSaved }: { goal: Goal | null; onClose: () => void; onSaved: () => void }) {
  const [f, setF] = useState({
    name: goal?.name ?? '', targetAmount: goal?.targetAmount?.toString() ?? '', targetDate: goal?.targetDate ?? '',
    inflationPct: goal?.inflationPct?.toString() ?? '6', expectedReturnPct: goal?.expectedReturnPct?.toString() ?? '10', notes: goal?.notes ?? '',
  });
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const today = isoDate();
  const valid = f.name.trim() && Number(f.targetAmount) >= 1 && f.targetDate > today
    && Number(f.inflationPct) >= 0 && Number(f.inflationPct) <= 20 && Number(f.expectedReturnPct) >= 0 && Number(f.expectedReturnPct) <= 30;
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement>) => setF({ ...f, [k]: e.target.value });

  const save = async () => {
    setBusy(true); setError(null);
    const body = { name: f.name.trim(), targetAmount: Number(f.targetAmount), targetDate: f.targetDate, inflationPct: Number(f.inflationPct),
      expectedReturnPct: Number(f.expectedReturnPct), notes: f.notes.trim() || undefined };
    try {
      if (goal) await api.put(`/insights/goals/${goal.id}`, body); else await api.post('/insights/goals', body);
      onSaved();
    } catch (e) { setError(errorMessage(e)); } finally { setBusy(false); }
  };

  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{goal ? 'Edit goal' : 'Add goal'}</DialogTitle>
      <DialogContent>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        <Stack spacing={2} sx={{ mt: 1 }}>
          <TextField label="Goal" value={f.name} onChange={set('name')} inputProps={{ maxLength: 150 }} required />
          <TextField label="Amount in today's money" type="number" value={f.targetAmount} onChange={set('targetAmount')} required
                     InputProps={{ startAdornment: <InputAdornment position="start">₹</InputAdornment> }} inputProps={{ min: 1 }} />
          <TextField label="Needed by" type="date" value={f.targetDate} onChange={set('targetDate')} required InputLabelProps={{ shrink: true }}
                     inputProps={{ min: today }} error={!!f.targetDate && f.targetDate <= today} helperText={f.targetDate && f.targetDate <= today ? 'Must be in the future' : undefined} />
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <TextField fullWidth label="Inflation a year" type="number" value={f.inflationPct} onChange={set('inflationPct')}
                       helperText="Education costs often rise 8–10%" InputProps={{ endAdornment: <InputAdornment position="end">%</InputAdornment> }} inputProps={{ min: 0, max: 20 }} />
            <TextField fullWidth label="Expected return a year" type="number" value={f.expectedReturnPct} onChange={set('expectedReturnPct')}
                       helperText="Be careful: lower is safer" InputProps={{ endAdornment: <InputAdornment position="end">%</InputAdornment> }} inputProps={{ min: 0, max: 30 }} />
          </Stack>
          <TextField label="Notes" value={f.notes} onChange={set('notes')} multiline minRows={2} inputProps={{ maxLength: 500 }} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" onClick={save} disabled={!valid || busy}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}

interface Choice { kind: GoalLinkKind; refId: number; label: string; detail: string }

function LinksDialog({ goal, onClose, onSaved }: { goal: Goal; onClose: () => void; onSaved: () => void }) {
  const options = useApi(async () => {
    const [h, nw, sip] = await Promise.all([
      api.get<Holding[]>('/portfolio/holdings').then((r) => r.data),
      api.get<NetWorth>('/net-worth').then((r) => r.data),
      api.get<SipOverview>('/sips').then((r) => r.data),
    ]);
    const out: Choice[] = [
      ...h.filter((x) => x.quantity > 0).map((x) => ({ kind: 'HOLDING' as const, refId: x.holdingId, label: `${x.instrumentName}`,
        detail: `${x.memberName} · ${x.accountName} · ${formatMoney(x.marketValueBase)}` })),
      ...nw.items.filter((i) => i.kind === 'ASSET' && i.state !== 'CLOSED').map((i) => ({ kind: 'NET_WORTH' as const, refId: i.id, label: i.name,
        detail: `${i.memberName} · ${i.categoryLabel} · ${formatMoney(i.familyShare)}` })),
      ...sip.plans.filter((p) => p.status === 'ACTIVE').map((p) => ({ kind: 'SIP' as const, refId: p.id, label: `${p.instrumentName} SIP`,
        detail: `${p.memberName} · ${formatMoney(p.monthlyEquivalent)} a month` })),
    ];
    return out;
  }, []);
  const [picked, setPicked] = useState<Record<string, string>>(() =>
    Object.fromEntries(goal.links.map((l) => [`${l.kind}:${l.refId}`, String(l.sharePct)])));
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const bad = Object.entries(picked).some(([k, s]) => (options.data ?? []).some((o) => `${o.kind}:${o.refId}` === k) && !(Number(s) > 0 && Number(s) <= 100));

  const save = async () => {
    setBusy(true); setError(null);
    // Links to something sold or removed since are not offered any more, so they are dropped rather than sent back.
    const offered = new Set((options.data ?? []).map((o) => `${o.kind}:${o.refId}`));
    const links = Object.entries(picked).filter(([k]) => offered.has(k))
      .map(([k, s]) => { const [kind, refId] = k.split(':'); return { kind, refId: Number(refId), sharePct: Number(s) }; });
    try { await api.put(`/insights/goals/${goal.id}/links`, { links }); onSaved(); }
    catch (e) { setError(errorMessage(e)); } finally { setBusy(false); }
  };

  const group = (kind: GoalLinkKind, title: string) => {
    const items = (options.data ?? []).filter((o) => o.kind === kind);
    if (!items.length) return null;
    return (
      <List dense subheader={<ListSubheader disableSticky>{title}</ListSubheader>}>
        {items.map((o) => {
          const key = `${o.kind}:${o.refId}`;
          const on = key in picked;
          return (
            <ListItem key={key} disableGutters secondaryAction={on && (
              <TextField size="small" type="number" value={picked[key]} sx={{ width: 100 }} inputProps={{ min: 1, max: 100, 'aria-label': `Share of ${o.label}` }}
                         onChange={(e) => setPicked({ ...picked, [key]: e.target.value })}
                         InputProps={{ endAdornment: <InputAdornment position="end">%</InputAdornment> }} />
            )}>
              <Checkbox edge="start" checked={on} inputProps={{ 'aria-label': o.label }} onChange={() => {
                const next = { ...picked };
                if (on) delete next[key]; else next[key] = '100';
                setPicked(next);
              }} />
              <Box sx={{ pr: on ? 14 : 0 }}>
                <Typography variant="body2">{o.label}</Typography>
                <Typography variant="caption" color="text.secondary">{o.detail}</Typography>
              </Box>
            </ListItem>
          );
        })}
      </List>
    );
  };

  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Investments for "{goal.name}"</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary">Tick what is meant for this goal. Use a share below 100% when only part of it is.</Typography>
        {goal.links.some((l) => l.note && l.value === undefined && l.monthly === undefined && /Sold|Removed|No longer/.test(l.note)) && (
          <Alert severity="info" sx={{ mt: 1 }}>Links to things sold or removed since are dropped when you save.</Alert>
        )}
        {error && <Alert severity="error" sx={{ mt: 2 }}>{error}</Alert>}
        {options.loading ? <Loading /> : options.error ? <ErrorState message={options.error} onRetry={options.reload} /> : !options.data?.length
          ? <EmptyState title="Nothing to link yet" hint="Add holdings, SIPs or other assets first." />
          : <>{group('HOLDING', 'Holdings')}{group('SIP', 'SIPs')}{group('NET_WORTH', 'Other assets')}</>}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" onClick={save} disabled={busy || bad}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}
