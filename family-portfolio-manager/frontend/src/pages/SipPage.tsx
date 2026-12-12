import { Alert, Box, Button, Card, CardContent, CardHeader, Chip, Collapse, Dialog, DialogActions, DialogContent, DialogTitle, Grid, IconButton,
  Menu, MenuItem, Stack, Table, TableBody, TableCell, TableContainer, TableHead, TableRow, TextField, Tooltip, Typography } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import ExpandIcon from '@mui/icons-material/KeyboardArrowDown';
import CollapseIcon from '@mui/icons-material/KeyboardArrowUp';
import MoreIcon from '@mui/icons-material/MoreVert';
import { Fragment, useEffect, useState } from 'react';
import { api, errorMessage } from '../api/client';
import type { Account, FamilyMember, InstalmentStatus, Instrument, SipFrequency, SipInstalment, SipOverview, SipPlan, SipStatus, SipSuggestion } from '../api/types';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { InstrumentPicker } from '../components/InstrumentPicker';
import { MemberScope } from '../components/MemberScope';
import { Money, Pnl } from '../components/Money';
import { PageHeader } from '../components/PageHeader';
import { EmptyState, ErrorState, Loading } from '../components/States';
import { formatDate, formatMoney, isoDate } from '../utils/format';
import { useApi } from '../utils/useApi';

const WEEKDAYS = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];
const STATUS: Record<SipStatus, ['success' | 'warning' | 'default', string]> = { ACTIVE: ['success', 'Active'], PAUSED: ['warning', 'Paused'], STOPPED: ['default', 'Stopped'] };
const INSTALMENT: Record<InstalmentStatus, ['success' | 'warning' | 'error' | 'default' | 'info', string]> = {
  PAID: ['success', 'Paid'], DUE: ['warning', 'Due'], MISSED: ['error', 'Missed'], SKIPPED: ['default', 'Skipped (paused)'], UPCOMING: ['info', 'Upcoming'],
};

function ordinal(n: number) {
  const s = n % 100 >= 11 && n % 100 <= 13 ? 'th' : ({ 1: 'st', 2: 'nd', 3: 'rd' } as Record<number, string>)[n % 10] ?? 'th';
  return `${n}${s}`;
}
function schedule(p: Pick<SipPlan, 'frequency' | 'dayOfMonth' | 'dayOfWeek'>) {
  if (p.frequency === 'WEEKLY') return `Every ${WEEKDAYS[(p.dayOfWeek ?? 1) - 1]}`;
  return `${ordinal(p.dayOfMonth ?? 1)} of ${p.frequency === 'MONTHLY' ? 'every month' : 'every 3rd month'}`;
}
const today = () => isoDate();

function Stat({ label, value, hint }: { label: string; value: React.ReactNode; hint?: React.ReactNode }) {
  return (
    <Card sx={{ height: '100%' }}><CardContent>
      <Typography variant="body2" color="text.secondary">{label}</Typography>
      <Typography sx={{ mt: 0.5, fontSize: 22, fontWeight: 700 }}>{value}</Typography>
      {hint && <Typography variant="caption" color="text.secondary">{hint}</Typography>}
    </CardContent></Card>
  );
}

function InstalmentChip({ i }: { i: SipInstalment }) {
  const [color, label] = INSTALMENT[i.status];
  const tip = i.status === 'PAID' ? `Paid ${formatMoney(i.paidAmount)} on ${formatDate(i.paidOn)}` : `${formatMoney(i.expectedAmount)} due ${formatDate(i.dueDate)}`;
  return <Tooltip title={tip}><Chip size="small" color={color} variant={i.status === 'PAID' ? 'filled' : 'outlined'} label={`${formatDate(i.dueDate)} · ${label}`} /></Tooltip>;
}

type Draft = Partial<SipSuggestion> & { plan?: SipPlan };
type RecordTarget = { plan: { id: number; instrumentName: string; mutualFund?: boolean }; dueDate: string; amount: number };

