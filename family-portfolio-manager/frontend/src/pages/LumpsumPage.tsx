import { Alert, Box, Button, Card, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, IconButton, InputAdornment, MenuItem,
  Stack, Switch, Table, TableBody, TableCell, TableContainer, TableHead, TableRow, TextField, Tooltip, Typography } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import RefreshIcon from '@mui/icons-material/Refresh';
import EditIcon from '@mui/icons-material/EditOutlined';
import { useState } from 'react';
import { api, errorMessage } from '../api/client';
import type { Instrument, TopupOverview, TopupSignal, TrackedIndex } from '../api/types';
import { PageHeader } from '../components/PageHeader';
import { EmptyState, ErrorState, Loading } from '../components/States';
import { InstrumentPicker } from '../components/InstrumentPicker';
import { useApi } from '../utils/useApi';

const STATUS: Record<TopupSignal['status'], { label: string; color: 'default' | 'warning' | 'info' }> = {
  OK: { label: 'Delayed price', color: 'default' },
  OLD: { label: 'Old price', color: 'warning' },
  NOT_TODAY: { label: 'No trading yet today', color: 'info' },
  MISSING: { label: 'No live price', color: 'warning' },
  NOT_CONFIGURED: { label: 'Live prices not set up', color: 'warning' },
};

function pct(v?: number) {
  if (v === undefined || v === null) return '—';
  return `${v > 0 ? '+' : v < 0 ? '−' : ''}${Math.abs(v).toFixed(2)}%`;
}

function time(iso?: string) {
  return iso ? new Date(iso).toLocaleTimeString('en-IN', { hour: '2-digit', minute: '2-digit' }) : '';
}

