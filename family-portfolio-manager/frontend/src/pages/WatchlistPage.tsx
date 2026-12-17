import { Alert, Badge, Box, Button, Card, CardContent, CardHeader, Chip, Dialog, DialogActions, DialogContent, DialogTitle, IconButton, Menu, MenuItem,
  Stack, Tab, Table, TableBody, TableCell, TableContainer, TableHead, TableRow, Tabs, TextField, ToggleButton, ToggleButtonGroup, Tooltip, Typography,
  useTheme } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import ArrowDropDownIcon from '@mui/icons-material/ArrowDropDown';
import ArrowDropUpIcon from '@mui/icons-material/ArrowDropUp';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import MoreIcon from '@mui/icons-material/MoreVert';
import NotificationsIcon from '@mui/icons-material/NotificationsActiveOutlined';
import RefreshIcon from '@mui/icons-material/Refresh';
import { useMemo, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { CartesianGrid, Line, LineChart, ResponsiveContainer, Tooltip as ChartTooltip, XAxis, YAxis } from 'recharts';
import { api, errorMessage } from '../api/client';
import type { AlertKind, Inbox, Instrument, PriceAlertView, WatchItem, WatchlistOverview, WatchlistView } from '../api/types';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { InstrumentPicker } from '../components/InstrumentPicker';
import { PageHeader } from '../components/PageHeader';
import { QualityChip } from '../components/QualityChip';
import { EmptyState, ErrorState, Loading } from '../components/States';
import { formatDate, isoDate } from '../utils/format';
import { useApi } from '../utils/useApi';

const PERIODS = ['1W', '1M', '3M', '1Y'] as const;
const KINDS: { kind: AlertKind; label: string; unit: string }[] = [
  { kind: 'PRICE_ABOVE', label: 'Price at or above', unit: 'price' },
  { kind: 'PRICE_BELOW', label: 'Price at or below', unit: 'price' },
  { kind: 'DAY_MOVE_DOWN', label: 'Falls in a day by', unit: '%' },
  { kind: 'DAY_MOVE_UP', label: 'Rises in a day by', unit: '%' },
  { kind: 'DAY_MOVE', label: 'Moves in a day (either way) by', unit: '%' },
];
const price = (v?: number, ccy = 'INR') => v == null ? '—'
  : new Intl.NumberFormat('en-IN', { style: 'currency', currency: ccy, minimumFractionDigits: 2, maximumFractionDigits: 4 }).format(v);

/** Percentage change with colour, arrow and sign, so colour is never the only cue. Missing = a dash, never 0%. */
function Pct({ v }: { v?: number | null }) {
  if (v == null) return <Typography component="span" variant="body2" color="text.secondary">—</Typography>;
  const up = v > 0, down = v < 0;
  return (
    <Box component="span" sx={{ display: 'inline-flex', alignItems: 'center', whiteSpace: 'nowrap', color: up ? 'success.main' : down ? 'error.main' : 'text.secondary' }}>
      {up && <ArrowDropUpIcon fontSize="small" />}{down && <ArrowDropDownIcon fontSize="small" />}
      <Typography component="span" variant="body2" sx={{ fontWeight: 600, fontVariantNumeric: 'tabular-nums' }}>{up ? '+' : ''}{Number(v).toFixed(2)}%</Typography>
    </Box>
  );
}

export default function WatchlistPage() {
  const [params, setParams] = useSearchParams();
  const o = useApi(() => api.get<WatchlistOverview>('/watchlists').then((r) => r.data), []);
  const inbox = useApi(() => api.get<Inbox>('/notifications', { params: { limit: 20 } }).then((r) => r.data), []);
  const [error, setError] = useState<string | null>(null);
  const [info, setInfo] = useState<string | null>(null);
  const [naming, setNaming] = useState<{ list?: WatchlistView } | null>(null);
  const [deleting, setDeleting] = useState<WatchlistView | null>(null);
  const [adding, setAdding] = useState<Instrument | null>(null);
  const [busy, setBusy] = useState(false);
  const [menu, setMenu] = useState<{ el: HTMLElement; item: WatchItem } | null>(null);
  const [chartFor, setChartFor] = useState<WatchItem | null>(null);
  const [alertsFor, setAlertsFor] = useState<number | null>(null);
  const [notesFor, setNotesFor] = useState<WatchItem | null>(null);
  const [removing, setRemoving] = useState<WatchItem | null>(null);

  const lists = o.data?.watchlists ?? [];
  const selected = lists.find((l) => String(l.id) === params.get('list')) ?? lists[0];
  const alertItem = selected?.items.find((i) => i.id === alertsFor) ?? null;
  const priceAlerts = (inbox.data?.items ?? []).filter((n) => n.type === 'PRICE_ALERT');
  const reload = () => { o.reload(); inbox.reload(); };
  const run = async (fn: () => Promise<unknown>) => {
    setError(null);
    try { await fn(); reload(); } catch (e) { setError(errorMessage(e)); }
  };

  if (o.loading && !o.data) return <Loading />;
  if (o.error || !o.data) return <ErrorState message={o.error ?? 'Unavailable'} onRetry={o.reload} />;

  const add = async () => {
    if (!adding || !selected) return;
    setBusy(true);
    await run(() => api.post(`/watchlists/${selected.id}/items`, { instrumentId: adding.id }));
    setAdding(null); setBusy(false);
  };
  const refresh = async () => {
    if (!selected) return;
    setBusy(true); setInfo(null);
    await run(async () => {
      const r = (await api.post<{ status: string; updated: number; unchanged: number; failed: number; unsupported: number }>(`/watchlists/${selected.id}/refresh`)).data;
      setInfo(`Prices checked: ${r.updated} new, ${r.unchanged} unchanged${r.failed ? `, ${r.failed} failed` : ''}${r.unsupported ? `, ${r.unsupported} without a price source` : ''}.`);
    });
    setBusy(false);
  };

  return (
    <>
      <PageHeader title="Watchlist" subtitle="Follow stocks and funds you don't hold yet, with price and move alerts"
                  actions={<Button variant="contained" startIcon={<AddIcon />} onClick={() => setNaming({})}>New watchlist</Button>} />
      {error && <Alert severity="error" sx={{ mb: 2 }} onClose={() => setError(null)}>{error}</Alert>}
      {info && <Alert severity="info" sx={{ mb: 2 }} onClose={() => setInfo(null)}>{info}</Alert>}

      {!lists.length ? (
        <Card><EmptyState title="No watchlists yet" hint="Create one, add stocks or funds, and set alerts. Alerts only notify you; nothing is ever bought or sold."
                          action={<Button startIcon={<AddIcon />} onClick={() => setNaming({})}>New watchlist</Button>} /></Card>
      ) : (<>
        <Card sx={{ mb: 2 }}>
          <Stack direction={{ xs: 'column', md: 'row' }} alignItems={{ md: 'center' }} justifyContent="space-between" sx={{ px: 2 }}>
            <Tabs value={selected?.id ?? false} onChange={(_, v) => setParams({ list: String(v) })} variant="scrollable" scrollButtons="auto">
              {lists.map((l) => <Tab key={l.id} value={l.id} label={<Stack direction="row" spacing={1} alignItems="center">
                <span>{l.name}</span><Chip size="small" label={l.items.length} /></Stack>} />)}
            </Tabs>
            {selected && <Stack direction="row" spacing={1} sx={{ py: 1 }}>
              <Button size="small" startIcon={<RefreshIcon />} disabled={busy || !selected.items.length} onClick={refresh}>Refresh prices</Button>
              <Button size="small" onClick={() => setNaming({ list: selected })}>Rename</Button>
              <Button size="small" color="error" onClick={() => setDeleting(selected)}>Delete</Button>
            </Stack>}
          </Stack>
        </Card>

        {selected && (
          <Card sx={{ mb: 2 }}>
            <CardHeader title={selected.name} subheader={selected.notes ?? `${selected.activeAlerts} active alert(s)`} />
            <CardContent sx={{ pt: 0 }}>
              <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} alignItems={{ sm: 'flex-start' }} sx={{ mb: 2 }}>
                <Box sx={{ flex: 1 }}><InstrumentPicker value={adding} onChange={setAdding} label="Add a stock or fund" /></Box>
                <Button variant="outlined" startIcon={<AddIcon />} disabled={!adding || busy} onClick={add} sx={{ mt: { sm: 1 } }}>Add</Button>
              </Stack>
              {!selected.items.length ? <EmptyState title="Nothing on this watchlist" hint="Search for a stock or mutual fund above." /> : (
                <TableContainer><Table size="small" sx={{ '& .MuiTableCell-root': { px: 1 } }}>
                  <TableHead><TableRow>
                    <TableCell sx={{ minWidth: 200 }}>Investment</TableCell><TableCell align="right">Price</TableCell><TableCell align="right">Day</TableCell>
                    {PERIODS.map((p) => <TableCell key={p} align="right">{p}</TableCell>)}
                    <TableCell align="right"><Tooltip title="Change since you added it to the watchlist"><span>Since added</span></Tooltip></TableCell>
                    <TableCell>Alerts</TableCell><TableCell />
                  </TableRow></TableHead>
                  <TableBody>{selected.items.map((i) => {
                    const active = i.alerts.filter((a) => a.active).length;
                    const fired = i.alerts.filter((a) => a.triggerCount > 0).length;
                    return (
                      <TableRow key={i.id} hover>
                        <TableCell>
                          <Typography variant="body2" fontWeight={600}>{i.name}</Typography>
                          <Typography variant="caption" color="text.secondary" display="block">
                            {i.symbol ? `${i.symbol}${i.exchange ? ' · ' + i.exchange : ''}` : i.schemeCode ? `Scheme ${i.schemeCode}` : i.assetType}
                          </Typography>
                          {i.notes && <Typography variant="caption" color="text.secondary" display="block" sx={{ fontStyle: 'italic' }}>{i.notes}</Typography>}
                        </TableCell>
                        <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                          <Typography variant="body2" sx={{ fontVariantNumeric: 'tabular-nums' }}>{price(i.price, i.currency)}</Typography>
                          <Stack direction="row" spacing={0.5} justifyContent="flex-end" alignItems="center" sx={{ mt: 0.25 }}>
                            {i.priceDate && <Typography variant="caption" color="text.secondary">{formatDate(i.priceDate)}</Typography>}
                            <QualityChip quality={i.quality} date={i.priceDate} provider={i.provider} />
                          </Stack>
                        </TableCell>
                        <TableCell align="right"><Pct v={i.dayChangePct} /></TableCell>
                        {PERIODS.map((p) => <TableCell key={p} align="right"><Pct v={i.returns[p]} /></TableCell>)}
                        <TableCell align="right">
                          <Tooltip title={i.addedPrice != null ? `From ${price(i.addedPrice, i.currency)} on ${formatDate(i.addedPriceDate)}` : 'No price when added; set from the first price that arrives'}>
                            <span><Pct v={i.sinceAddedPct} /></span></Tooltip>
                        </TableCell>
                        <TableCell sx={{ whiteSpace: 'nowrap' }}>
                          <Button size="small" onClick={() => setAlertsFor(i.id)} startIcon={<Badge color="warning" variant="dot" invisible={!fired}><NotificationsIcon fontSize="small" /></Badge>}>
                            {active ? `${active} on` : 'Set'}
                          </Button>
                        </TableCell>
                        <TableCell align="right"><IconButton size="small" aria-label="Item actions" onClick={(e) => setMenu({ el: e.currentTarget, item: i })}><MoreIcon /></IconButton></TableCell>
                      </TableRow>);
                  })}</TableBody>
                </Table></TableContainer>)}
            </CardContent>
          </Card>)}
      </>)}

      {priceAlerts.length > 0 && (
        <Card sx={{ mb: 2 }}>
          <CardHeader title="Recent alerts" subheader={`${inbox.data?.unread ?? 0} unread`}
                      action={inbox.data?.unread ? <Button size="small" onClick={() => run(() => api.post('/notifications/read-all'))}>Mark all read</Button> : undefined} />
          <TableContainer><Table size="small">
            <TableBody>{priceAlerts.map((n) => (
              <TableRow key={n.id} sx={{ '& td': { fontWeight: n.readAt ? 400 : 600 } }}>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(isoDate(new Date(n.createdAt)))}</TableCell>
                <TableCell>{n.title}<Typography variant="caption" display="block" color="text.secondary">{n.body}</Typography></TableCell>
                <TableCell align="right">{!n.readAt && <Button size="small" onClick={() => run(() => api.post(`/notifications/${n.id}/read`))}>Mark read</Button>}</TableCell>
              </TableRow>))}
            </TableBody>
          </Table></TableContainer>
        </Card>)}
      <Stack spacing={0.5}>{o.data.notes.map((n) => <Typography key={n} variant="caption" color="text.secondary">• {n}</Typography>)}</Stack>

      <Menu anchorEl={menu?.el} open={!!menu} onClose={() => setMenu(null)}>
        {menu && <MenuItem onClick={() => { setChartFor(menu.item); setMenu(null); }}>Price history</MenuItem>}
        {menu && <MenuItem onClick={() => { setAlertsFor(menu.item.id); setMenu(null); }}>Alerts</MenuItem>}
        {menu && <MenuItem onClick={() => { setNotesFor(menu.item); setMenu(null); }}>Notes</MenuItem>}
        {menu && <MenuItem sx={{ color: 'error.main' }} onClick={() => { setRemoving(menu.item); setMenu(null); }}>Remove</MenuItem>}
      </Menu>
      {naming && <NameDialog list={naming.list} onClose={() => setNaming(null)}
                             onSaved={(id) => { setNaming(null); if (id) setParams({ list: String(id) }); o.reload(); }} />}
      {deleting && <ConfirmDialog open danger title={`Delete ${deleting.name}?`} confirmLabel="Delete"
        message={`The watchlist, its ${deleting.items.length} investment(s) and their alerts are removed. Your holdings are not affected.`}
        onCancel={() => setDeleting(null)}
        onConfirm={async () => { await run(() => api.delete(`/watchlists/${deleting.id}`)); setParams({}); setDeleting(null); }} />}
      {removing && <ConfirmDialog open title={`Remove ${removing.name}?`} confirmLabel="Remove" message="Its alerts are removed too."
        onCancel={() => setRemoving(null)} onConfirm={async () => { await run(() => api.delete(`/watchlists/items/${removing.id}`)); setRemoving(null); }} />}
      {chartFor && <ChartDialog item={chartFor} onClose={() => setChartFor(null)} />}
      {alertItem && <AlertsDialog item={alertItem} onClose={() => setAlertsFor(null)} onChanged={reload} />}
      {notesFor && <NotesDialog item={notesFor} onClose={() => setNotesFor(null)} onSaved={() => { setNotesFor(null); o.reload(); }} />}
    </>
  );
}

