import { Alert, Box, Button, Card, CardContent, CardHeader, Chip, Dialog, DialogActions, DialogContent, DialogTitle, Grid, IconButton, LinearProgress,
  Menu, MenuItem, Stack, Table, TableBody, TableCell, TableContainer, TableHead, TableRow, TextField, Tooltip, Typography, useTheme } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import MoreIcon from '@mui/icons-material/MoreVert';
import WarningIcon from '@mui/icons-material/WarningAmberOutlined';
import { useState } from 'react';
import { Area, CartesianGrid, ComposedChart, Legend, Line, ResponsiveContainer, Tooltip as ChartTooltip, XAxis, YAxis } from 'recharts';
import { api, errorMessage } from '../api/client';
import type { FamilyMember, NetWorth, NwCategory, NwCompounding, NwItem, NwKind, NwLine, NwValue } from '../api/types';
import { NW_ASSET_CATEGORIES, NW_LIABILITY_CATEGORIES } from '../api/types';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { MemberScope } from '../components/MemberScope';
import { Money } from '../components/Money';
import { PageHeader } from '../components/PageHeader';
import { EmptyState, ErrorState, Loading } from '../components/States';
import { formatDate, formatMoney, humanize, isoDate } from '../utils/format';
import { useApi } from '../utils/useApi';

const today = () => isoDate();
const compact = (v: number) => Math.abs(v) >= 1e7 ? `₹${(v / 1e7).toFixed(1)}Cr` : Math.abs(v) >= 1e5 ? `₹${(v / 1e5).toFixed(1)}L` : `₹${Math.round(v / 1000)}k`;
const SOURCE: Record<string, string> = { CALCULATED: 'Calculated from terms', MANUAL: 'Entered', STATEMENT: 'From a statement', CLOSED: 'Closed' };
const CATEGORY_LABEL: Record<NwCategory, string> = {
  FIXED_DEPOSIT: 'Fixed deposit', RECURRING_DEPOSIT: 'Recurring deposit', BANK_BALANCE: 'Bank balance', PHYSICAL_GOLD: 'Physical gold',
  SOVEREIGN_GOLD_BOND: 'Sovereign gold bond', BOND: 'Bond', PPF: 'PPF', EPF: 'EPF', NPS: 'NPS', REAL_ESTATE: 'Real estate',
  INSURANCE: 'Insurance (surrender value)', CRYPTO: 'Cryptocurrency', CASH: 'Cash', OTHER_ASSET: 'Other asset',
  HOME_LOAN: 'Home loan', PERSONAL_LOAN: 'Personal loan', VEHICLE_LOAN: 'Vehicle loan', EDUCATION_LOAN: 'Education loan',
  CREDIT_CARD: 'Credit card', OTHER_LIABILITY: 'Other liability',
};

function Stat({ label, value, hint, color }: { label: string; value: React.ReactNode; hint?: React.ReactNode; color?: string }) {
  return (
    <Card sx={{ height: '100%' }}><CardContent>
      <Typography variant="body2" color="text.secondary">{label}</Typography>
      <Typography sx={{ mt: 0.5, fontSize: 22, fontWeight: 700, color }}>{value}</Typography>
      {hint && <Typography variant="caption" color="text.secondary">{hint}</Typography>}
    </CardContent></Card>
  );
}

function Breakdown({ title, lines, total }: { title: string; lines: NwLine[]; total: number }) {
  return (
    <Card sx={{ height: '100%' }}>
      <CardHeader title={title} subheader={formatMoney(total)} />
      <CardContent sx={{ pt: 0 }}>
        {!lines.length ? <Typography variant="body2" color="text.secondary">Nothing recorded</Typography> : (
          <Stack spacing={1.5}>{lines.map((l) => {
            const valued = l.amount != null;
            const pct = valued && total > 0 ? (Number(l.amount) / total) * 100 : 0;
            return (
              <Box key={l.key}>
                <Stack direction="row" justifyContent="space-between">
                  <Typography variant="body2">{l.label}
                    {l.notValued > 0 && <Tooltip title={`${l.notValued} without a value (left out)`}><WarningIcon fontSize="inherit" color="warning" sx={{ ml: 0.5, verticalAlign: 'middle' }} /></Tooltip>}
                  </Typography>
                  {valued ? <Typography variant="body2"><Money value={l.amount} /> <Typography component="span" variant="caption" color="text.secondary">{pct.toFixed(1)}%</Typography></Typography>
                    : <Typography variant="body2" color="text.secondary">No value yet</Typography>}
                </Stack>
                <LinearProgress variant="determinate" value={Math.min(100, pct)} sx={{ height: 6, borderRadius: 3, mt: 0.5 }} color={l.kind === 'ASSET' ? 'primary' : 'error'} />
              </Box>);
          })}</Stack>)}
      </CardContent>
    </Card>
  );
}

