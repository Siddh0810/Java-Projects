import { Alert, Button, Card, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Table, TableBody, TableCell,
  TableContainer, TableHead, TablePagination, TableRow, TextField } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import { zodResolver } from '@hookform/resolvers/zod';
import { useState } from 'react';
import { Controller, useForm } from 'react-hook-form';
import { z } from 'zod';
import { api, errorMessage } from '../api/client';
import { ASSET_TYPES, Instrument, MF_CATEGORIES, Page } from '../api/types';
import { useAuth } from '../auth/AuthContext';
import { PageHeader } from '../components/PageHeader';
import { EmptyState, ErrorState, Loading } from '../components/States';
import { humanize } from '../utils/format';
import { useApi } from '../utils/useApi';

const opt = (re: RegExp, msg: string) => z.union([z.literal(''), z.string().regex(re, msg)]).optional();
export const instrumentSchema = z.object({
  assetType: z.enum(ASSET_TYPES),
  name: z.string().trim().min(1, 'Required').max(250),
  symbol: z.string().max(40).optional(),
  exchange: z.union([z.literal(''), z.enum(['NSE', 'BSE', 'NASDAQ', 'NYSE', 'LSE', 'OTHER'])]).optional(),
  isin: opt(/^[A-Z]{2}[A-Z0-9]{9}[0-9]$/, 'Invalid ISIN'),
  schemeCode: opt(/^[0-9]{1,10}$/, 'Numeric AMFI code'),
  amc: z.string().max(150).optional(),
  fundCategory: z.union([z.literal(''), z.enum(MF_CATEGORIES)]).optional(),
  planType: z.union([z.literal(''), z.enum(['DIRECT', 'REGULAR'])]).optional(),
  optionType: z.union([z.literal(''), z.enum(['GROWTH', 'IDCW_PAYOUT', 'IDCW_REINVEST'])]).optional(),
  sector: z.string().max(100).optional(),
  marketCapBucket: z.union([z.literal(''), z.enum(['LARGE', 'MID', 'SMALL', 'MICRO'])]).optional(),
  currency: opt(/^[A-Z]{3}$/, '3-letter code'),
  providerSymbol: opt(/^[A-Za-z0-9.&_^-]{1,60}$/, 'Letters, digits and . & _ ^ - only'),
}).superRefine((v, ctx) => {
  if (v.assetType === 'MUTUAL_FUND' && !v.schemeCode && !v.isin) ctx.addIssue({ code: 'custom', path: ['schemeCode'], message: 'Scheme code or ISIN is required for NAV matching' });
  if ((v.assetType === 'STOCK' || v.assetType === 'ETF') && (!v.symbol || !v.exchange)) ctx.addIssue({ code: 'custom', path: ['symbol'], message: 'Symbol and exchange are required' });
});
type Form = z.infer<typeof instrumentSchema>;

