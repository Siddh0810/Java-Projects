import { Alert, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, IconButton, MenuItem, Stack, Table, TableBody, TableCell,
  TableContainer, TableHead, TableRow, TextField, Tooltip, Typography } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import { useState } from 'react';
import { api, errorMessage } from '../../api/client';
import type { Disclosure, DisclosureUpload, ExposureView, Instrument, OverlapView } from '../../api/types';
import { useAuth } from '../../auth/AuthContext';
import { ConfirmDialog } from '../../components/ConfirmDialog';
import { InstrumentPicker } from '../../components/InstrumentPicker';
import { Money } from '../../components/Money';
import { EmptyState, ErrorState, Loading } from '../../components/States';
import { formatDate, isoDate } from '../../utils/format';
import { useApi } from '../../utils/useApi';
import { Notes, Section, Stat, pct, scoped } from './shared';

export function ExposureTab({ scope }: { scope: number[] }) {
  const { canWrite } = useAuth();
  const exposure = useApi(() => api.get<ExposureView>('/insights/lookthrough/exposure', scoped(scope)).then((r) => r.data), [scope.join()]);
  const overlap = useApi(() => api.get<OverlapView>('/insights/lookthrough/overlap').then((r) => r.data), []);
  const [adding, setAdding] = useState(false);
  const [removing, setRemoving] = useState<Disclosure | null>(null);
  const [warnings, setWarnings] = useState<string[]>([]);
  const reload = () => { exposure.reload(); overlap.reload(); };
  const funds = overlap.data?.funds ?? [];

  return (
    <>
      <Section title="Fund portfolios" subtitle="Upload each fund's monthly portfolio (from the fund house website) to see the shares inside your funds."
               action={canWrite && <Button variant="contained" startIcon={<AddIcon />} onClick={() => setAdding(true)}>Add fund portfolio</Button>}>
        {warnings.length > 0 && <Alert severity="warning" onClose={() => setWarnings([])} sx={{ mb: 1 }}>{warnings.join(' ')}</Alert>}
        {overlap.loading && !overlap.data ? <Loading /> : overlap.error ? <ErrorState message={overlap.error} onRetry={overlap.reload} /> : !funds.length ? (
          <EmptyState title="No fund portfolios yet" hint="Fund houses publish a monthly portfolio file (Excel or CSV). Add one per fund you hold." />
        ) : (
          <TableContainer><Table size="small">
            <TableHead><TableRow><TableCell>Fund</TableCell><TableCell>Portfolio as on</TableCell><TableCell align="right">Holdings</TableCell>
              <TableCell align="right">Total weight</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>{funds.map((d) => (
              <TableRow key={d.id}>
                <TableCell>{d.fundName}</TableCell>
                <TableCell>{formatDate(d.asOf)} {d.stale && <Chip size="small" color="warning" label="Old" sx={{ ml: 1 }} />}</TableCell>
                <TableCell align="right">{d.lines}</TableCell>
                <TableCell align="right">{pct(d.totalWeight)}</TableCell>
                <TableCell align="right">{canWrite && (
                  <Tooltip title="Remove"><IconButton size="small" aria-label={`Remove portfolio of ${d.fundName}`} onClick={() => setRemoving(d)}><DeleteIcon fontSize="small" /></IconButton></Tooltip>
                )}</TableCell>
              </TableRow>
            ))}</TableBody>
          </Table></TableContainer>
        )}
      </Section>

      {exposure.loading && !exposure.data ? <Loading /> : exposure.error ? <ErrorState message={exposure.error} onRetry={exposure.reload} /> : exposure.data && (
        <ExposureSection view={exposure.data} />
      )}

      {overlap.data && overlap.data.pairs.length > 0 && (
        <Section title="Fund overlap" subtitle="How much of two funds' portfolios is the same: high overlap means you hold the same shares twice.">
          <TableContainer><Table size="small">
            <TableHead><TableRow><TableCell>Funds</TableCell><TableCell align="right">Overlap</TableCell><TableCell align="right">Shares in common</TableCell>
              <TableCell>Largest in common</TableCell></TableRow></TableHead>
            <TableBody>{overlap.data.pairs.map((p) => (
              <TableRow key={`${p.fundA}-${p.fundB}`}>
                <TableCell>{p.nameA}<Typography variant="caption" display="block" color="text.secondary">and {p.nameB}</Typography></TableCell>
                <TableCell align="right"><Chip size="small" label={pct(p.overlap.overlapPct, 1)}
                                               color={p.overlap.overlapPct >= 50 ? 'warning' : 'default'} /></TableCell>
                <TableCell align="right">{p.overlap.commonHoldings}</TableCell>
                <TableCell>{p.overlap.top.slice(0, 3).map((c) => c.name).join(', ') || '—'}</TableCell>
              </TableRow>
            ))}</TableBody>
          </Table></TableContainer>
          <Notes notes={overlap.data.notes} />
        </Section>
      )}

      {adding && <UploadDialog onClose={() => setAdding(false)} onDone={(w) => { setAdding(false); setWarnings(w); reload(); }} />}
      <ConfirmDialog open={!!removing} title="Remove fund portfolio?" danger confirmLabel="Remove"
                     message={removing ? `The uploaded portfolio of ${removing.fundName} will be removed. You can upload it again later.` : ''}
                     onCancel={() => setRemoving(null)}
                     onConfirm={async () => {
                       try { await api.delete(`/insights/lookthrough/disclosures/${removing!.id}`); } catch (e) { setWarnings([errorMessage(e)]); }
                       setRemoving(null); reload();
                     }} />
    </>
  );
}