export default function SipPage() {
  const [scope, setScope] = useState<number[]>([]);
  const members = useApi(() => api.get<FamilyMember[]>('/family-members').then((r) => r.data), []);
  const o = useApi(() => api.get<SipOverview>('/sips', { params: { memberIds: scope.length ? scope : undefined }, paramsSerializer: { indexes: null } })
    .then((r) => r.data), [scope.join()]);
  const [draft, setDraft] = useState<Draft | null>(null);
  const [record, setRecord] = useState<RecordTarget | null>(null);
  const [open, setOpen] = useState<number | null>(null);
  const [menu, setMenu] = useState<{ el: HTMLElement; plan: SipPlan } | null>(null);
  const [confirm, setConfirm] = useState<{ plan: SipPlan; action: 'stop' | 'delete' } | null>(null);
  const [error, setError] = useState<string | null>(null);

  const act = async (plan: SipPlan, action: 'pause' | 'resume' | 'stop' | 'delete') => {
    setError(null);
    try {
      if (action === 'delete') await api.delete(`/sips/${plan.id}`); else await api.post(`/sips/${plan.id}/${action}`);
      o.reload();
    } catch (e) { setError(errorMessage(e)); }
  };

  if (o.loading && !o.data) return <Loading />;
  if (o.error || !o.data) return <ErrorState message={o.error ?? 'Unavailable'} onRetry={o.reload} />;
  const x = o.data;
  const plansById = new Map(x.plans.map((p) => [p.id, p]));
  const nextDue = x.dueSoon[0];

  return (
    <>
      <PageHeader title="SIP Manager" subtitle="Your regular investments, checked against what was actually bought"
                  actions={<Stack direction="row" spacing={1} alignItems="center">
                    {members.data && <MemberScope members={members.data} value={scope} onChange={setScope} />}
                    <Button variant="contained" startIcon={<AddIcon />} onClick={() => setDraft({})}>New SIP</Button>
                  </Stack>} />
      {error && <Alert severity="error" sx={{ mb: 2 }} onClose={() => setError(null)}>{error}</Alert>}

      <Grid container spacing={2} sx={{ mb: 2 }}>
        <Grid item xs={6} md={3}><Stat label="Monthly commitment" value={formatMoney(x.monthlyCommitment)} hint="Active SIPs, quarterly and weekly converted to a month" /></Grid>
        <Grid item xs={6} md={3}><Stat label="SIPs" value={x.activePlans} hint={x.pausedPlans ? `${x.pausedPlans} paused` : 'All active'} /></Grid>
        <Grid item xs={6} md={3}><Stat label="Next due" value={nextDue ? formatDate(nextDue.dueDate) : '—'}
                                          hint={nextDue ? `${formatMoney(nextDue.amount)} · ${nextDue.instrumentName}` : 'Nothing due in 30 days'} /></Grid>
        <Grid item xs={6} md={3}><Stat label="Missed, last 12 months" value={x.missedLast12Months} hint="No matching purchase found" /></Grid>
      </Grid>

      {x.attention.length > 0 && (
        <Card sx={{ mb: 2 }}>
          <CardHeader title="Needs attention" subheader="Instalments with no matching purchase in the ledger. If you did pay, record it (or import the statement)." />
          <TableContainer><Table size="small">
            <TableBody>{x.attention.map((a) => (
              <TableRow key={`${a.planId}-${a.dueDate}`}>
                <TableCell><Chip size="small" color={INSTALMENT[a.status][0]} variant="outlined" label={INSTALMENT[a.status][1]} /></TableCell>
                <TableCell>{formatDate(a.dueDate)}</TableCell><TableCell>{a.instrumentName}</TableCell><TableCell>{a.memberName}</TableCell>
                <TableCell align="right"><Money value={a.amount} /></TableCell>
                <TableCell align="right">
                  <Button size="small" onClick={() => setRecord({ plan: plansById.get(a.planId) ?? { id: a.planId, instrumentName: a.instrumentName }, dueDate: a.dueDate, amount: a.amount })}>
                    Record payment</Button>
                </TableCell>
              </TableRow>))}
            </TableBody>
          </Table></TableContainer>
        </Card>)}

      {x.suggestions.length > 0 && (
        <Card sx={{ mb: 2 }}>
          <CardHeader title="SIPs found in your purchases" subheader="Regular monthly purchases that are not tracked yet. Track one to see missed or late instalments." />
          <TableContainer><Table size="small">
            <TableHead><TableRow><TableCell>Investment</TableCell><TableCell>Member · account</TableCell><TableCell align="right">About</TableCell>
              <TableCell>Around</TableCell><TableCell>Purchases</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>{x.suggestions.map((s) => (
              <TableRow key={`${s.familyMemberId}-${s.accountId}-${s.instrumentId}`}>
                <TableCell>{s.instrumentName}</TableCell><TableCell>{s.memberName} · {s.accountName}</TableCell>
                <TableCell align="right"><Money value={s.amount} /></TableCell><TableCell>{ordinal(s.dayOfMonth)} of the month</TableCell>
                <TableCell>{s.purchases}, {formatDate(s.firstPurchase)} to {formatDate(s.lastPurchase)}
                  {!s.stillRunning && <Chip size="small" label="No recent purchase" sx={{ ml: 1 }} />}</TableCell>
                <TableCell align="right"><Button size="small" onClick={() => setDraft(s)}>Track</Button></TableCell>
              </TableRow>))}
            </TableBody>
          </Table></TableContainer>
        </Card>)}

      <Card sx={{ mb: 2 }}>
        <CardHeader title="Your SIPs" />
        {!x.plans.length ? <EmptyState title="No SIPs yet" hint="Add the SIPs you run at your fund house or broker. This app tracks them; it never places orders."
                                       action={<Button startIcon={<AddIcon />} onClick={() => setDraft({})}>New SIP</Button>} /> : (
          <TableContainer><Table size="small">
            <TableHead><TableRow><TableCell padding="checkbox" /><TableCell>Investment</TableCell><TableCell>Member · account</TableCell>
              <TableCell align="right">Amount</TableCell><TableCell>Schedule</TableCell><TableCell>Next due</TableCell><TableCell>Last 12 months</TableCell>
              <TableCell align="right">Invested via SIP</TableCell><TableCell align="right">Holding value</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>{x.plans.map((p) => (
              <Fragment key={p.id}>
                <TableRow hover sx={{ '& > td': { borderBottom: open === p.id ? 'none' : undefined } }}>
                  <TableCell padding="checkbox"><IconButton size="small" aria-label="Show instalments" onClick={() => setOpen(open === p.id ? null : p.id)}>
                    {open === p.id ? <CollapseIcon /> : <ExpandIcon />}</IconButton></TableCell>
                  <TableCell>{p.instrumentName}</TableCell><TableCell>{p.memberName} · {p.accountName}</TableCell>
                  <TableCell align="right"><Money value={p.currentAmount} />
                    {p.stepUpPct ? <Typography variant="caption" display="block" color="text.secondary">+{p.stepUpPct}% a year</Typography> : null}</TableCell>
                  <TableCell>{schedule(p)}</TableCell>
                  <TableCell>{p.nextDue ? <>{formatDate(p.nextDue.dueDate)}{p.nextDue.status === 'DUE' && <Chip size="small" color="warning" label="Due" sx={{ ml: 1 }} />}</> : '—'}</TableCell>
                  <TableCell sx={{ whiteSpace: 'nowrap' }}>
                    <Typography variant="body2" component="span" color="success.main">{p.paid} paid</Typography>
                    {p.missed > 0 && <Typography variant="body2" component="span" color="error.main"> · {p.missed} missed</Typography>}
                    {p.skipped > 0 && <Typography variant="body2" component="span" color="text.secondary"> · {p.skipped} skipped</Typography>}
                  </TableCell>
                  <TableCell align="right"><Money value={p.investedThroughPlan} /></TableCell>
                  <TableCell align="right">{p.holdingValue != null ? <><Money value={p.holdingValue} /><Pnl value={p.holdingGain} /></>
                    : <Tooltip title="No current price for this scheme, so no value is shown"><span>—</span></Tooltip>}</TableCell>
                  <TableCell><Chip size="small" color={STATUS[p.status][0]} label={p.status === 'PAUSED' && p.pausedSince ? `Paused since ${formatDate(p.pausedSince)}` : STATUS[p.status][1]} /></TableCell>
                  <TableCell align="right"><IconButton size="small" aria-label="SIP actions" onClick={(e) => setMenu({ el: e.currentTarget, plan: p })}><MoreIcon /></IconButton></TableCell>
                </TableRow>
                <TableRow>
                  <TableCell colSpan={11} sx={{ py: 0 }}>
                    <Collapse in={open === p.id} unmountOnExit>
                      <Box sx={{ py: 2 }}>
                        <Typography variant="subtitle2" gutterBottom>Instalments, last 12 months</Typography>
                        <Stack direction="row" flexWrap="wrap" gap={1}>
                          {p.recent.length ? p.recent.map((i) => <InstalmentChip key={i.dueDate} i={i} />) : <Typography variant="body2" color="text.secondary">None yet</Typography>}
                        </Stack>
                        {p.upcoming.length > 0 && <>
                          <Typography variant="subtitle2" sx={{ mt: 2 }} gutterBottom>Coming up</Typography>
                          <Stack direction="row" flexWrap="wrap" gap={1}>{p.upcoming.map((i) => <InstalmentChip key={i.dueDate} i={i} />)}</Stack>
                        </>}
                        <Typography variant="caption" color="text.secondary" display="block" sx={{ mt: 2 }}>
                          Started {formatDate(p.startDate)}{p.endDate ? `, ends ${formatDate(p.endDate)}` : ''}. Holding cost {p.holdingCost != null ? formatMoney(p.holdingCost) : '—'} (all units in this account).
                          {p.notes ? ` Note: ${p.notes}` : ''}
                        </Typography>
                      </Box>
                    </Collapse>
                  </TableCell>
                </TableRow>
              </Fragment>))}
            </TableBody>
          </Table></TableContainer>)}
      </Card>
      <Stack spacing={0.5}>{x.notes.map((n) => <Typography key={n} variant="caption" color="text.secondary">• {n}</Typography>)}</Stack>

      <Menu anchorEl={menu?.el} open={!!menu} onClose={() => setMenu(null)}>
        {menu && menu.plan.status !== 'STOPPED' && <MenuItem onClick={() => { const p = menu.plan; setMenu(null);
          setRecord({ plan: p, dueDate: p.nextDue?.dueDate ?? today(), amount: p.nextDue?.expectedAmount ?? p.currentAmount }); }}>Record a payment</MenuItem>}
        {menu && menu.plan.status !== 'STOPPED' && <MenuItem onClick={() => { setDraft({ plan: menu.plan }); setMenu(null); }}>Edit</MenuItem>}
        {menu?.plan.status === 'ACTIVE' && <MenuItem onClick={() => { act(menu.plan, 'pause'); setMenu(null); }}>Pause</MenuItem>}
        {menu?.plan.status === 'PAUSED' && <MenuItem onClick={() => { act(menu.plan, 'resume'); setMenu(null); }}>Resume</MenuItem>}
        {menu && menu.plan.status !== 'STOPPED' && <MenuItem onClick={() => { setConfirm({ plan: menu.plan, action: 'stop' }); setMenu(null); }}>Stop</MenuItem>}
        {menu && <MenuItem sx={{ color: 'error.main' }} onClick={() => { setConfirm({ plan: menu.plan, action: 'delete' }); setMenu(null); }}>Remove</MenuItem>}
      </Menu>
      {confirm && <ConfirmDialog open title={confirm.action === 'stop' ? 'Stop this SIP?' : 'Remove this SIP?'} danger={confirm.action === 'delete'}
        message={confirm.action === 'stop'
          ? `${confirm.plan.instrumentName}: no further instalments will be expected. Stop the mandate at your fund house or broker too; this app cannot do that.`
          : `${confirm.plan.instrumentName}: the plan is removed from tracking. Purchases already in your ledger are kept.`}
        confirmLabel={confirm.action === 'stop' ? 'Stop' : 'Remove'} onCancel={() => setConfirm(null)}
        onConfirm={async () => { await act(confirm.plan, confirm.action); setConfirm(null); }} />}
      {draft && <PlanDialog draft={draft} members={members.data ?? []} onClose={() => setDraft(null)} onSaved={() => { setDraft(null); o.reload(); }} />}
      {record && <RecordDialog target={record} onClose={() => setRecord(null)} onSaved={() => { setRecord(null); o.reload(); }} />}
    </>
  );
}