export default function InstrumentsPage() {
  // Shared instruments are edited by the platform administrator; a family administrator edits their family's private ones.
  const { isPlatformAdmin, isAdmin: isFamilyAdmin, canWrite } = useAuth();
  const canEdit = (i: Instrument) => isPlatformAdmin || (isFamilyAdmin && !!i.privateToFamily);
  const isAdmin = isPlatformAdmin || isFamilyAdmin;
  const [q, setQ] = useState('');
  const [type, setType] = useState('');
  const [page, setPage] = useState(0);
  const [editing, setEditing] = useState<Instrument | 'new' | null>(null);
  const list = useApi(() => api.get<Page<Instrument>>('/instruments', { params: { q: q || undefined, assetType: type || undefined, page, size: 25 } }).then((r) => r.data), [q, type, page]);

  return (
    <>
      <PageHeader title="Instruments" subtitle="Stocks, ETFs, mutual fund schemes and other investments"
                  actions={canWrite && <Button variant="contained" startIcon={<AddIcon />} onClick={() => setEditing('new')}>Add instrument</Button>} />
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} sx={{ mb: 2 }}>
        <TextField size="small" label="Search name, symbol, scheme code, ISIN" value={q} onChange={(e) => { setQ(e.target.value); setPage(0); }} sx={{ minWidth: 320 }} />
        <TextField size="small" select label="Asset type" value={type} onChange={(e) => { setType(e.target.value); setPage(0); }} sx={{ minWidth: 200 }}>
          <MenuItem value="">All</MenuItem>{ASSET_TYPES.map((t) => <MenuItem key={t} value={t}>{humanize(t)}</MenuItem>)}
        </TextField>
      </Stack>
      <Card>
        {list.loading ? <Loading /> : list.error ? <ErrorState message={list.error} onRetry={list.reload} /> : !list.data?.content.length ? (
          <EmptyState title="No instruments found" hint="Add the stocks and mutual fund schemes your family holds." />
        ) : (
          <>
            <TableContainer><Table size="small">
              <TableHead><TableRow><TableCell>Name</TableCell><TableCell>Type</TableCell><TableCell>Symbol / Code</TableCell><TableCell>Exchange</TableCell><TableCell>Category / Sector</TableCell><TableCell>Currency</TableCell>{isAdmin && <TableCell />}</TableRow></TableHead>
              <TableBody>{list.data.content.map((i) => (
                <TableRow key={i.id} hover>
                  <TableCell>{i.name}{i.privateToFamily && <Chip size="small" variant="outlined" label="Private" sx={{ ml: 1 }} title="Only your family sees this instrument" />}
                    {i.amc && <div style={{ opacity: 0.7, fontSize: 12 }}>{i.amc}</div>}</TableCell>
                  <TableCell>{humanize(i.assetType)}</TableCell>
                  <TableCell>{i.symbol ?? i.schemeCode ?? i.isin ?? '—'}</TableCell>
                  <TableCell>{i.exchange ?? '—'}</TableCell>
                  <TableCell>{i.fundCategory ? humanize(i.fundCategory) : i.sector ?? '—'}</TableCell>
                  <TableCell>{i.currency}</TableCell>
                  {isAdmin && <TableCell align="right">{canEdit(i) && <Button size="small" onClick={() => setEditing(i)}>Edit</Button>}</TableCell>}
                </TableRow>))}
              </TableBody>
            </Table></TableContainer>
            <TablePagination component="div" count={list.data.totalElements} page={page} rowsPerPage={25} rowsPerPageOptions={[25]} onPageChange={(_, p) => setPage(p)} />
          </>
        )}
      </Card>
      {editing && <InstrumentDialog instrument={editing === 'new' ? null : editing} onClose={() => setEditing(null)} onSaved={() => { setEditing(null); list.reload(); }} />}
    </>
  );
}