function stateChip(i: NwItem) {
  if (i.state === 'NOT_VALUED') return <Chip size="small" color="warning" variant="outlined" label="No value yet" />;
  if (i.state === 'CLOSED') return <Chip size="small" label={`Closed ${formatDate(i.closedOn)}`} />;
  if (i.state === 'MATURED') return <Chip size="small" color="info" variant="outlined" label={`Matured ${formatDate(i.maturityDate)}`} />;
  if (i.state === 'NOT_STARTED') return <Chip size="small" variant="outlined" label="Not started" />;
  if (i.stale) return <Chip size="small" color="warning" variant="outlined" label="Update due" />;
  return null;
}

export default function NetWorthPage() {
  const theme = useTheme();
  const [scope, setScope] = useState<number[]>([]);
  const members = useApi(() => api.get<FamilyMember[]>('/family-members').then((r) => r.data), []);
  const nw = useApi(() => api.get<NetWorth>('/net-worth', { params: { memberIds: scope.length ? scope : undefined }, paramsSerializer: { indexes: null } })
    .then((r) => r.data), [scope.join()]);
  const [editing, setEditing] = useState<{ kind: NwKind; item?: NwItem } | null>(null);
  const [valueFor, setValueFor] = useState<NwItem | null>(null);
  const [historyFor, setHistoryFor] = useState<NwItem | null>(null);
  const [closing, setClosing] = useState<NwItem | null>(null);
  const [removing, setRemoving] = useState<NwItem | null>(null);
  const [menu, setMenu] = useState<{ el: HTMLElement; item: NwItem } | null>(null);
  const [error, setError] = useState<string | null>(null);

  if (nw.loading && !nw.data) return <Loading />;
  if (nw.error || !nw.data) return <ErrorState message={nw.error ?? 'Unavailable'} onRetry={nw.reload} />;
  const x = nw.data;
  const chart = x.history.map((p) => ({ t: new Date(`${p.date}T00:00:00`).getTime(), 'Net worth': Number(p.netWorth), Assets: Number(p.investments) + Number(p.otherAssets),
    Liabilities: Number(p.liabilities), complete: p.complete }));
  const reopen = async (i: NwItem) => {
    try { await api.post(`/net-worth/items/${i.id}/reopen`); nw.reload(); } catch (e) { setError(errorMessage(e)); }
  };

  return (
    <>
      <PageHeader title="Net Worth" subtitle={`Everything the family owns minus what it owes, as of ${formatDate(x.asOf)}`}
                  actions={<Stack direction="row" spacing={1} alignItems="center">
                    {members.data && <MemberScope members={members.data} value={scope} onChange={setScope} />}
                    <Button variant="contained" startIcon={<AddIcon />} onClick={() => setEditing({ kind: 'ASSET' })}>Asset</Button>
                    <Button variant="outlined" startIcon={<AddIcon />} onClick={() => setEditing({ kind: 'LIABILITY' })}>Liability</Button>
                  </Stack>} />
      {error && <Alert severity="error" sx={{ mb: 2 }} onClose={() => setError(null)}>{error}</Alert>}
      {!x.investmentsComplete && <Alert severity="warning" sx={{ mb: 2 }}>{x.unpricedHoldings} investment holding(s) have no current price and are left out of the totals.</Alert>}

      <Grid container spacing={2} sx={{ mb: 2 }}>
        <Grid item xs={6} md={3}><Stat label="Net worth" value={formatMoney(x.netWorth)} color={Number(x.netWorth) < 0 ? 'error.main' : undefined}
                                          hint="Total assets − total liabilities" /></Grid>
        <Grid item xs={6} md={3}><Stat label="Total assets" value={formatMoney(x.totalAssets)}
                                          hint={`Investments ${formatMoney(x.investments)} · other ${formatMoney(x.otherAssets)}`} /></Grid>
        <Grid item xs={6} md={3}><Stat label="Liabilities" value={formatMoney(x.liabilities)} hint="Outstanding loan balances" /></Grid>
        <Grid item xs={6} md={3}><Stat label="Values to update" value={x.notValued + x.stale}
                                          hint={`${x.notValued} without a value · ${x.stale} older than 6 months`} /></Grid>
      </Grid>

      {chart.length > 1 && (
        <Card sx={{ mb: 2 }}>
          <CardHeader title="Over time" subheader={`Month-end values${x.historyUpdating ? ' (daily values are being rebuilt)' : ''}`} />
          <CardContent sx={{ height: 300 }}>
            <ResponsiveContainer>
              <ComposedChart data={chart}>
                <CartesianGrid strokeDasharray="3 3" stroke={theme.palette.divider} />
                <XAxis dataKey="t" type="number" scale="time" domain={['dataMin', 'dataMax']} minTickGap={30}
                       tickFormatter={(t: number) => new Date(t).toLocaleDateString('en-IN', { month: 'short', year: '2-digit' })} stroke={theme.palette.text.secondary} />
                <YAxis tickFormatter={compact} width={70} stroke={theme.palette.text.secondary} />
                <ChartTooltip formatter={(v: number) => formatMoney(v)} labelFormatter={(t: number) => formatDate(isoDate(new Date(t)))}
                              contentStyle={{ background: theme.palette.background.paper, border: `1px solid ${theme.palette.divider}` }} />
                <Legend />
                <Area type="monotone" dataKey="Net worth" stroke={theme.palette.primary.main} fill={theme.palette.primary.main} fillOpacity={0.15} strokeWidth={2} />
                <Line type="monotone" dataKey="Assets" stroke={theme.palette.success.main} dot={false} />
                <Line type="monotone" dataKey="Liabilities" stroke={theme.palette.error.main} dot={false} strokeDasharray="4 3" />
              </ComposedChart>
            </ResponsiveContainer>
          </CardContent>
        </Card>)}

      <Grid container spacing={2} sx={{ mb: 2 }}>
        <Grid item xs={12} md={7}><Breakdown title="Assets" lines={x.assets} total={Number(x.totalAssets)} /></Grid>
        <Grid item xs={12} md={5}><Breakdown title="Liabilities" lines={x.liabilityLines} total={Number(x.liabilities)} /></Grid>
      </Grid>

      {x.byMember.length > 1 && (
        <Card sx={{ mb: 2 }}><CardHeader title="By family member" />
          <TableContainer><Table size="small">
            <TableHead><TableRow><TableCell>Member</TableCell><TableCell align="right">Investments</TableCell><TableCell align="right">Other assets</TableCell>
              <TableCell align="right">Liabilities</TableCell><TableCell align="right">Net worth</TableCell></TableRow></TableHead>
            <TableBody>{x.byMember.map((m) => (
              <TableRow key={m.memberId}><TableCell>{m.memberName}</TableCell><TableCell align="right"><Money value={m.investments} /></TableCell>
                <TableCell align="right"><Money value={m.otherAssets} /></TableCell><TableCell align="right"><Money value={m.liabilities} /></TableCell>
                <TableCell align="right"><strong><Money value={m.netWorth} /></strong></TableCell></TableRow>))}
            </TableBody>
          </Table></TableContainer>
        </Card>)}

      <Card sx={{ mb: 2 }}>
        <CardHeader title="Assets and liabilities outside your investments"
                    subheader="Deposits, property, gold, retirement accounts and loans. Stocks and funds come from your transactions." />
        {!x.items.length ? <EmptyState title="Nothing recorded yet" hint="Add fixed deposits, PPF/EPF, property, gold or loans to see your full net worth."
                                       action={<Button startIcon={<AddIcon />} onClick={() => setEditing({ kind: 'ASSET' })}>Add an asset</Button>} /> : (
          <TableContainer><Table size="small">
            <TableHead><TableRow><TableCell>Name</TableCell><TableCell>Type</TableCell><TableCell>Member</TableCell><TableCell align="right">Value</TableCell>
              <TableCell>Valued on</TableCell><TableCell>Source</TableCell><TableCell /><TableCell /></TableRow></TableHead>
            <TableBody>{x.items.map((i) => (
              <TableRow key={i.id} hover sx={{ opacity: i.state === 'CLOSED' ? 0.6 : 1 }}>
                <TableCell>{i.name}{i.institution && <Typography variant="caption" display="block" color="text.secondary">{i.institution}</Typography>}</TableCell>
                <TableCell>{CATEGORY_LABEL[i.category]}{i.kind === 'LIABILITY' && <Chip size="small" color="error" variant="outlined" label="Owed" sx={{ ml: 1 }} />}</TableCell>
                <TableCell>{i.memberName}</TableCell>
                <TableCell align="right">{i.familyShare != null ? <Money value={i.familyShare} /> : '—'}
                  {Number(i.ownershipPct) < 100 && i.value != null &&
                    <Typography variant="caption" display="block" color="text.secondary">{Number(i.ownershipPct)}% of {formatMoney(i.value)}</Typography>}
                </TableCell>
                <TableCell>{i.valueAsOf ? formatDate(i.valueAsOf) : '—'}</TableCell>
                <TableCell>{i.source ? SOURCE[i.source] ?? humanize(i.source) : '—'}
                  {i.principal != null && <Typography variant="caption" display="block" color="text.secondary">
                    {formatMoney(i.principal)} at {Number(i.interestRatePct)}% {humanize(i.compounding ?? '').toLowerCase()}</Typography>}</TableCell>
                <TableCell>{stateChip(i)}</TableCell>
                <TableCell align="right"><IconButton size="small" aria-label="Item actions" onClick={(e) => setMenu({ el: e.currentTarget, item: i })}><MoreIcon /></IconButton></TableCell>
              </TableRow>))}
            </TableBody>
          </Table></TableContainer>)}
      </Card>
      <Stack spacing={0.5}>{x.notes.map((n) => <Typography key={n} variant="caption" color="text.secondary">• {n}</Typography>)}</Stack>

      <Menu anchorEl={menu?.el} open={!!menu} onClose={() => setMenu(null)}>
        {menu && menu.item.principal == null && menu.item.state !== 'CLOSED' &&
          <MenuItem onClick={() => { setValueFor(menu.item); setMenu(null); }}>{menu.item.kind === 'ASSET' ? 'Update value' : 'Update balance'}</MenuItem>}
        {menu && menu.item.principal == null && <MenuItem onClick={() => { setHistoryFor(menu.item); setMenu(null); }}>Value history</MenuItem>}
        {menu && <MenuItem onClick={() => { setEditing({ kind: menu.item.kind, item: menu.item }); setMenu(null); }}>Edit details</MenuItem>}
        {menu && menu.item.state !== 'CLOSED' && <MenuItem onClick={() => { setClosing(menu.item); setMenu(null); }}>
          {menu.item.kind === 'ASSET' ? 'Mark sold / closed' : 'Mark repaid'}</MenuItem>}
        {menu?.item.state === 'CLOSED' && <MenuItem onClick={() => { reopen(menu.item); setMenu(null); }}>Reopen</MenuItem>}
        {menu && <MenuItem sx={{ color: 'error.main' }} onClick={() => { setRemoving(menu.item); setMenu(null); }}>Remove</MenuItem>}
      </Menu>
      {removing && <ConfirmDialog open danger title="Remove this item?" confirmLabel="Remove"
        message={`${removing.name} will no longer count towards net worth. Its value history stays in the audit trail.`}
        onCancel={() => setRemoving(null)}
        onConfirm={async () => { try { await api.delete(`/net-worth/items/${removing.id}`); nw.reload(); } catch (e) { setError(errorMessage(e)); } setRemoving(null); }} />}
      {editing && <ItemDialog kind={editing.kind} item={editing.item} members={members.data ?? []} onClose={() => setEditing(null)}
                              onSaved={() => { setEditing(null); nw.reload(); }} />}
      {valueFor && <ValueDialog item={valueFor} onClose={() => setValueFor(null)} onSaved={() => { setValueFor(null); nw.reload(); }} />}
      {historyFor && <HistoryDialog item={historyFor} onClose={() => { setHistoryFor(null); nw.reload(); }} />}
      {closing && <CloseDialog item={closing} onClose={() => setClosing(null)} onSaved={() => { setClosing(null); nw.reload(); }} />}
    </>
  );
}

