import { Alert, Box, Button, Card, CardContent, Chip, Collapse, Dialog, DialogActions, DialogContent, DialogTitle, Grid, IconButton, Stack,
  Table, TableBody, TableCell, TableContainer, TableHead, TableRow, TextField, Typography } from '@mui/material';
import ExpandMoreIcon from '@mui/icons-material/ExpandMore';
import ExpandLessIcon from '@mui/icons-material/ExpandLess';
import RefreshIcon from '@mui/icons-material/Refresh';
import { Fragment, useEffect, useState } from 'react';
import { api, errorMessage } from '../../api/client';
import type { CoverageRow, Instrument, MarketDataRun, ProviderStatus, RunStatus } from '../../api/types';
import { InstrumentPicker } from '../../components/InstrumentPicker';
import { Money } from '../../components/Money';
import { PageHeader } from '../../components/PageHeader';
import { QualityChip } from '../../components/QualityChip';
import { ErrorState, Loading } from '../../components/States';
import { formatDate, humanize, isoDate } from '../../utils/format';
import { useApi } from '../../utils/useApi';

const RUN_COLOR: Record<RunStatus, 'success' | 'warning' | 'error' | 'info' | 'default'> = {
  SUCCEEDED: 'success', PARTIAL: 'warning', FAILED: 'error', RUNNING: 'info', ABANDONED: 'default',
};