export function InstrumentDialog({ instrument, onClose, onSaved }: { instrument: Instrument | null; onClose: () => void; onSaved: (i: Instrument) => void }) {
  const [error, setError] = useState<string | null>(null);
  const { register, control, watch, handleSubmit, formState: { errors, isSubmitting } } = useForm<Form>({
    resolver: zodResolver(instrumentSchema),
    defaultValues: {
      assetType: instrument?.assetType ?? 'STOCK', name: instrument?.name ?? '', symbol: instrument?.symbol ?? '', exchange: (instrument?.exchange as Form['exchange']) ?? 'NSE',
      isin: instrument?.isin ?? '', schemeCode: instrument?.schemeCode ?? '', amc: instrument?.amc ?? '', fundCategory: (instrument?.fundCategory as Form['fundCategory']) ?? '',
      planType: (instrument?.planType as Form['planType']) ?? '', optionType: (instrument?.optionType as Form['optionType']) ?? '', sector: instrument?.sector ?? '',
      marketCapBucket: (instrument?.marketCapBucket as Form['marketCapBucket']) ?? '', currency: instrument?.currency ?? '',
      providerSymbol: instrument?.providerSymbol ?? '',
    },
  });
  const isMf = watch('assetType') === 'MUTUAL_FUND';
  const submit = handleSubmit(async (v) => {
    const body = Object.fromEntries(Object.entries(v).map(([k, x]) => [k, x === '' ? null : x]));
    try {
      const r = instrument ? await api.put<Instrument>(`/instruments/${instrument.id}`, body) : await api.post<Instrument>('/instruments', body);
      onSaved(r.data);
    } catch (e) { setError(errorMessage(e)); }
  });
  const sel = (name: keyof Form, label: string, options: readonly string[]) => (
    <Controller name={name} control={control} render={({ field }) => (
      <TextField select fullWidth label={label} {...field} value={field.value ?? ''} error={!!errors[name]} helperText={errors[name]?.message as string}>
        <MenuItem value="">—</MenuItem>{options.map((o) => <MenuItem key={o} value={o}>{humanize(o)}</MenuItem>)}
      </TextField>)} />
  );
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{instrument ? 'Edit instrument' : 'Add instrument'}</DialogTitle>
      <DialogContent>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        {!instrument && <Alert severity="info" sx={{ mb: 2 }}>
          Listed securities and funds (with an exchange symbol, scheme code or ISIN) are shared by every family on this app.
          Anything without one, such as unlisted shares, stays private to your family.
        </Alert>}
        <Stack spacing={2} sx={{ mt: 1 }}>
          <Controller name="assetType" control={control} render={({ field }) => (
            <TextField select label="Asset type" {...field} disabled={!!instrument}>{ASSET_TYPES.map((t) => <MenuItem key={t} value={t}>{humanize(t)}</MenuItem>)}</TextField>)} />
          <TextField label={isMf ? 'Scheme name' : 'Company / instrument name'} {...register('name')} error={!!errors.name} helperText={errors.name?.message} />
          {isMf ? (<>
            <Stack direction="row" spacing={2}>
              <TextField fullWidth label="AMFI scheme code" {...register('schemeCode')} error={!!errors.schemeCode} helperText={errors.schemeCode?.message} />
              <TextField fullWidth label="ISIN" {...register('isin')} error={!!errors.isin} helperText={errors.isin?.message} />
            </Stack>
            <TextField label="AMC" {...register('amc')} />
            <Stack direction="row" spacing={2}>{sel('fundCategory', 'Category', MF_CATEGORIES)}{sel('planType', 'Plan', ['DIRECT', 'REGULAR'])}{sel('optionType', 'Option', ['GROWTH', 'IDCW_PAYOUT', 'IDCW_REINVEST'])}</Stack>
          </>) : (<>
            <Stack direction="row" spacing={2}>
              <TextField fullWidth label="Symbol" {...register('symbol', { setValueAs: (v: string) => v?.toUpperCase() })} error={!!errors.symbol} helperText={errors.symbol?.message} />
              {sel('exchange', 'Exchange', ['NSE', 'BSE', 'NASDAQ', 'NYSE', 'LSE', 'OTHER'])}
            </Stack>
            <TextField label="ISIN" {...register('isin')} error={!!errors.isin} helperText={errors.isin?.message} />
            <Stack direction="row" spacing={2}><TextField fullWidth label="Sector" {...register('sector')} />{sel('marketCapBucket', 'Market cap', ['LARGE', 'MID', 'SMALL', 'MICRO'])}</Stack>
            <TextField label="Market data symbol (optional)" {...register('providerSymbol')} error={!!errors.providerSymbol}
                       helperText={errors.providerSymbol?.message ?? 'Only if the price provider uses a different ticker, e.g. 500325 or 500325.BSE'} />
          </>)}
          <TextField label="Currency (blank = from exchange)" {...register('currency')} error={!!errors.currency} helperText={errors.currency?.message} />
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" onClick={submit} disabled={isSubmitting}>Save</Button></DialogActions>
    </Dialog>
  );
}