/** Lumpsum Check: is today a good day to top up an index fund, by your own rule? Information only, never a purchase. */
export default function LumpsumPage() {
  const data = useApi(() => api.get<TopupOverview>('/topup').then((r) => r.data), []);
  const [editing, setEditing] = useState<TopupSignal | 'new' | null>(null);
  const o = data.data;

  return (
    <>
      <PageHeader title="Lumpsum Check" subtitle="For index funds: is the index down enough today to add a lumpsum, by your own rule?"
                  actions={<>
                    <Tooltip title="Refresh prices"><span><IconButton aria-label="Refresh prices" onClick={data.reload}><RefreshIcon /></IconButton></span></Tooltip>
                    <Button variant="contained" startIcon={<AddIcon />} onClick={() => setEditing('new')}>Follow a fund</Button>
                  </>} />
      {data.loading ? <Loading /> : data.error ? <ErrorState message={data.error} onRetry={data.reload} /> : o && (
        <>
          {!o.pricesConfigured && <Alert severity="warning" sx={{ mb: 2 }}>{o.problem} Until then this page cannot show today's moves.</Alert>}
          <Alert severity="info" sx={{ mb: 2 }}>
            You will get a notification at <strong>12:00 on market days</strong> when a fund meets your rule, leaving time before the 3 PM cut-off.
            This is information to help you decide, not investment advice; the app never buys anything for you.
          </Alert>
          <Card>
            {!o.signals.length ? (
              <EmptyState title="No funds followed yet"
                          hint="Follow an index fund, tell the app which index it tracks and how big a fall you would top up on."
                          action={<Button variant="contained" onClick={() => setEditing('new')}>Follow a fund</Button>} />
            ) : (
              <TableContainer><Table size="small">
                <TableHead><TableRow>
                  <TableCell>Fund</TableCell><TableCell>Tracks</TableCell><TableCell align="right">Today</TableCell>
                  <TableCell align="right">Your rule</TableCell><TableCell>Signal</TableCell><TableCell />
                </TableRow></TableHead>
                <TableBody>{o.signals.map((s) => (
                  <TableRow key={s.ruleId} hover sx={{ opacity: s.active ? 1 : 0.6 }}>
                    <TableCell>{s.fundName}{!s.active && <Chip size="small" label="Paused" sx={{ ml: 1 }} />}</TableCell>
                    <TableCell>{s.referenceLabel}</TableCell>
                    <TableCell align="right">
                      <Typography component="span" sx={{ fontWeight: 600, color: s.changePct === undefined ? 'text.secondary' : s.changePct < 0 ? 'error.main' : 'success.main' }}>
                        {pct(s.changePct)}
                      </Typography>
                      {s.quotedAt && s.changePct !== undefined && <Typography variant="caption" display="block" color="text.secondary">at {time(s.quotedAt)}</Typography>}
                    </TableCell>
                    <TableCell align="right">down {Number(s.dropPct).toFixed(2)}% or more</TableCell>
                    <TableCell>
                      {s.meetsRule ? <Chip size="small" color="success" label="Meets your rule" />
                        : s.status === 'OK' ? <Chip size="small" variant="outlined" label="Not yet" />
                        : <Tooltip title={s.note ?? ''}><Chip size="small" variant="outlined" color={STATUS[s.status].color} label={STATUS[s.status].label} /></Tooltip>}
                      {s.status === 'OLD' && <Typography variant="caption" display="block" color="warning.main">{s.note}</Typography>}
                    </TableCell>
                    <TableCell align="right"><IconButton size="small" aria-label={`Change rule for ${s.fundName}`} onClick={() => setEditing(s)}><EditIcon fontSize="small" /></IconButton></TableCell>
                  </TableRow>))}
                </TableBody>
              </Table></TableContainer>
            )}
          </Card>
          <Box component="ul" sx={{ mt: 2, color: 'text.secondary', fontSize: 14, pl: 3 }}>{o.notes.map((n) => <li key={n}>{n}</li>)}</Box>
        </>
      )}
      {editing && o && <RuleDialog rule={editing === 'new' ? null : editing} indices={o.indices}
                                   onClose={() => setEditing(null)} onSaved={() => { setEditing(null); data.reload(); }} />}
    </>
  );
}

function RuleDialog({ rule, indices, onClose, onSaved }: { rule: TopupSignal | null; indices: TopupOverview['indices']; onClose: () => void; onSaved: () => void }) {
  const [fund, setFund] = useState<Instrument | null>(rule ? { id: rule.fundId, name: rule.fundName } as Instrument : null);
  const [kind, setKind] = useState<'INDEX' | 'ETF'>(rule?.referenceKind ?? 'INDEX');
  const [index, setIndex] = useState<TrackedIndex>(rule?.indexCode ?? 'NIFTY_50');
  const [etf, setEtf] = useState<Instrument | null>(rule?.etfId ? { id: rule.etfId, name: rule.referenceLabel } as Instrument : null);
  const [drop, setDrop] = useState(rule ? String(rule.dropPct) : '1.5');
  const [active, setActive] = useState(rule?.active ?? true);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const dropOk = /^\d{1,2}(\.\d{1,2})?$/.test(drop.trim()) && Number(drop) >= 0.1 && Number(drop) <= 20;

  const save = async () => {
    setBusy(true);
    setError(null);
    const body = { instrumentId: fund?.id, referenceKind: kind, indexCode: kind === 'INDEX' ? index : undefined, etfId: kind === 'ETF' ? etf?.id : undefined,
      dropPct: drop.trim(), active };
    try {
      if (rule) await api.put(`/topup/rules/${rule.ruleId}`, body); else await api.post('/topup/rules', body);
      onSaved();
    } catch (e) { setError(errorMessage(e)); } finally { setBusy(false); }
  };
  const remove = async () => {
    if (!rule) return;
    try { await api.delete(`/topup/rules/${rule.ruleId}`); onSaved(); } catch (e) { setError(errorMessage(e)); }
  };

  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{rule ? `Rule for ${rule.fundName}` : 'Follow an index fund'}</DialogTitle>
      <DialogContent>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        <Stack spacing={2} sx={{ mt: 1 }}>
          <InstrumentPicker label="Index fund or ETF" value={fund} onChange={setFund} allow={['MUTUAL_FUND', 'ETF']}
                            helperText="The fund you would add a lumpsum to" />
          <TextField select label="It tracks" value={kind} onChange={(e) => setKind(e.target.value as 'INDEX' | 'ETF')}>
            <MenuItem value="INDEX">An index (Nifty 50, Sensex, Nifty Bank)</MenuItem>
            <MenuItem value="ETF">Another index — judge it by an ETF that tracks the same index</MenuItem>
          </TextField>
          {kind === 'INDEX' ? (
            <TextField select label="Index" value={index} onChange={(e) => setIndex(e.target.value as TrackedIndex)}>
              {indices.map((i) => <MenuItem key={i.code} value={i.code}>{i.label}</MenuItem>)}
            </TextField>
          ) : (
            <InstrumentPicker label="ETF tracking the same index" value={etf} onChange={setEtf} allow={['ETF']}
                              helperText="For example JUNIORBEES for Nifty Next 50 (add the ETF under Instruments first if needed)" />
          )}
          <TextField label="Tell me when it is down at least" value={drop} onChange={(e) => setDrop(e.target.value)}
                     error={!dropOk} helperText={dropOk ? 'For example 1.5 means a fall of 1.5% or more since yesterday\'s close' : 'Between 0.1 and 20'}
                     InputProps={{ endAdornment: <InputAdornment position="end">%</InputAdornment> }} />
          {rule && <FormControlLabel control={<Switch checked={active} onChange={(e) => setActive(e.target.checked)} />} label="Alerts on" />}
        </Stack>
      </DialogContent>
      <DialogActions>
        {rule && <Button color="error" onClick={remove} sx={{ mr: 'auto' }}>Stop following</Button>}
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={busy || !fund || !dropOk || (kind === 'ETF' && !etf)} onClick={save}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}