function PlanDialog({ draft, members, onClose, onSaved }: { draft: Draft; members: FamilyMember[]; onClose: () => void; onSaved: () => void }) {
  const p = draft.plan;
  const editable = members.filter((m) => m.canEdit);
  const [memberId, setMemberId] = useState<number | ''>(p?.familyMemberId ?? draft.familyMemberId ?? (editable.length === 1 ? editable[0].id : ''));
  const [accountId, setAccountId] = useState<number | ''>(p?.accountId ?? draft.accountId ?? '');
  const [instrument, setInstrument] = useState<Instrument | null>(p ? { id: p.instrumentId, name: p.instrumentName, assetType: p.mutualFund ? 'MUTUAL_FUND' : 'STOCK', currency: 'INR', active: true }
    : draft.instrumentId ? { id: draft.instrumentId, name: draft.instrumentName ?? '', assetType: 'MUTUAL_FUND', currency: 'INR', active: true } : null);
  const [amount, setAmount] = useState(String(p?.amount ?? draft.amount ?? ''));
  const [frequency, setFrequency] = useState<SipFrequency>(p?.frequency ?? 'MONTHLY');
  const [dayOfMonth, setDayOfMonth] = useState(String(p?.dayOfMonth ?? draft.dayOfMonth ?? 5));
  const [dayOfWeek, setDayOfWeek] = useState(String(p?.dayOfWeek ?? 1));
  const [startDate, setStartDate] = useState(p?.startDate ?? draft.firstPurchase ?? today());
  const [endDate, setEndDate] = useState(p?.endDate ?? '');
  const [stepUp, setStepUp] = useState(p?.stepUpPct != null ? String(p.stepUpPct) : '');
  const [notes, setNotes] = useState(p?.notes ?? '');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const accounts = useApi(() => api.get<Account[]>('/accounts').then((r) => r.data), []);
  const owned = (accounts.data ?? []).filter((a) => memberId !== '' && a.owners.some((o) => o.familyMemberId === memberId));
  useEffect(() => { if (accountId !== '' && accounts.data && !owned.some((a) => a.id === accountId)) setAccountId(''); }, [memberId, accounts.data]); // eslint-disable-line react-hooks/exhaustive-deps

  const save = async () => {
    setBusy(true); setError(null);
    const body = { familyMemberId: memberId, accountId, instrumentId: instrument?.id, amount, frequency,
      dayOfMonth: frequency === 'WEEKLY' ? undefined : Number(dayOfMonth), dayOfWeek: frequency === 'WEEKLY' ? Number(dayOfWeek) : undefined,
      startDate, endDate: endDate || undefined, stepUpPct: stepUp || undefined, notes: notes || undefined };
    try { if (p) await api.put(`/sips/${p.id}`, body); else await api.post('/sips', body); onSaved(); }
    catch (e) { setError(errorMessage(e)); } finally { setBusy(false); }
  };
  const valid = memberId !== '' && accountId !== '' && instrument && Number(amount) > 0 && startDate;

  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>{p ? 'Edit SIP' : 'New SIP'}</DialogTitle>
      <DialogContent>
        <Stack spacing={2} sx={{ mt: 1 }}>
          {error && <Alert severity="error">{error}</Alert>}
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <TextField select fullWidth label="Family member" value={memberId} onChange={(e) => setMemberId(Number(e.target.value))}>
              {editable.map((m) => <MenuItem key={m.id} value={m.id}>{m.fullName}</MenuItem>)}</TextField>
            <TextField select fullWidth label="Account" value={accountId} onChange={(e) => setAccountId(Number(e.target.value))} disabled={memberId === ''}
                       helperText={memberId !== '' && accounts.data && !owned.length ? 'This member has no accounts' : undefined}>
              {owned.map((a) => <MenuItem key={a.id} value={a.id}>{a.name}</MenuItem>)}</TextField>
          </Stack>
          <InstrumentPicker value={instrument} onChange={setInstrument} label="Fund or stock" />
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <TextField fullWidth label="Amount (₹)" type="number" value={amount} onChange={(e) => setAmount(e.target.value)} inputProps={{ min: 1, step: 'any' }} />
            <TextField select fullWidth label="How often" value={frequency} onChange={(e) => setFrequency(e.target.value as SipFrequency)}>
              <MenuItem value="MONTHLY">Monthly</MenuItem><MenuItem value="QUARTERLY">Quarterly</MenuItem><MenuItem value="WEEKLY">Weekly</MenuItem></TextField>
            {frequency === 'WEEKLY'
              ? <TextField select fullWidth label="Day" value={dayOfWeek} onChange={(e) => setDayOfWeek(e.target.value)}>
                  {WEEKDAYS.map((d, i) => <MenuItem key={d} value={String(i + 1)}>{d}</MenuItem>)}</TextField>
              : <TextField select fullWidth label="Day of month" value={dayOfMonth} onChange={(e) => setDayOfMonth(e.target.value)}>
                  {Array.from({ length: 28 }, (_, i) => <MenuItem key={i} value={String(i + 1)}>{ordinal(i + 1)}</MenuItem>)}</TextField>}
          </Stack>
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <TextField fullWidth label="Started on" type="date" value={startDate} onChange={(e) => setStartDate(e.target.value)} InputLabelProps={{ shrink: true }} />
            <TextField fullWidth label="Ends on (optional)" type="date" value={endDate} onChange={(e) => setEndDate(e.target.value)} InputLabelProps={{ shrink: true }} />
            <TextField fullWidth label="Yearly step-up %" type="number" value={stepUp} onChange={(e) => setStepUp(e.target.value)}
                       inputProps={{ min: 0, max: 100, step: 'any' }} helperText="Optional" />
          </Stack>
          <TextField label="Notes" value={notes} onChange={(e) => setNotes(e.target.value)} inputProps={{ maxLength: 500 }} />
          <Typography variant="caption" color="text.secondary">
            This only tracks the SIP. Set up or change the mandate itself with your fund house or broker.
          </Typography>
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" disabled={!valid || busy} onClick={save}>Save</Button></DialogActions>
    </Dialog>
  );
}

