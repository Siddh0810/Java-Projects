import { Alert, Box, Button, Card, CardActionArea, Chip, Dialog, DialogActions, DialogContent, DialogTitle, Grid, IconButton, MenuItem,
  Stack, Table, TableBody, TableCell, TableContainer, TableHead, TableRow, TextField, Tooltip, Typography } from '@mui/material';
import UploadIcon from '@mui/icons-material/UploadFileOutlined';
import DownloadIcon from '@mui/icons-material/DownloadOutlined';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import { useMemo, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { api, download, errorMessage } from '../../api/client';
import type { Account, FamilyMember, ImportJob, ImportPreset, Page, ValueMapping } from '../../api/types';
import { useAuth } from '../../auth/AuthContext';
import { PageHeader } from '../../components/PageHeader';
import { EmptyState, ErrorState, Loading } from '../../components/States';
import { humanize, isoDate } from '../../utils/format';
import { useApi } from '../../utils/useApi';
import { JobStatusChip, presetLabel } from './importUi';
import { DemergerReview } from './DemergerReview';

const PRESETS: { preset: ImportPreset; title: string; description: string }[] = [
  { preset: 'TEMPLATE', title: 'Family Wealth template', description: 'Our CSV/Excel template. Download it below, fill one row per transaction.' },
  { preset: 'ZERODHA_TRADEBOOK', title: 'Zerodha trade book', description: 'Console → Reports → Tradebook export (equity). Trade IDs prevent duplicates.' },
  { preset: 'NUVAMA_PNL', title: 'Nuvama P&L report', description: 'Equity Overview & Historical (.xlsx). Trades with all charges, bonus credits and dividends.' },
  { preset: 'GROWW_PNL', title: 'Groww stocks P&L report', description: 'Stocks P&L report (.xlsx). Trades are rebuilt from the report’s buy/sell lots.' },
  { preset: 'CAS_PDF', title: 'Mutual fund CAS (PDF)', description: 'The Consolidated Account Statement CAMS or KFintech email you: every folio, SIP and redemption at once.' },
  { preset: 'CUSTOM', title: 'Other spreadsheet', description: 'Any CSV/Excel with one transaction per row. You confirm which column is which.' },
  { preset: 'HOLDINGS_STATEMENT', title: 'Holdings statement', description: 'Compare a broker/RTA holdings list with your ledger. Never changes your data.' },
];

const DATE_FORMATS = [
  { value: '', label: 'Automatic (ISO or day-first)' },
  { value: 'dd/MM/yyyy', label: 'dd/MM/yyyy' },
  { value: 'dd-MM-yyyy', label: 'dd-MM-yyyy' },
  { value: 'MM/dd/yyyy', label: 'MM/dd/yyyy (US)' },
  { value: 'yyyy-MM-dd', label: 'yyyy-MM-dd' },
  { value: 'dd-MMM-yyyy', label: 'dd-MMM-yyyy (05-Mar-2024)' },
];

export default function ImportsPage() {
  const { canWrite } = useAuth();
  const navigate = useNavigate();
  const jobs = useApi(() => api.get<Page<ImportJob>>('/imports', { params: { size: 50 } }).then((r) => r.data.content), []);
  const mappings = useApi(() => api.get<ValueMapping[]>('/imports/mappings').then((r) => r.data), []);
  const [uploading, setUploading] = useState(false);
  const [msg, setMsg] = useState<string | null>(null);

  return (
    <>
      <PageHeader title="Import" subtitle="Upload statements, review every row, then confirm. Nothing reaches your ledger until you do."
                  actions={<Stack direction="row" spacing={1}>
                    <Button startIcon={<DownloadIcon />} onClick={() => download('/imports/templates/transactions', {}, 'transactions-template.csv')}>Transactions template</Button>
                    <Button startIcon={<DownloadIcon />} onClick={() => download('/imports/templates/holdings', {}, 'holdings-template.csv')}>Holdings template</Button>
                    <Button variant="contained" startIcon={<UploadIcon />} onClick={() => setUploading(true)}>Upload file</Button>
                  </Stack>} />
      {msg && <Alert severity="error" sx={{ mb: 2 }} onClose={() => setMsg(null)}>{msg}</Alert>}
      <Alert severity="info" sx={{ mb: 2 }}>
        CSV, .xlsx and .xls files up to 10 MB, and the mutual fund CAS PDF that CAMS or KFintech email you. Other PDFs (the NSDL/CDSL depository CAS,
        contract notes) are not supported yet: download the CSV/Excel version from your broker or registrar instead.
      </Alert>

      <DemergerReview />

      <Card sx={{ mb: 3 }}>
        {jobs.loading ? <Loading /> : jobs.error ? <ErrorState message={jobs.error} onRetry={jobs.reload} /> : !jobs.data?.length ? (
          <EmptyState title="No imports yet" hint="Upload a trade book or the filled-in template to get started."
                      action={<Button variant="contained" onClick={() => setUploading(true)}>Upload file</Button>} />
        ) : (
          <TableContainer><Table size="small">
            <TableHead><TableRow>
              <TableCell>#</TableCell><TableCell>Uploaded</TableCell><TableCell>File</TableCell><TableCell>Format</TableCell>
              <TableCell>Status</TableCell><TableCell align="right">Rows</TableCell><TableCell align="right">Imported</TableCell><TableCell align="right">Errors</TableCell>
            </TableRow></TableHead>
            <TableBody>{jobs.data.map((j) => (
              <TableRow key={j.id} hover sx={{ cursor: 'pointer' }} onClick={() => navigate(`/imports/${j.id}`)}>
                <TableCell>{j.id}</TableCell>
                <TableCell>{new Date(j.createdAt).toLocaleString('en-IN')}</TableCell>
                <TableCell>{j.fileName}</TableCell>
                <TableCell>{presetLabel(j.preset)}</TableCell>
                <TableCell><JobStatusChip status={j.status} /></TableCell>
                <TableCell align="right">{j.totalRecords}</TableCell>
                <TableCell align="right">{j.kind === 'HOLDINGS' ? '—' : j.importedRecords}</TableCell>
                <TableCell align="right">{j.failedRecords || '—'}</TableCell>
              </TableRow>))}
            </TableBody>
          </Table></TableContainer>
        )}
      </Card>

      <Typography variant="h6" gutterBottom>Remembered mappings</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
        Values you matched by hand (an unknown symbol, a member's name, a transaction description). They are applied to future imports automatically.
      </Typography>
      <Card>
        {mappings.loading ? <Loading /> : !mappings.data?.length ? (
          <Box sx={{ p: 2 }}><Typography color="text.secondary">None yet.</Typography></Box>
        ) : (
          <TableContainer><Table size="small">
            <TableHead><TableRow><TableCell>Source</TableCell><TableCell>Kind</TableCell><TableCell>Value in file</TableCell><TableCell>Means</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>{mappings.data.map((m) => (
              <TableRow key={m.id}>
                <TableCell>{humanize(m.sourceCode)}</TableCell><TableCell>{humanize(m.type)}</TableCell>
                <TableCell><code>{m.sourceValue}</code></TableCell>
                <TableCell>{m.type === 'TRANSACTION_TYPE' ? humanize(m.targetValue ?? '') : m.targetLabel}</TableCell>
                <TableCell align="right">{canWrite && (
                  <Tooltip title="Forget this mapping"><IconButton size="small" onClick={async () => {
                    try { await api.delete(`/imports/mappings/${m.id}`); mappings.reload(); } catch (e) { setMsg(errorMessage(e)); }
                  }}><DeleteIcon fontSize="small" /></IconButton></Tooltip>)}</TableCell>
              </TableRow>))}
            </TableBody>
          </Table></TableContainer>
        )}
      </Card>

      {uploading && <UploadDialog onClose={() => setUploading(false)} onUploaded={(job) => navigate(`/imports/${job.id}`)} />}
    </>
  );
}

function UploadDialog({ onClose, onUploaded }: { onClose: () => void; onUploaded: (job: ImportJob) => void }) {
  const { canWrite } = useAuth();
  const members = useApi(() => api.get<FamilyMember[]>('/family-members').then((r) => r.data), []);
  const accounts = useApi(() => api.get<Account[]>('/accounts').then((r) => r.data), []);
  const [preset, setPreset] = useState<ImportPreset>(canWrite ? 'TEMPLATE' : 'HOLDINGS_STATEMENT');
  const [file, setFile] = useState<File | null>(null);
  const [memberId, setMemberId] = useState<number | ''>('');
  const [accountId, setAccountId] = useState<number | ''>('');
  const [dateFormat, setDateFormat] = useState('');
  const [exchange, setExchange] = useState('NSE');
  const [statementDate, setStatementDate] = useState(isoDate());
  const [pdfPassword, setPdfPassword] = useState('');
  const cas = preset === 'CAS_PDF';
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const memberAccounts = useMemo(() => (accounts.data ?? []).filter((a) => memberId === '' || a.owners.some((o) => o.familyMemberId === memberId)), [accounts.data, memberId]);
  const holdings = preset === 'HOLDINGS_STATEMENT';
  const tooBig = !!file && file.size > 10 * 1024 * 1024;

  const submit = async () => {
    if (!file) return;
    setBusy(true);
    setError(null);
    const settings = {
      preset, defaultMemberId: memberId || null, defaultAccountId: accountId || null, dateFormat: dateFormat || null,
      defaultExchange: exchange || null, statementDate: holdings ? statementDate : null,
      pdfPassword: cas ? pdfPassword : undefined,
    };
    const form = new FormData();
    form.append('file', file);
    form.append('settings', new Blob([JSON.stringify(settings)], { type: 'application/json' }));
    try {
      const res = await api.post<ImportJob>('/imports', form);
      onUploaded(res.data);
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog open onClose={onClose} maxWidth="md" fullWidth>
      <DialogTitle>Upload a file</DialogTitle>
      <DialogContent>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        <Typography variant="subtitle2" sx={{ mb: 1 }}>What kind of file is it?</Typography>
        <Grid container spacing={1.5} sx={{ mb: 2 }}>
          {PRESETS.map((p) => {
            const disabled = !canWrite && p.preset !== 'HOLDINGS_STATEMENT';
            return (
              <Grid item xs={12} sm={6} key={p.preset}>
                <Card variant="outlined" sx={{ height: '100%', borderColor: preset === p.preset ? 'primary.main' : undefined, borderWidth: preset === p.preset ? 2 : 1, opacity: disabled ? 0.5 : 1 }}>
                  <CardActionArea disabled={disabled} onClick={() => setPreset(p.preset)} sx={{ p: 1.5, height: '100%' }}>
                    <Typography fontWeight={600}>{p.title}</Typography>
                    <Typography variant="body2" color="text.secondary">{p.description}</Typography>
                  </CardActionArea>
                </Card>
              </Grid>);
          })}
        </Grid>
        <Stack spacing={2}>
          <Box>
            <Button variant="outlined" component="label" startIcon={<UploadIcon />}>
              {file ? 'Choose a different file' : 'Choose file'}
              <input hidden type="file" aria-label="File to import" accept={cas ? '.pdf,application/pdf' : '.csv,.txt,.xlsx,.xls,text/csv,application/vnd.ms-excel,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'}
                     onChange={(e) => setFile(e.target.files?.[0] ?? null)} />
            </Button>
            {file && <Chip sx={{ ml: 1 }} label={`${file.name} · ${(file.size / 1024).toFixed(0)} KB`} onDelete={() => setFile(null)} />}
            {tooBig && <Typography color="error" variant="body2" sx={{ mt: 1 }}>The file is larger than 10 MB. Split it into smaller files.</Typography>}
          </Box>
          {cas && (
            <Box>
              <TextField fullWidth type="password" label="PDF password" value={pdfPassword} onChange={(e) => setPdfPassword(e.target.value)}
                         autoComplete="off" helperText="Usually your PAN in capital letters. Used once to open the file; it is not saved." />
              {file && !/\.pdf$/i.test(file.name) && <Typography color="error" variant="body2" sx={{ mt: 1 }}>Choose the PDF statement.</Typography>}
            </Box>
          )}
          <Typography variant="body2" color="text.secondary">
            Defaults apply to rows that have no member or account column{preset === 'ZERODHA_TRADEBOOK' ? ' (a trade book never does, so pick both)' : preset === 'NUVAMA_PNL' || preset === 'GROWW_PNL' ? ' (a broker report covers one account, so pick both)' : cas ? ' (a CAS belongs to one person: pick them and the mutual fund account to record it in)' : ''}.
          </Typography>
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <TextField select fullWidth label="Default family member" value={memberId} onChange={(e) => { setMemberId(e.target.value === '' ? '' : Number(e.target.value)); setAccountId(''); }}>
              <MenuItem value="">None (file has a member column)</MenuItem>
              {(members.data ?? []).filter((m) => holdings || m.canEdit).map((m) => <MenuItem key={m.id} value={m.id}>{m.fullName}</MenuItem>)}
            </TextField>
            <TextField select fullWidth label="Default account" value={accountId} onChange={(e) => setAccountId(e.target.value === '' ? '' : Number(e.target.value))}>
              <MenuItem value="">None (file has an account column)</MenuItem>
              {memberAccounts.map((a) => <MenuItem key={a.id} value={a.id}>{a.name}</MenuItem>)}
            </TextField>
          </Stack>
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <TextField select fullWidth label="Date format" value={dateFormat} onChange={(e) => setDateFormat(e.target.value)}
                       helperText="Automatic reads 05/03/2024 as 5 March. US-style dates are rejected unless you choose MM/dd/yyyy.">
              {DATE_FORMATS.map((d) => <MenuItem key={d.value} value={d.value}>{d.label}</MenuItem>)}
            </TextField>
            <TextField select fullWidth label="Exchange when the file has none" value={exchange} onChange={(e) => setExchange(e.target.value)}>
              <MenuItem value="">None</MenuItem><MenuItem value="NSE">NSE</MenuItem><MenuItem value="BSE">BSE</MenuItem>
            </TextField>
            {holdings && <TextField fullWidth type="date" label="Statement date" InputLabelProps={{ shrink: true }} value={statementDate}
                                    inputProps={{ max: isoDate() }} onChange={(e) => setStatementDate(e.target.value)}
                                    helperText="Holdings are compared with the ledger as of this date" />}
          </Stack>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!file || tooBig || busy || (cas && (!memberId || !accountId || !/\.pdf$/i.test(file.name)))} onClick={submit}>{busy ? 'Reading file…' : 'Upload and preview'}</Button>
      </DialogActions>
    </Dialog>
  );
}