export default function MarketDataPage() {
  const providers = useApi(() => api.get<ProviderStatus[]>('/market-data/providers').then((r) => r.data), []);
  const coverage = useApi(() => api.get<CoverageRow[]>('/market-data/coverage').then((r) => r.data), []);
  const runs = useApi(() => api.get<MarketDataRun[]>('/market-data/runs').then((r) => r.data), []);
  const [busy, setBusy] = useState(false);
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const [backfill, setBackfill] = useState(false);

  const reloadAll = () => { coverage.reload(); runs.reload(); };
  const running = (runs.data ?? []).some((r) => r.status === 'RUNNING');
  // Background runs (price history) report progress through the run list: refresh it until they finish.
  useEffect(() => {
    if (!running) return;
    const t = setTimeout(() => { runs.reload(); coverage.reload(); }, 5000);
    return () => clearTimeout(t);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [running, runs.data]);
  const refreshNow = async () => {
    setBusy(true);
    setMsg(null);
    try {
      const res = await api.post<MarketDataRun[]>('/market-data/refresh', {});
      const p = res.data[0];
      setMsg({ ok: p.status !== 'FAILED', text: `Prices: ${p.updated} updated, ${p.unchanged} unchanged, ${p.failed} failed, ${p.unsupported} without a provider.` });
    } catch (e) {
      setMsg({ ok: false, text: errorMessage(e) });
    } finally {
      setBusy(false);
      reloadAll();
    }
  };
  const unconfigured = (providers.data ?? []).filter((p) => p.enabled && !p.configured);
  const unpriced = (coverage.data ?? []).filter((c) => !c.provider);

  return (
    <>
      <PageHeader title="Market Data" subtitle="Where prices come from, how fresh they are, and what could not be priced"
                  actions={<Stack direction="row" spacing={1}>
                    <Button onClick={() => setBackfill(true)}>Load price history</Button>
                    <Button disabled={busy} onClick={async () => {
                      setBusy(true); setMsg(null);
                      try {
                        await api.post<MarketDataRun>('/market-data/backfill-all', {});
                        setMsg({ ok: true, text: 'Loading price history in the background (one file per trading day for NSE, so this can take a few minutes). '
                          + 'Progress appears under Recent runs; past portfolio values are recalculated automatically when it finishes.' });
                      } catch (e) { setMsg({ ok: false, text: errorMessage(e) }); } finally { setBusy(false); reloadAll(); }
                    }}>{busy ? 'Working…' : 'Load history for all holdings'}</Button>
                    <Button disabled={busy} onClick={async () => {
                      setBusy(true); setMsg(null);
                      try {
                        const r = await api.post<{ members: number; days: number }>('/admin/snapshots/rebuild', {});
                        setMsg({ ok: true, text: `Daily values rebuilt: ${r.data.members} member(s), ${r.data.days} day(s).` });
                      } catch (e) { setMsg({ ok: false, text: errorMessage(e) }); } finally { setBusy(false); }
                    }}>Rebuild daily values</Button>
                    <Button variant="contained" startIcon={<RefreshIcon />} disabled={busy} onClick={refreshNow}>{busy ? 'Refreshing…' : 'Refresh prices now'}</Button>
                  </Stack>} />
      {msg && <Alert severity={msg.ok ? 'success' : 'error'} sx={{ mb: 2 }} onClose={() => setMsg(null)}>{msg.text}</Alert>}
      {unconfigured.map((p) => (
        <Alert key={p.code} severity="info" sx={{ mb: 1 }}>
          <strong>{p.name}</strong> is not configured (set <code>{p.missingSettings.join(', ')}</code> on the backend). {p.note}
          {' '}Anything without a price shows “no price”, never a made-up or zero price.
        </Alert>))}

      <Grid container spacing={2} sx={{ mb: 3, mt: 0 }}>
        {providers.loading ? <Grid item xs={12}><Loading /></Grid> : (providers.data ?? []).map((p) => (
          <Grid item xs={12} md={4} key={p.code}>
            <Card sx={{ height: '100%' }}><CardContent>
              <Stack direction="row" justifyContent="space-between" alignItems="center">
                <Typography fontWeight={600}>{p.name}</Typography>
                <Chip size="small" color={p.enabled && p.configured ? 'success' : p.enabled ? 'warning' : 'default'}
                      label={!p.enabled ? 'Disabled' : p.configured ? 'Active' : 'Needs setup'} />
              </Stack>
              <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>{p.coverage}</Typography>
              {p.note && <Typography variant="body2" sx={{ mt: 1 }}>{p.note}</Typography>}
            </CardContent></Card>
          </Grid>))}
      </Grid>

      <Typography variant="h6" gutterBottom>Held investments</Typography>
      {unpriced.length > 0 && <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>{unpriced.length} held investment(s) have no automatic source; see the reason column.</Typography>}
      <Card sx={{ mb: 3 }}>
        {coverage.loading && !coverage.data ? <Loading /> : coverage.error ? <ErrorState message={coverage.error} onRetry={coverage.reload} /> : (
          <TableContainer><Table size="small">
            <TableHead><TableRow>
              <TableCell>Investment</TableCell><TableCell>Type</TableCell><TableCell>Source</TableCell><TableCell align="right">Latest price</TableCell>
              <TableCell>As of</TableCell><TableCell>Status</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {(coverage.data ?? []).map((c) => (
                <TableRow key={c.instrumentId}>
                  <TableCell>{c.symbol ? `${c.symbol} · ` : ''}{c.name}{c.exchange ? <Typography component="span" variant="caption" color="text.secondary"> ({c.exchange})</Typography> : null}</TableCell>
                  <TableCell>{humanize(c.assetType)}</TableCell>
                  <TableCell>{c.provider ?? <Typography variant="body2" color="warning.main">{c.unavailableReason}</Typography>}</TableCell>
                  <TableCell align="right">{c.price != null ? <Money value={c.price} currency={c.currency} /> : '—'}</TableCell>
                  <TableCell>{c.priceDate ? formatDate(c.priceDate) : '—'}</TableCell>
                  <TableCell><QualityChip quality={c.quality} date={c.priceDate} provider={c.priceSource} /></TableCell>
                </TableRow>))}
              {!coverage.data?.length && <TableRow><TableCell colSpan={6}>No open holdings.</TableCell></TableRow>}
            </TableBody>
          </Table></TableContainer>
        )}
      </Card>

      <Typography variant="h6" gutterBottom>Recent runs</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
        Scheduled: after the Indian market close (Mon–Fri 16:15 IST) and after AMFI publishes NAVs (Mon–Sat 23:15 IST).
      </Typography>
      <Card>
        {runs.loading && !runs.data ? <Loading /> : runs.error ? <ErrorState message={runs.error} onRetry={runs.reload} /> : <RunsTable runs={runs.data ?? []} />}
      </Card>
      {backfill && <BackfillDialog onClose={() => setBackfill(false)} onDone={(text, ok) => { setBackfill(false); setMsg({ ok, text }); reloadAll(); }} />}
    </>
  );
}

function RunsTable({ runs }: { runs: MarketDataRun[] }) {
  const [open, setOpen] = useState<number | null>(null);
  if (!runs.length) return <Box sx={{ p: 2 }}><Typography color="text.secondary">No runs yet.</Typography></Box>;
  return (
    <TableContainer><Table size="small">
      <TableHead><TableRow>
        <TableCell padding="checkbox" /><TableCell>Started</TableCell><TableCell>Kind</TableCell><TableCell>Trigger</TableCell><TableCell>Result</TableCell>
        <TableCell align="right">Updated</TableCell><TableCell align="right">Unchanged</TableCell><TableCell align="right">Failed</TableCell><TableCell align="right">No provider</TableCell>
      </TableRow></TableHead>
      <TableBody>{runs.map((r) => (
        <Fragment key={r.id}>
          <TableRow hover>
            <TableCell padding="checkbox">{r.messages.length > 0 && (
              <IconButton size="small" onClick={() => setOpen(open === r.id ? null : r.id)}>{open === r.id ? <ExpandLessIcon /> : <ExpandMoreIcon />}</IconButton>)}</TableCell>
            <TableCell>{new Date(r.startedAt).toLocaleString('en-IN')}</TableCell>
            <TableCell>{humanize(r.type)}</TableCell>
            <TableCell>{humanize(r.trigger)}</TableCell>
            <TableCell><Chip size="small" variant="outlined" color={RUN_COLOR[r.status]} label={humanize(r.status)} /></TableCell>
            <TableCell align="right">{r.updated}</TableCell><TableCell align="right">{r.unchanged}</TableCell>
            <TableCell align="right">{r.failed}</TableCell><TableCell align="right">{r.unsupported}</TableCell>
          </TableRow>
          <TableRow>
            <TableCell colSpan={9} sx={{ py: 0, borderBottom: open === r.id ? undefined : 'none' }}>
              <Collapse in={open === r.id} unmountOnExit>
                <Box sx={{ py: 1 }}>{r.messages.map((m, i) => (
                  <Typography key={i} variant="body2" color={m.level === 'ERROR' ? 'error' : m.level === 'WARN' ? 'warning.main' : 'text.secondary'}>• {m.text}</Typography>))}
                </Box>
              </Collapse>
            </TableCell>
          </TableRow>
        </Fragment>))}
      </TableBody>
    </Table></TableContainer>
  );
}

function BackfillDialog({ onClose, onDone }: { onClose: () => void; onDone: (text: string, ok: boolean) => void }) {
  const today = isoDate();
  const [instrument, setInstrument] = useState<Instrument | null>(null);
  const [from, setFrom] = useState(`${new Date().getFullYear() - 1}-01-01`);
  const [to, setTo] = useState(today);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const submit = async () => {
    setBusy(true);
    setError(null);
    try {
      const r = await api.post<MarketDataRun>('/market-data/backfill', { instrumentId: instrument!.id, from, to });
      onDone(r.data.messages.map((m) => m.text).join(' ') || `${r.data.updated} prices loaded`, r.data.status !== 'FAILED');
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      setBusy(false);
    }
  };
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Load price history</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          Daily closing prices / NAVs for past dates, used for historical portfolio values. Existing prices for the same date and source are updated.
        </Typography>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        <Stack spacing={2}>
          <InstrumentPicker value={instrument} onChange={setInstrument} />
          <Stack direction="row" spacing={2}>
            <TextField fullWidth type="date" label="From" InputLabelProps={{ shrink: true }} value={from} inputProps={{ max: to }} onChange={(e) => setFrom(e.target.value)} />
            <TextField fullWidth type="date" label="To" InputLabelProps={{ shrink: true }} value={to} inputProps={{ max: today }} onChange={(e) => setTo(e.target.value)} />
          </Stack>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!instrument || !from || busy} onClick={submit}>{busy ? 'Loading…' : 'Load'}</Button>
      </DialogActions>
    </Dialog>
  );
}
