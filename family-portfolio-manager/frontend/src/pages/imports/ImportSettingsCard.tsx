import { Alert, Button, Card, CardContent, CardHeader, Grid, MenuItem, Stack, TextField, Typography } from '@mui/material';
import { useMemo, useState } from 'react';
import { api, errorMessage } from '../../api/client';
import type { Account, FamilyMember, ImportField, ImportJob } from '../../api/types';
import { useApi } from '../../utils/useApi';

const LABELS: Partial<Record<ImportField, string>> = {
  MEMBER: 'Family member', ACCOUNT: 'Account', TYPE: 'Transaction type', TRADE_DATE: 'Trade date', SETTLEMENT_DATE: 'Settlement date',
  SYMBOL: 'Symbol', EXCHANGE: 'Exchange', ISIN: 'ISIN', SCHEME_CODE: 'AMFI scheme code', INSTRUMENT_NAME: 'Instrument / scheme name',
  QUANTITY: 'Quantity / units', PRICE: 'Price / NAV', GROSS_AMOUNT: 'Amount', CHARGES: 'Charges', TAXES: 'Taxes', CURRENCY: 'Currency',
  FX_RATE: 'FX rate', RATIO_FROM: 'Ratio from', RATIO_TO: 'Ratio to', EXTERNAL_REFERENCE: 'Reference / trade ID', NOTES: 'Notes',
  SEGMENT: 'Segment', AVERAGE_COST: 'Average cost', MARKET_VALUE: 'Current value',
};
export const fieldLabel = (f: ImportField) => LABELS[f] ?? f;

/** Column mapping and read settings. Saving re-reads the stored file and validates every row again. */
export function ImportSettingsCard({ job, onSaved }: { job: ImportJob; onSaved: (j: ImportJob) => void }) {
  const members = useApi(() => api.get<FamilyMember[]>('/family-members').then((r) => r.data), []);
  const accounts = useApi(() => api.get<Account[]>('/accounts').then((r) => r.data), []);
  const [columns, setColumns] = useState<Partial<Record<ImportField, string>>>(job.columnMapping ?? {});
  const [memberId, setMemberId] = useState<number | ''>(job.defaultMemberId ?? '');
  const [accountId, setAccountId] = useState<number | ''>(job.defaultAccountId ?? '');
  const [dateFormat, setDateFormat] = useState(job.dateFormat ?? '');
  const [exchange, setExchange] = useState(job.defaultExchange ?? '');
  const [sheet, setSheet] = useState(job.sheetName ?? '');
  const [statementDate, setStatementDate] = useState(job.statementDate ?? '');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const memberAccounts = useMemo(() => (accounts.data ?? []).filter((a) => memberId === '' || a.owners.some((o) => o.familyMemberId === memberId)), [accounts.data, memberId]);

  const used = Object.values(columns).filter(Boolean);
  const duplicateUse = used.length !== new Set(used).size;
  const missing = job.fields.filter((f) => f.required && !columns[f.field]);

  const save = async () => {
    setBusy(true);
    setError(null);
    try {
      const res = await api.put<ImportJob>(`/imports/${job.id}/settings`, {
        columns, defaultMemberId: memberId || null, defaultAccountId: accountId || null, dateFormat, defaultExchange: exchange,
        sheetName: sheet, statementDate: statementDate || null,
      });
      onSaved(res.data);
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      setBusy(false);
    }
  };

  return (
    <Card sx={{ mb: 2 }}>
      <CardHeader title="How to read this file" subheader="Match each field to a column of your file. Unmapped optional fields are left empty." />
      <CardContent>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        <Grid container spacing={2}>
          {job.fields.map((f) => (
            <Grid item xs={12} sm={6} md={4} key={f.field}>
              <TextField select fullWidth size="small" label={`${fieldLabel(f.field)}${f.required ? ' *' : ''}`} value={columns[f.field] ?? ''}
                         error={f.required && !columns[f.field]}
                         onChange={(e) => setColumns((c) => ({ ...c, [f.field]: e.target.value || undefined }))}>
                <MenuItem value=""><em>Not in this file</em></MenuItem>
                {job.headers.map((h) => <MenuItem key={h} value={h}>{h}</MenuItem>)}
              </TextField>
            </Grid>
          ))}
        </Grid>
        {duplicateUse && <Typography color="error" variant="body2" sx={{ mt: 1 }}>A column is mapped to more than one field.</Typography>}
        <Typography variant="subtitle2" sx={{ mt: 3, mb: 1 }}>Defaults and formats</Typography>
        <Grid container spacing={2}>
          <Grid item xs={12} sm={6} md={4}>
            <TextField select fullWidth size="small" label="Default family member" value={memberId}
                       onChange={(e) => { setMemberId(e.target.value === '' ? '' : Number(e.target.value)); setAccountId(''); }}>
              <MenuItem value="">None</MenuItem>
              {(members.data ?? []).map((m) => <MenuItem key={m.id} value={m.id}>{m.fullName}</MenuItem>)}
            </TextField>
          </Grid>
          <Grid item xs={12} sm={6} md={4}>
            <TextField select fullWidth size="small" label="Default account" value={accountId} onChange={(e) => setAccountId(e.target.value === '' ? '' : Number(e.target.value))}>
              <MenuItem value="">None</MenuItem>
              {memberAccounts.map((a) => <MenuItem key={a.id} value={a.id}>{a.name}</MenuItem>)}
            </TextField>
          </Grid>
          <Grid item xs={12} sm={6} md={4}>
            <TextField fullWidth size="small" label="Date format" placeholder="Automatic" value={dateFormat} onChange={(e) => setDateFormat(e.target.value)}
                       helperText="Blank = automatic. e.g. dd/MM/yyyy or MM/dd/yyyy" />
          </Grid>
          <Grid item xs={12} sm={6} md={4}>
            <TextField select fullWidth size="small" label="Exchange when the file has none" value={exchange} onChange={(e) => setExchange(e.target.value)}>
              <MenuItem value="">None</MenuItem><MenuItem value="NSE">NSE</MenuItem><MenuItem value="BSE">BSE</MenuItem>
            </TextField>
          </Grid>
          {job.sheetNames.length > 1 && (
            <Grid item xs={12} sm={6} md={4}>
              <TextField select fullWidth size="small" label="Sheet" value={sheet || job.sheetNames[0]} onChange={(e) => setSheet(e.target.value)}>
                {job.sheetNames.map((s) => <MenuItem key={s} value={s}>{s}</MenuItem>)}
              </TextField>
            </Grid>
          )}
          {job.kind === 'HOLDINGS' && (
            <Grid item xs={12} sm={6} md={4}>
              <TextField fullWidth size="small" type="date" label="Statement date" InputLabelProps={{ shrink: true }} value={statementDate}
                         onChange={(e) => setStatementDate(e.target.value)} />
            </Grid>
          )}
        </Grid>
        <Stack direction="row" spacing={2} alignItems="center" sx={{ mt: 2 }}>
          <Button variant="contained" onClick={save} disabled={busy || duplicateUse}>{busy ? 'Validating…' : 'Save and validate'}</Button>
          {missing.length > 0 && <Typography variant="body2" color="text.secondary">Still required: {missing.map((f) => fieldLabel(f.field)).join(', ')}</Typography>}
        </Stack>
      </CardContent>
    </Card>
  );
}