function ItemDialog({ kind, item, members, onClose, onSaved }: { kind: NwKind; item?: NwItem; members: FamilyMember[]; onClose: () => void; onSaved: () => void }) {
  const editable = members.filter((m) => m.canEdit);
  const cats = kind === 'ASSET' ? NW_ASSET_CATEGORIES : NW_LIABILITY_CATEGORIES;
  const [memberId, setMemberId] = useState<number | ''>(item?.familyMemberId ?? (editable.length === 1 ? editable[0].id : ''));
  const [category, setCategory] = useState<NwCategory>(item?.category ?? cats[0]);
  const [name, setName] = useState(item?.name ?? '');
  const [institution, setInstitution] = useState(item?.institution ?? '');
  const [ownership, setOwnership] = useState(String(item?.ownershipPct ?? 100));
  const [calculated, setCalculated] = useState(item ? item.principal != null : false);
  const [principal, setPrincipal] = useState(item?.principal != null ? String(item.principal) : '');
  const [rate, setRate] = useState(item?.interestRatePct != null ? String(item.interestRatePct) : '');
  const [compounding, setCompounding] = useState<NwCompounding>(item?.compounding ?? 'QUARTERLY');
  const [startDate, setStartDate] = useState(item?.startDate ?? '');
  const [maturityDate, setMaturityDate] = useState(item?.maturityDate ?? '');
  const [emi, setEmi] = useState(item?.emi != null ? String(item.emi) : '');
  const [value, setValue] = useState('');
  const [valueAsOf, setValueAsOf] = useState(today());
  const [notes, setNotes] = useState(item?.notes ?? '');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const isFd = category === 'FIXED_DEPOSIT';
  const useTerms = isFd && calculated;

  const save = async () => {
    setBusy(true); setError(null);
    const body = {
      familyMemberId: memberId, category, name, institution: institution || undefined, ownershipPct: ownership || undefined,
      principal: useTerms ? principal : undefined, interestRatePct: useTerms ? rate : undefined, compounding: useTerms ? compounding : undefined,
      startDate: startDate || undefined, maturityDate: maturityDate || undefined, emi: kind === 'LIABILITY' && emi ? emi : undefined,
      notes: notes || undefined, currentValue: !item && !useTerms && value ? value : undefined, valueAsOf: !item && !useTerms && value ? valueAsOf : undefined,
    };
    try { if (item) await api.put(`/net-worth/items/${item.id}`, body); else await api.post('/net-worth/items', body); onSaved(); }
    catch (e) { setError(errorMessage(e)); } finally { setBusy(false); }
  };
  const valid = memberId !== '' && name.trim() && (!useTerms || (Number(principal) > 0 && rate !== '' && startDate));

  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>{item ? `Edit ${item.name}` : kind === 'ASSET' ? 'Add an asset' : 'Add a liability'}</DialogTitle>
      <DialogContent>
        <Stack spacing={2} sx={{ mt: 1 }}>
          {error && <Alert severity="error">{error}</Alert>}
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <TextField select fullWidth label="Type" value={category} onChange={(e) => setCategory(e.target.value as NwCategory)}>
              {cats.map((c) => <MenuItem key={c} value={c}>{CATEGORY_LABEL[c]}</MenuItem>)}</TextField>
            <TextField select fullWidth label="Family member" value={memberId} onChange={(e) => setMemberId(Number(e.target.value))}>
              {editable.map((m) => <MenuItem key={m.id} value={m.id}>{m.fullName}</MenuItem>)}</TextField>
          </Stack>
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <TextField fullWidth label="Name" value={name} onChange={(e) => setName(e.target.value)} inputProps={{ maxLength: 200 }}
                       placeholder={kind === 'ASSET' ? 'e.g. SBI FD 2025' : 'e.g. HDFC home loan'} />
            <TextField fullWidth label={kind === 'ASSET' ? 'Bank / institution' : 'Lender'} value={institution} onChange={(e) => setInstitution(e.target.value)} inputProps={{ maxLength: 150 }} />
          </Stack>
          {isFd && (
            <TextField select label="How to value it" value={calculated ? 'calc' : 'manual'} onChange={(e) => setCalculated(e.target.value === 'calc')}>
              <MenuItem value="calc">Calculate from the deposit terms (interest accrued to date)</MenuItem>
              <MenuItem value="manual">I'll enter the value</MenuItem>
            </TextField>)}
          {useTerms && (
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              <TextField fullWidth label="Amount deposited (₹)" type="number" value={principal} onChange={(e) => setPrincipal(e.target.value)} inputProps={{ min: 0, step: 'any' }} />
              <TextField fullWidth label="Interest rate % a year" type="number" value={rate} onChange={(e) => setRate(e.target.value)} inputProps={{ min: 0, max: 50, step: 'any' }} />
              <TextField select fullWidth label="Compounding" value={compounding} onChange={(e) => setCompounding(e.target.value as NwCompounding)}>
                {(['QUARTERLY', 'MONTHLY', 'HALF_YEARLY', 'YEARLY', 'SIMPLE'] as NwCompounding[]).map((c) => <MenuItem key={c} value={c}>{c === 'SIMPLE' ? 'Simple interest' : humanize(c)}</MenuItem>)}
              </TextField>
            </Stack>)}
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <TextField fullWidth label={useTerms ? 'Start date' : 'Start date (optional)'} type="date" value={startDate} onChange={(e) => setStartDate(e.target.value)} InputLabelProps={{ shrink: true }} />
            <TextField fullWidth label={kind === 'ASSET' ? 'Maturity (optional)' : 'Loan ends (optional)'} type="date" value={maturityDate}
                       onChange={(e) => setMaturityDate(e.target.value)} InputLabelProps={{ shrink: true }} />
            <TextField fullWidth label="Family's share %" type="number" value={ownership} onChange={(e) => setOwnership(e.target.value)}
                       inputProps={{ min: 0.01, max: 100, step: 'any' }} helperText="Less than 100 if held with someone outside the family" />
          </Stack>
          {kind === 'LIABILITY' && <TextField label="EMI (₹, optional)" type="number" value={emi} onChange={(e) => setEmi(e.target.value)} inputProps={{ min: 0, step: 'any' }} />}
          {!item && !useTerms && (
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              <TextField fullWidth label={kind === 'ASSET' ? 'Current value (₹)' : 'Outstanding balance (₹)'} type="number" value={value}
                         onChange={(e) => setValue(e.target.value)} inputProps={{ min: 0, step: 'any' }} helperText="Optional; you can add it later" />
              <TextField fullWidth label="As of" type="date" value={valueAsOf} onChange={(e) => setValueAsOf(e.target.value)} InputLabelProps={{ shrink: true }} inputProps={{ max: today() }} />
            </Stack>)}
          <TextField label="Notes" value={notes} onChange={(e) => setNotes(e.target.value)} inputProps={{ maxLength: 500 }} />
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" disabled={!valid || busy} onClick={save}>Save</Button></DialogActions>
    </Dialog>
  );
}