function ExposureSection({ view }: { view: ExposureView }) {
  const r = view.result;
  return (
    <Section title="What you really own" subtitle="Shares held directly plus your share of each fund's holdings.">
      <Stack direction="row" sx={{ flexWrap: 'wrap', gap: 1.5, mb: 2 }}>
        <Stat label="Looked through" value={<Money value={r.lookedThroughValue} />} hint={`of ${formatMoneyText(r.totalValue)} priced`} />
        <Stat label="Coverage" value={pct(view.coveragePct, 1)} hint="Share of your investments the app could see inside" />
      </Stack>
      {!r.exposures.length ? <EmptyState title="Nothing to show yet" hint="Add fund portfolios, or hold shares directly." /> : (
        <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr', lg: '2fr 1fr' } }}>
          <TableContainer><Table size="small" aria-label="Largest exposures">
            <TableHead><TableRow><TableCell>Company</TableCell><TableCell>Sector</TableCell><TableCell align="right">Value</TableCell>
              <TableCell align="right">Share</TableCell></TableRow></TableHead>
            <TableBody>{r.exposures.slice(0, 25).map((e) => (
              <TableRow key={e.key}>
                <TableCell>
                  <Tooltip title={e.sources.map((s) => `${s.via}: ${formatMoneyText(s.value)}`).join(' · ')}>
                    <span>{e.name}</span>
                  </Tooltip>
                  {e.sources.length > 1 && <Typography variant="caption" display="block" color="text.secondary">through {e.sources.length} holdings</Typography>}
                </TableCell>
                <TableCell>{e.sector ?? '—'}</TableCell>
                <TableCell align="right"><Money value={e.value} /></TableCell>
                <TableCell align="right">{pct(e.pctOfLookedThrough)}</TableCell>
              </TableRow>
            ))}</TableBody>
          </Table></TableContainer>
          <TableContainer><Table size="small" aria-label="Sectors">
            <TableHead><TableRow><TableCell>Sector</TableCell><TableCell align="right">Share</TableCell></TableRow></TableHead>
            <TableBody>{r.sectors.map((s) => (
              <TableRow key={s.sector}><TableCell>{s.sector}</TableCell><TableCell align="right">{pct(s.pct)}</TableCell></TableRow>
            ))}</TableBody>
          </Table></TableContainer>
        </Box>
      )}
      {r.notLookedThrough.length > 0 && (
        <Alert severity="info" sx={{ mt: 2 }}>
          Not looked through: {r.notLookedThrough.map((n) => `${n.name} (${n.reason})`).join('; ')}.
        </Alert>
      )}
      <Notes notes={view.notes} />
    </Section>
  );
}

function formatMoneyText(v?: number) {
  return v === undefined || v === null ? '—' : new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR', maximumFractionDigits: 0 }).format(v);
}

function UploadDialog({ onClose, onDone }: { onClose: () => void; onDone: (warnings: string[]) => void }) {
  const [fund, setFund] = useState<Instrument | null>(null);
  const [asOf, setAsOf] = useState(isoDate());
  const [file, setFile] = useState<File | null>(null);
  const [sheets, setSheets] = useState<string[]>([]);
  const [sheet, setSheet] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const pick = async (f: File | null) => {
    setFile(f); setSheets([]); setSheet(''); setError(null);
    if (f && /\.xlsx?$/i.test(f.name)) {
      const form = new FormData();
      form.append('file', f);
      try {
        const names = (await api.post<string[]>('/insights/lookthrough/disclosures/sheets', form)).data;
        setSheets(names);
        setSheet(names[0] ?? '');
      } catch (e) { setError(errorMessage(e)); }
    }
  };

  const save = async () => {
    if (!fund || !file) return;
    setBusy(true); setError(null);
    const form = new FormData();
    form.append('file', file);
    form.append('instrumentId', String(fund.id));
    form.append('asOf', asOf);
    if (sheets.length > 1 && sheet) form.append('sheet', sheet);
    try { onDone((await api.post<DisclosureUpload>('/insights/lookthrough/disclosures', form)).data.warnings); }
    catch (e) { setError(errorMessage(e)); }
    finally { setBusy(false); }
  };

  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Add fund portfolio</DialogTitle>
      <DialogContent>
        <Stack spacing={2} sx={{ mt: 1 }}>
          {error && <Alert severity="error">{error}</Alert>}
          <InstrumentPicker value={fund} onChange={setFund} label="Fund" allow={['MUTUAL_FUND', 'ETF']} />
          <TextField label="Portfolio as on" type="date" value={asOf} onChange={(e) => setAsOf(e.target.value)} InputLabelProps={{ shrink: true }} inputProps={{ max: isoDate() }} />
          <Button variant="outlined" component="label">
            {file ? file.name : 'Choose file (Excel or CSV)'}
            <input hidden type="file" accept=".xlsx,.xls,.csv" aria-label="Portfolio file" onChange={(e) => pick(e.target.files?.[0] ?? null)} />
          </Button>
          {sheets.length > 1 && (
            <TextField select label="Sheet" value={sheet} onChange={(e) => setSheet(e.target.value)} helperText="Fund houses often put every scheme in one file: pick this fund's sheet.">
              {sheets.map((s) => <MenuItem key={s} value={s}>{s}</MenuItem>)}
            </TextField>
          )}
          <Typography variant="caption" color="text.secondary">
            The file needs columns for the company name and its % of net assets; ISIN and industry are used when present. It replaces any earlier portfolio of this fund.
          </Typography>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" onClick={save} disabled={!fund || !file || !asOf || busy}>Upload</Button>
      </DialogActions>
    </Dialog>
  );
}