function NameDialog({ list, onClose, onSaved }: { list?: WatchlistView; onClose: () => void; onSaved: (id?: number) => void }) {
  const [name, setName] = useState(list?.name ?? '');
  const [notes, setNotes] = useState(list?.notes ?? '');
  const [error, setError] = useState<string | null>(null);
  const save = async () => {
    try {
      if (list) { await api.put(`/watchlists/${list.id}`, { name, notes: notes || undefined }); onSaved(); }
      else onSaved((await api.post<WatchlistView>('/watchlists', { name, notes: notes || undefined })).data.id);
    } catch (e) { setError(errorMessage(e)); }
  };
  return (
    <Dialog open onClose={onClose} maxWidth="xs" fullWidth>
      <DialogTitle>{list ? 'Rename watchlist' : 'New watchlist'}</DialogTitle>
      <DialogContent>
        <Stack spacing={2} sx={{ mt: 1 }}>
          {error && <Alert severity="error">{error}</Alert>}
          <TextField autoFocus label="Name" value={name} onChange={(e) => setName(e.target.value)} inputProps={{ maxLength: 100 }} placeholder="e.g. Banks to buy on dips" />
          <TextField label="Notes (optional)" value={notes} onChange={(e) => setNotes(e.target.value)} inputProps={{ maxLength: 500 }} />
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" disabled={!name.trim()} onClick={save}>Save</Button></DialogActions>
    </Dialog>
  );
}