function ValueDialog({ item, onClose, onSaved }: { item: NwItem; onClose: () => void; onSaved: () => void }) {
  const [asOf, setAsOf] = useState(today());
  const [amount, setAmount] = useState('');
  const [source, setSource] = useState<'MANUAL' | 'STATEMENT'>('MANUAL');
  const [note, setNote] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const save = async () => {
    setBusy(true); setError(null);
    try { await api.post(`/net-worth/items/${item.id}/values`, { asOf, amount, source, note: note || undefined }); onSaved(); }
    catch (e) { setError(errorMessage(e)); } finally { setBusy(false); }
  };
  return (
    <Dialog open onClose={onClose} maxWidth="xs" fullWidth>
      <DialogTitle>{item.kind === 'ASSET' ? 'Update value' : 'Update balance'}</DialogTitle>
      <DialogContent>
        <Stack spacing={2} sx={{ mt: 1 }}>
          {error && <Alert severity="error">{error}</Alert>}
          <Typography variant="body2">{item.name}{item.value != null && <> · last {formatMoney(item.value)} on {formatDate(item.valueAsOf)}</>}</Typography>
          <TextField label={item.kind === 'ASSET' ? 'Value (₹)' : 'Outstanding (₹)'} type="number" value={amount} onChange={(e) => setAmount(e.target.value)} inputProps={{ min: 0, step: 'any' }} autoFocus />
          <TextField label="As of" type="date" value={asOf} onChange={(e) => setAsOf(e.target.value)} InputLabelProps={{ shrink: true }} inputProps={{ max: today() }} />
          <TextField select label="Source" value={source} onChange={(e) => setSource(e.target.value as 'MANUAL' | 'STATEMENT')}>
            <MenuItem value="MANUAL">My estimate</MenuItem><MenuItem value="STATEMENT">From a statement</MenuItem></TextField>
          <TextField label="Note (optional)" value={note} onChange={(e) => setNote(e.target.value)} inputProps={{ maxLength: 300 }} />
          <Typography variant="caption" color="text.secondary">Earlier values are kept as history.</Typography>
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" disabled={busy || amount === '' || Number(amount) < 0} onClick={save}>Save</Button></DialogActions>
    </Dialog>
  );
}

