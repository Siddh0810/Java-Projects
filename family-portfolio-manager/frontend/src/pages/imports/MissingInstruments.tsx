import { Alert, Button, Checkbox, Dialog, DialogActions, DialogContent, DialogContentText, DialogTitle, MenuItem, Table, TableBody,
  TableCell, TableContainer, TableHead, TableRow, TextField, Typography } from '@mui/material';
import { useEffect, useState } from 'react';
import { api, errorMessage } from '../../api/client';
import type { MissingInstrument, MissingInstrumentsView } from '../../api/types';
import { useApi } from '../../utils/useApi';

interface Draft { selected: boolean; symbol: string; exchange: 'NSE' | 'BSE'; name: string; assetType: 'STOCK' | 'ETF' }

const draftFor = (m: MissingInstrument): Draft => ({
  selected: m.listedOnNse,
  symbol: m.proposedSymbol ?? '',
  exchange: m.proposedExchange ?? 'BSE',
  name: m.proposedName ?? m.nameInFile ?? '',
  assetType: m.proposedType === 'ETF' ? 'ETF' : 'STOCK',
});

/** Banner shown when rows fail only because their investment is not in the instrument list yet. */
export function MissingInstrumentsBanner({ jobId, version, onCreated }: { jobId: number; version: number; onCreated: (text: string) => void }) {
  const missing = useApi(() => api.get<MissingInstrumentsView>(`/imports/${jobId}/missing-instruments`).then((r) => r.data), [jobId, version]);
  const [open, setOpen] = useState(false);
  const list = missing.data?.instruments ?? [];
  if (!list.length) return null;
  const rows = list.reduce((n, m) => n + m.rows, 0);
  const onNse = list.filter((m) => m.listedOnNse).length;
  return (
    <>
      <Alert severity="warning" sx={{ mb: 2 }} action={<Button color="inherit" size="small" onClick={() => setOpen(true)}>Review and add</Button>}>
        {list.length} investment(s) in this file are not in your instrument list yet, so {rows} row(s) cannot be imported.
        {' '}{onNse === list.length ? 'All were found on NSE by ISIN and can be added in one step.'
          : onNse > 0 ? `${onNse} were found on NSE by ISIN; the rest need their BSE symbol or scrip code.`
          : 'None are in NSE’s listings (probably BSE-only): add them with their BSE symbol or scrip code.'}
      </Alert>
      {open && <MissingInstrumentsDialog jobId={jobId} view={missing.data!} onClose={() => setOpen(false)}
                                         onCreated={(text) => { setOpen(false); missing.reload(); onCreated(text); }} />}
    </>
  );
}

function MissingInstrumentsDialog({ jobId, view, onClose, onCreated }: { jobId: number; view: MissingInstrumentsView; onClose: () => void; onCreated: (text: string) => void }) {
  const [drafts, setDrafts] = useState<Record<string, Draft>>({});
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  useEffect(() => { setDrafts(Object.fromEntries(view.instruments.map((m) => [m.isin, draftFor(m)]))); }, [view]);
  const set = (isin: string, change: Partial<Draft>) => setDrafts((d) => ({ ...d, [isin]: { ...d[isin], ...change } }));
  const chosen = Object.entries(drafts).filter(([, d]) => d.selected);
  const incomplete = chosen.some(([, d]) => !d.symbol.trim() || !d.name.trim());

  const submit = async () => {
    setBusy(true);
    setError(null);
    try {
      const res = await api.post<{ created: number; problems: string[] }>(`/imports/${jobId}/missing-instruments`, {
        instruments: chosen.map(([isin, d]) => ({ isin, symbol: d.symbol.trim().toUpperCase(), exchange: d.exchange, name: d.name.trim(), assetType: d.assetType })),
      });
      const { created, problems } = res.data;
      if (problems.length) setError(`${created} added. Not added: ${problems.join('; ')}`);
      else onCreated(`${created} instrument(s) added and the file checked again`);
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog open onClose={onClose} maxWidth="lg" fullWidth>
      <DialogTitle>Add missing investments</DialogTitle>
      <DialogContent>
        <DialogContentText sx={{ mb: 2 }}>
          Matched by ISIN against NSE's public listings. Check the symbol and name, then add. Shares listed only on BSE are not in NSE's lists:
          enter their BSE symbol or scrip code and choose BSE. Nothing is added until you confirm.
        </DialogContentText>
        {view.lookupProblem && <Alert severity="warning" sx={{ mb: 2 }}>{view.lookupProblem}</Alert>}
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        <TableContainer><Table size="small">
          <TableHead><TableRow>
            <TableCell padding="checkbox" /><TableCell>In your file</TableCell><TableCell>ISIN</TableCell><TableCell>Symbol</TableCell>
            <TableCell>Exchange</TableCell><TableCell>Type</TableCell><TableCell>Name</TableCell><TableCell align="right">Rows</TableCell>
          </TableRow></TableHead>
          <TableBody>{view.instruments.map((m) => {
            const d = drafts[m.isin];
            if (!d) return null;
            return (
              <TableRow key={m.isin}>
                <TableCell padding="checkbox"><Checkbox checked={d.selected} onChange={(e) => set(m.isin, { selected: e.target.checked })} /></TableCell>
                <TableCell>{m.nameInFile ?? '—'}{!m.listedOnNse && <Typography variant="caption" color="warning.main" display="block">Not on NSE lists</Typography>}</TableCell>
                <TableCell><code>{m.isin}</code></TableCell>
                <TableCell><TextField size="small" value={d.symbol} error={d.selected && !d.symbol.trim()} sx={{ width: 140 }}
                                      onChange={(e) => set(m.isin, { symbol: e.target.value.toUpperCase(), selected: true })} /></TableCell>
                <TableCell><TextField select size="small" value={d.exchange} onChange={(e) => set(m.isin, { exchange: e.target.value as Draft['exchange'] })}>
                  <MenuItem value="NSE">NSE</MenuItem><MenuItem value="BSE">BSE</MenuItem></TextField></TableCell>
                <TableCell><TextField select size="small" value={d.assetType} onChange={(e) => set(m.isin, { assetType: e.target.value as Draft['assetType'] })}>
                  <MenuItem value="STOCK">Stock</MenuItem><MenuItem value="ETF">ETF</MenuItem></TextField></TableCell>
                <TableCell><TextField size="small" fullWidth value={d.name} onChange={(e) => set(m.isin, { name: e.target.value })} /></TableCell>
                <TableCell align="right">{m.rows}</TableCell>
              </TableRow>);
          })}</TableBody>
        </Table></TableContainer>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!chosen.length || incomplete || busy} onClick={submit}>
          {busy ? 'Adding…' : `Add ${chosen.length} instrument${chosen.length === 1 ? '' : 's'}`}
        </Button>
      </DialogActions>
    </Dialog>
  );
}