function NotesDialog({ item, onClose, onSaved }: { item: WatchItem; onClose: () => void; onSaved: () => void }) {
  const [notes, setNotes] = useState(item.notes ?? '');
  const [error, setError] = useState<string | null>(null);
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Notes · {item.name}</DialogTitle>
      <DialogContent>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        <TextField autoFocus fullWidth multiline minRows={3} sx={{ mt: 1 }} value={notes} onChange={(e) => setNotes(e.target.value)} inputProps={{ maxLength: 500 }}
                   placeholder="Why you are watching it, what would make you act…" />
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" onClick={async () => { try { await api.put(`/watchlists/items/${item.id}`, { notes: notes || undefined }); onSaved(); } catch (e) { setError(errorMessage(e)); } }}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}

const RANGES = { '1M': 1, '3M': 3, '6M': 6, '1Y': 12, '3Y': 36 } as const;

function ChartDialog({ item, onClose }: { item: WatchItem; onClose: () => void }) {
  const theme = useTheme();
  const [range, setRange] = useState<keyof typeof RANGES>('1Y');
  const from = useMemo(() => { const d = new Date(); d.setMonth(d.getMonth() - RANGES[range]); return isoDate(d); }, [range]);
  const h = useApi(() => api.get<{ date: string; price: number }[]>(`/watchlists/items/${item.id}/history`, { params: { from } }).then((r) => r.data), [item.id, from]);
  // A real time axis: uneven gaps between prices (holidays, sparse history) keep their true width.
  const data = (h.data ?? []).map((p) => ({ t: new Date(`${p.date}T00:00:00`).getTime(), Price: Number(p.price) }));
  return (
    <Dialog open onClose={onClose} maxWidth="md" fullWidth>
      <DialogTitle>
        <Stack direction="row" justifyContent="space-between" alignItems="center">
          <span>{item.name}</span>
          <ToggleButtonGroup size="small" exclusive value={range} onChange={(_, v) => v && setRange(v)}>
            {Object.keys(RANGES).map((r) => <ToggleButton key={r} value={r}>{r}</ToggleButton>)}
          </ToggleButtonGroup>
        </Stack>
      </DialogTitle>
      <DialogContent sx={{ height: 340 }}>
        {h.loading ? <Loading /> : data.length < 2 ? (
          <EmptyState title="Not enough price history yet" hint="History builds up with each daily refresh. The person who runs the app can load past prices from Platform → Market Data (back-fill)." />
        ) : (
          <ResponsiveContainer>
            <LineChart data={data}>
              <CartesianGrid strokeDasharray="3 3" stroke={theme.palette.divider} />
              <XAxis dataKey="t" type="number" scale="time" domain={['dataMin', 'dataMax']}
                     tickFormatter={(t: number) => new Date(t).toLocaleDateString('en-IN', { day: 'numeric', month: 'short', year: '2-digit' })}
                     stroke={theme.palette.text.secondary} minTickGap={30} />
              <YAxis domain={['auto', 'auto']} width={70} stroke={theme.palette.text.secondary} />
              <ChartTooltip formatter={(v: number) => price(v, item.currency)} labelFormatter={(t: number) => formatDate(isoDate(new Date(t)))}
                            contentStyle={{ background: theme.palette.background.paper, border: `1px solid ${theme.palette.divider}` }} />
              <Line type="linear" dataKey="Price" stroke={theme.palette.primary.main} dot={false} strokeWidth={2} />
            </LineChart>
          </ResponsiveContainer>)}
      </DialogContent>
      <DialogActions><Typography variant="caption" color="text.secondary" sx={{ flex: 1, pl: 2 }}>Daily closing prices / NAVs</Typography><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  );
}

function AlertsDialog({ item, onClose, onChanged }: { item: WatchItem; onClose: () => void; onChanged: () => void }) {
  const [kind, setKind] = useState<AlertKind>('PRICE_ABOVE');
  const [threshold, setThreshold] = useState('');
  const [note, setNote] = useState('');
  const [error, setError] = useState<string | null>(null);
  const unit = KINDS.find((k) => k.kind === kind)!.unit;
  const act = async (fn: () => Promise<unknown>) => {
    setError(null);
    try { await fn(); onChanged(); return true; } catch (e) { setError(errorMessage(e)); return false; }
  };
  const add = async () => {
    if (await act(() => api.post(`/watchlists/items/${item.id}/alerts`, { kind, threshold, note: note || undefined }))) { setThreshold(''); setNote(''); }
  };
  const toggle = (a: PriceAlertView) => act(() => api.put(`/watchlists/alerts/${a.id}`, { kind: a.kind, threshold: a.threshold, note: a.note, active: !a.active }));
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Alerts · {item.name}</DialogTitle>
      <DialogContent>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          Latest price {price(item.price, item.currency)}{item.priceDate && ` on ${formatDate(item.priceDate)}`}. Alerts are checked when new prices arrive and appear on this page.
          A price alert turns off after it fires; switch it back on to watch again.
        </Typography>
        {item.alerts.length > 0 && (
          <TableContainer><Table size="small" sx={{ mb: 2 }}>
            <TableBody>{item.alerts.map((a) => (
              <TableRow key={a.id}>
                <TableCell>{a.description}{a.note && <Typography variant="caption" display="block" color="text.secondary">{a.note}</Typography>}</TableCell>
                <TableCell>{a.lastTriggeredAt
                  ? <Typography variant="caption">Fired {a.triggerCount}× · last at {price(a.lastTriggeredPrice, item.currency)} on {formatDate(a.lastTriggeredPriceDate)}</Typography>
                  : <Typography variant="caption" color="text.secondary">Not fired yet</Typography>}</TableCell>
                <TableCell><Chip size="small" clickable color={a.active ? 'success' : 'default'} variant={a.active ? 'filled' : 'outlined'}
                                 label={a.active ? 'On' : 'Off'} onClick={() => toggle(a)} /></TableCell>
                <TableCell align="right"><IconButton size="small" aria-label="Delete alert" onClick={() => act(() => api.delete(`/watchlists/alerts/${a.id}`))}><DeleteIcon fontSize="small" /></IconButton></TableCell>
              </TableRow>))}
            </TableBody>
          </Table></TableContainer>)}
        <Typography variant="subtitle2" sx={{ mb: 1.5 }}>New alert</Typography>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1}>
          <TextField select size="small" label="When" value={kind} onChange={(e) => setKind(e.target.value as AlertKind)} sx={{ minWidth: 220 }}>
            {KINDS.map((k) => <MenuItem key={k.kind} value={k.kind}>{k.label}</MenuItem>)}</TextField>
          <TextField size="small" type="number" label={unit === '%' ? 'Percent' : 'Price'} value={threshold} onChange={(e) => setThreshold(e.target.value)}
                     inputProps={{ min: 0, step: 'any' }} InputProps={{ endAdornment: unit === '%' ? '%' : undefined }} />
          <TextField size="small" label="Note (optional)" value={note} onChange={(e) => setNote(e.target.value)} inputProps={{ maxLength: 200 }} sx={{ flex: 1 }} />
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button><Button variant="contained" disabled={!(Number(threshold) > 0)} onClick={add}>Add alert</Button></DialogActions>
    </Dialog>
  );
}