function HistoryDialog({ item, onClose }: { item: NwItem; onClose: () => void }) {
  const values = useApi(() => api.get<NwValue[]>(`/net-worth/items/${item.id}/values`).then((r) => r.data), [item.id]);
  const [error, setError] = useState<string | null>(null);
  const [removing, setRemoving] = useState<NwValue | null>(null);
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Value history · {item.name}</DialogTitle>
      <DialogContent>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        {values.loading ? <Loading /> : !values.data?.length ? <Typography color="text.secondary">No values recorded yet.</Typography> : (
          <TableContainer><Table size="small">
            <TableHead><TableRow><TableCell>As of</TableCell><TableCell align="right">Amount</TableCell><TableCell>Source</TableCell><TableCell>Note</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>{values.data.map((v) => (
              <TableRow key={v.id}><TableCell>{formatDate(v.asOf)}</TableCell><TableCell align="right"><Money value={v.amount} /></TableCell>
                <TableCell>{SOURCE[v.source]}</TableCell><TableCell>{v.note ?? ''}</TableCell>
                <TableCell align="right"><IconButton size="small" aria-label="Remove value" onClick={() => setRemoving(v)}><DeleteIcon fontSize="small" /></IconButton></TableCell>
              </TableRow>))}
            </TableBody>
          </Table></TableContainer>)}
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
      {removing && <ConfirmDialog open danger title="Remove this value?" confirmLabel="Remove"
        message={`${formatMoney(removing.amount)} on ${formatDate(removing.asOf)} will be removed. The removal is kept in the audit trail.`}
        onCancel={() => setRemoving(null)}
        onConfirm={async () => { try { await api.delete(`/net-worth/items/${item.id}/values/${removing.id}`); values.reload(); } catch (e) { setError(errorMessage(e)); } setRemoving(null); }} />}
    </Dialog>
  );
}

function CloseDialog({ item, onClose, onSaved }: { item: NwItem; onClose: () => void; onSaved: () => void }) {
  const [closedOn, setClosedOn] = useState(today());
  const [error, setError] = useState<string | null>(null);
  const save = async () => {
    try { await api.post(`/net-worth/items/${item.id}/close`, { closedOn }); onSaved(); } catch (e) { setError(errorMessage(e)); }
  };
  return (
    <Dialog open onClose={onClose} maxWidth="xs" fullWidth>
      <DialogTitle>{item.kind === 'ASSET' ? 'Mark sold or closed' : 'Mark repaid'}</DialogTitle>
      <DialogContent>
        <Stack spacing={2} sx={{ mt: 1 }}>
          {error && <Alert severity="error">{error}</Alert>}
          <Typography variant="body2">{item.name} counts as zero from this date. Earlier months keep their values.</Typography>
          <TextField label={item.kind === 'ASSET' ? 'Closed on' : 'Repaid on'} type="date" value={closedOn} onChange={(e) => setClosedOn(e.target.value)}
                     InputLabelProps={{ shrink: true }} inputProps={{ max: today() }} />
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" onClick={save}>Save</Button></DialogActions>
    </Dialog>
  );
}