function RecordDialog({ target, onClose, onSaved }: { target: RecordTarget; onClose: () => void; onSaved: () => void }) {
  const [tradeDate, setTradeDate] = useState(target.dueDate > today() ? today() : target.dueDate);
  const [amount, setAmount] = useState(String(target.amount));
  const [units, setUnits] = useState('');
  const [charges, setCharges] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const save = async () => {
    setBusy(true); setError(null);
    try {
      await api.post(`/sips/${target.plan.id}/record`, { dueDate: target.dueDate, tradeDate, amount, units, charges: charges || undefined });
      onSaved();
    } catch (e) { setError(errorMessage(e)); } finally { setBusy(false); }
  };
  return (
    <Dialog open onClose={onClose} maxWidth="xs" fullWidth>
      <DialogTitle>Record a payment</DialogTitle>
      <DialogContent>
        <Stack spacing={2} sx={{ mt: 1 }}>
          {error && <Alert severity="error">{error}</Alert>}
          <Typography variant="body2">{target.plan.instrumentName}, instalment due {formatDate(target.dueDate)}.</Typography>
          <TextField label="Allotment date" type="date" value={tradeDate} onChange={(e) => setTradeDate(e.target.value)} InputLabelProps={{ shrink: true }}
                     inputProps={{ max: today() }} />
          <TextField label="Amount invested (₹)" type="number" value={amount} onChange={(e) => setAmount(e.target.value)} inputProps={{ min: 0, step: 'any' }} />
          <TextField label={target.plan.mutualFund === false ? 'Shares' : 'Units allotted'} type="number" value={units} onChange={(e) => setUnits(e.target.value)}
                     inputProps={{ min: 0, step: 'any' }} helperText="As shown on the statement" />
          <TextField label="Stamp duty / charges (₹)" type="number" value={charges} onChange={(e) => setCharges(e.target.value)} inputProps={{ min: 0, step: 'any' }}
                     helperText="Optional" />
          <Typography variant="caption" color="text.secondary">Adds a purchase to your ledger. Record only what was actually debited; this does not place an order.</Typography>
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={busy || !(Number(amount) > 0) || !(Number(units) > 0)} onClick={save}>Record</Button></DialogActions>
    </Dialog>
  );
}
