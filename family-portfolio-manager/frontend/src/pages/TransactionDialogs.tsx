import { Alert, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Table, TableBody, TableContainer, TableCell,
  TableHead, TableRow, TextField, Typography } from '@mui/material';
import { zodResolver } from '@hookform/resolvers/zod';
import { useEffect, useMemo, useState } from 'react';
import { Controller, useForm } from 'react-hook-form';
import { z } from 'zod';
import { api, errorMessage } from '../api/client';
import { Account, FamilyMember, Instrument, Transaction, TransactionType } from '../api/types';
import { InstrumentPicker } from '../components/InstrumentPicker';
import { Money } from '../components/Money';
import { ErrorState, Loading } from '../components/States';
import { formatDate, formatQty, humanize, isoDate } from '../utils/format';
import { useApi } from '../utils/useApi';
import { decimalText, fieldsFor, HELP, toPayload, transactionSchema, TransactionForm, typesFor } from './transactionForm';

const today = () => isoDate();

// ------------------------------------------------------------------------------------------------
// Add / correct a transaction
// ------------------------------------------------------------------------------------------------

const text = (v: number | null | undefined) => (v === null || v === undefined ? '' : String(v));

export function TransactionDialog({ edit, members, accounts, onClose, onSaved }: {
  edit?: Transaction; members: FamilyMember[]; accounts: Account[]; onClose: () => void; onSaved: (msg: string) => void;
}) {
  const [error, setError] = useState<string | null>(null);
  const [instrument, setInstrument] = useState<Instrument | null>(null);
  const [reason, setReason] = useState('');
  // One key per dialog: double-clicks or network retries cannot create duplicates.
  const [idempotencyKey] = useState(() => crypto.randomUUID());
  const { register, control, watch, setValue, handleSubmit, formState: { errors, isSubmitting } } = useForm<TransactionForm>({
    resolver: zodResolver(transactionSchema),
    defaultValues: edit ? {
      familyMemberId: edit.familyMemberId, accountId: edit.accountId, instrumentId: edit.instrumentId ?? null, type: edit.type,
      tradeDate: edit.tradeDate, quantity: text(edit.quantity), price: text(edit.price), grossAmount: edit.grossAmount ? text(edit.grossAmount) : '',
      charges: edit.charges ? text(edit.charges) : '', taxes: edit.taxes ? text(edit.taxes) : '', ratioFrom: text(edit.ratioFrom), ratioTo: text(edit.ratioTo),
      currency: edit.currency, fxRate: text(edit.fxRate), externalReference: edit.externalReference ?? '', notes: edit.notes ?? '',
    } : { familyMemberId: members[0]?.id, accountId: 0, instrumentId: null, type: 'BUY', tradeDate: today(), currency: 'INR', charges: '', taxes: '' },
  });

  useEffect(() => {
    if (edit?.instrumentId) api.get<Instrument>(`/instruments/${edit.instrumentId}`).then((r) => setInstrument(r.data)).catch(() => {});
  }, [edit]);

  const memberId = Number(watch('familyMemberId'));
  const type = watch('type') as TransactionType;
  const currency = watch('currency');
  const memberAccounts = useMemo(
    () => accounts.filter((a) => !a.closedOn && a.owners.some((o) => o.familyMemberId === memberId)), [accounts, memberId]);
  const types = typesFor(instrument?.assetType ?? null);
  const fields = fieldsFor(type);
  const isMf = instrument?.assetType === 'MUTUAL_FUND';

  useEffect(() => { if (!types.includes(type)) setValue('type', types[0]); }, [types, type, setValue]);
  useEffect(() => { if (instrument) setValue('currency', instrument.currency); }, [instrument, setValue]);

  const submit = handleSubmit(async (v) => {
    setError(null);
    const payload = toPayload({ ...v, instrumentId: instrument?.id ?? null });
    try {
      if (edit) {
        await api.put(`/transactions/${edit.id}`, { transaction: payload, reason });
        onSaved('Correction saved. The original is kept in history and holdings were recalculated.');
      } else {
        await api.post('/transactions', payload, { headers: { 'Idempotency-Key': idempotencyKey } });
        onSaved('Transaction recorded and holdings updated.');
      }
    } catch (e) { setError(errorMessage(e)); }
  });

  const numField = (name: keyof TransactionForm, label: string, helper?: string) => (
    <TextField fullWidth label={label} inputMode="decimal" {...register(name)} error={!!errors[name]}
               helperText={(errors[name]?.message as string) ?? helper} />
  );
  const isIncome = type.includes('DIVIDEND') || type.includes('IDCW');

  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{edit ? `Correct transaction #${edit.id}` : 'Add transaction'}</DialogTitle>
      <DialogContent>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        {members.length === 0 && <Alert severity="warning" sx={{ mb: 2 }}>You do not have edit permission for any family member.</Alert>}
        <Stack spacing={2} sx={{ mt: 1 }}>
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <Controller name="familyMemberId" control={control} render={({ field }) => (
              <TextField select fullWidth label="Family member" {...field} value={field.value ?? ''}
                         error={!!errors.familyMemberId} helperText={errors.familyMemberId?.message}>
                {members.map((m) => <MenuItem key={m.id} value={m.id}>{m.fullName}</MenuItem>)}
              </TextField>)} />
            <Controller name="accountId" control={control} render={({ field }) => (
              <TextField select fullWidth label="Account" {...field} value={field.value || ''} error={!!errors.accountId}
                         helperText={errors.accountId?.message ?? (memberAccounts.length ? undefined : 'This member owns no open accounts')}>
                {memberAccounts.map((a) => <MenuItem key={a.id} value={a.id}>{a.name}</MenuItem>)}
              </TextField>)} />
          </Stack>
          <InstrumentPicker value={instrument} onChange={(i) => { setInstrument(i); setValue('instrumentId', i?.id ?? null); }}
                            label="Investment (leave empty for account-level cash entries)" />
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <Controller name="type" control={control} render={({ field }) => (
              <TextField select fullWidth label="Transaction type" {...field} helperText={HELP[type]}>
                {types.map((t) => <MenuItem key={t} value={t}>{humanize(t)}</MenuItem>)}
              </TextField>)} />
            <TextField fullWidth type="date" label="Trade date" InputLabelProps={{ shrink: true }} inputProps={{ max: today() }}
                       {...register('tradeDate')} error={!!errors.tradeDate} helperText={errors.tradeDate?.message} />
          </Stack>
          {(fields.includes('quantity') || fields.includes('price') || fields.includes('grossAmount')) && (
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              {fields.includes('quantity') && numField('quantity', isMf ? 'Units' : 'Quantity', type === 'OTHER_ADJUSTMENT' ? 'Negative to remove' : undefined)}
              {fields.includes('price') && numField('price', isMf ? 'NAV' : 'Price per unit')}
              {fields.includes('grossAmount') && numField('grossAmount', type === 'OTHER_ADJUSTMENT' ? 'Value (cost or proceeds)' : 'Gross amount',
                fields.includes('price') ? 'Leave blank to use quantity × price' : undefined)}
            </Stack>
          )}
          {(fields.includes('charges') || fields.includes('taxes')) && (
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              {fields.includes('charges') && numField('charges', isMf ? 'Charges / stamp duty' : 'Brokerage & charges')}
              {fields.includes('taxes') && numField('taxes', isIncome ? 'Tax withheld (TDS)' : 'Taxes (STT, GST)')}
            </Stack>
          )}
          {fields.includes('ratio') && (
            <Stack direction="row" spacing={2} alignItems="center">
              {numField('ratioFrom', type === 'BONUS_SHARES' ? 'For every (held)' : 'From')}
              <Typography>:</Typography>
              {numField('ratioTo', type === 'BONUS_SHARES' ? 'Bonus shares' : 'To')}
            </Stack>
          )}
          {currency && currency !== 'INR' && numField('fxRate', `Exchange rate ${currency}→INR on trade date`)}
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <TextField fullWidth label="Reference (contract note / order no.)" {...register('externalReference')}
                       helperText="Used to prevent duplicate entries" />
            <TextField fullWidth label="Notes" {...register('notes')} error={!!errors.notes} helperText={errors.notes?.message} />
          </Stack>
          {edit && <TextField required label="Reason for correction" value={reason} onChange={(e) => setReason(e.target.value)}
                              helperText="Stored in the audit trail" />}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" onClick={submit} disabled={isSubmitting || (!!edit && !reason.trim())}>
          {edit ? 'Save correction' : 'Save'}
        </Button>
      </DialogActions>
    </Dialog>
  );
}

// ------------------------------------------------------------------------------------------------
// Transfer between family members / accounts
// ------------------------------------------------------------------------------------------------

const transferSchema = z.object({
  fromMemberId: z.coerce.number<number>().positive(), fromAccountId: z.coerce.number<number>().positive('Select account'),
  toMemberId: z.coerce.number<number>().positive(), toAccountId: z.coerce.number<number>().positive('Select account'),
  tradeDate: z.string().min(1), quantity: decimalText.refine((q) => q !== '' && Number(q) > 0, 'Must be positive'), notes: z.string().optional(),
});
type TransferForm = z.infer<typeof transferSchema>;

export function TransferDialog({ members, accounts, onClose, onSaved }: {
  members: FamilyMember[]; accounts: Account[]; onClose: () => void; onSaved: () => void;
}) {
  const [instrument, setInstrument] = useState<Instrument | null>(null);
  const [error, setError] = useState<string | null>(null);
  const { register, control, watch, handleSubmit, formState: { errors, isSubmitting } } = useForm<TransferForm>({
    resolver: zodResolver(transferSchema),
    defaultValues: { fromMemberId: members[0]?.id, toMemberId: members[1]?.id ?? members[0]?.id, tradeDate: today() },
  });
  const accFor = (m: number) => accounts.filter((a) => a.owners.some((o) => o.familyMemberId === Number(m)));
  const memberItems = members.map((m) => ({ id: m.id, name: m.fullName }));
  const sel = (name: 'fromMemberId' | 'toMemberId' | 'fromAccountId' | 'toAccountId', label: string, items: { id: number; name: string }[]) => (
    <Controller name={name} control={control} render={({ field }) => (
      <TextField select fullWidth label={label} {...field} value={field.value ?? ''} error={!!errors[name]} helperText={errors[name]?.message}>
        {items.map((i) => <MenuItem key={i.id} value={i.id}>{i.name}</MenuItem>)}
      </TextField>)} />
  );
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Transfer between family members / accounts</DialogTitle>
      <DialogContent>
        <Alert severity="info" sx={{ mb: 2 }}>
          Original cost and acquisition dates move with the units (FIFO). No gain or loss is realized, and family totals are unchanged.
        </Alert>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        <Stack spacing={2}>
          <InstrumentPicker value={instrument} onChange={setInstrument} />
          <Stack direction="row" spacing={2}>{sel('fromMemberId', 'From member', memberItems)}{sel('fromAccountId', 'From account', accFor(watch('fromMemberId')))}</Stack>
          <Stack direction="row" spacing={2}>{sel('toMemberId', 'To member', memberItems)}{sel('toAccountId', 'To account', accFor(watch('toMemberId')))}</Stack>
          <Stack direction="row" spacing={2}>
            <TextField fullWidth type="date" label="Date" InputLabelProps={{ shrink: true }} {...register('tradeDate')} />
            <TextField fullWidth label="Quantity / units" {...register('quantity')} error={!!errors.quantity} helperText={errors.quantity?.message} />
          </Stack>
          <TextField label="Notes" {...register('notes')} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={isSubmitting || !instrument} onClick={handleSubmit(async (v) => {
          try { await api.post('/transactions/transfers', { ...v, instrumentId: instrument!.id }); onSaved(); }
          catch (e) { setError(errorMessage(e)); }
        })}>Record transfer</Button>
      </DialogActions>
    </Dialog>
  );
}

// ------------------------------------------------------------------------------------------------
// Merger / demerger
// ------------------------------------------------------------------------------------------------

export function CorporateActionDialog({ kind, setKind, members, accounts, onClose, onSaved }: {
  kind: 'merger' | 'demerger'; setKind: (k: 'merger' | 'demerger') => void; members: FamilyMember[]; accounts: Account[];
  onClose: () => void; onSaved: () => void;
}) {
  const [from, setFrom] = useState<Instrument | null>(null);
  const [to, setTo] = useState<Instrument | null>(null);
  const [memberId, setMemberId] = useState<number>(members[0]?.id);
  const [accountId, setAccountId] = useState<number | ''>('');
  const [date, setDate] = useState(today());
  const [qty, setQty] = useState('');
  const [ratio, setRatio] = useState('');
  const [pct, setPct] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const accs = accounts.filter((a) => a.owners.some((o) => o.familyMemberId === memberId));

  const save = async () => {
    setBusy(true);
    setError(null);
    try {
      if (kind === 'merger') {
        await api.post('/transactions/corporate-actions/merger', {
          familyMemberId: memberId, accountId, fromInstrumentId: from?.id, toInstrumentId: to?.id, effectiveDate: date,
          newQuantity: qty || null, newSharesPerOldShare: ratio || null,
        });
      } else {
        await api.post('/transactions/corporate-actions/demerger', {
          familyMemberId: memberId, accountId, parentInstrumentId: from?.id, childInstrumentId: to?.id, effectiveDate: date,
          costApportionPct: pct ? Number(pct) / 100 : null, childQuantity: qty || null, childSharesPerParentShare: ratio || null,
        });
      }
      onSaved();
    } catch (e) { setError(errorMessage(e)); } finally { setBusy(false); }
  };

  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Record {kind}</DialogTitle>
      <DialogContent>
        <Stack direction="row" spacing={1} sx={{ mb: 2 }}>
          <Chip label="Merger" color={kind === 'merger' ? 'primary' : 'default'} onClick={() => setKind('merger')} />
          <Chip label="Demerger" color={kind === 'demerger' ? 'primary' : 'default'} onClick={() => setKind('demerger')} />
        </Stack>
        <Alert severity="info" sx={{ mb: 2 }}>
          {kind === 'merger'
            ? 'All shares of the merged company are replaced by shares of the surviving company. Cost basis and acquisition dates carry over; no gain is realized.'
            : "The parent stays. The stated percentage of its cost (from the company's cost-apportionment announcement) moves to the new company's shares."}
        </Alert>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        <Stack spacing={2}>
          <Stack direction="row" spacing={2}>
            <TextField select fullWidth label="Member" value={memberId ?? ''} onChange={(e) => { setMemberId(Number(e.target.value)); setAccountId(''); }}>
              {members.map((m) => <MenuItem key={m.id} value={m.id}>{m.fullName}</MenuItem>)}
            </TextField>
            <TextField select fullWidth label="Account" value={accountId} onChange={(e) => setAccountId(Number(e.target.value))}>
              {accs.map((a) => <MenuItem key={a.id} value={a.id}>{a.name}</MenuItem>)}
            </TextField>
          </Stack>
          <InstrumentPicker label={kind === 'merger' ? 'Company being merged (old)' : 'Parent company'} value={from} onChange={setFrom} />
          <InstrumentPicker label={kind === 'merger' ? 'Surviving company (new)' : 'Resulting company'} value={to} onChange={setTo} />
          <TextField type="date" label="Effective / record date" InputLabelProps={{ shrink: true }} value={date} onChange={(e) => setDate(e.target.value)} />
          {kind === 'demerger' && <TextField label="Cost apportioned to new company (%)" value={pct} onChange={(e) => setPct(e.target.value)} />}
          <Stack direction="row" spacing={2}>
            <TextField fullWidth label="New shares received" value={qty} onChange={(e) => setQty(e.target.value)} helperText="or give the ratio" />
            <TextField fullWidth label="New shares per old share" value={ratio} onChange={(e) => setRatio(e.target.value)} helperText="Fractions are not credited" />
          </Stack>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" onClick={save}
                disabled={busy || !from || !to || !accountId || (!qty && !ratio) || (kind === 'demerger' && !pct)}>Record</Button>
      </DialogActions>
    </Dialog>
  );
}

// ------------------------------------------------------------------------------------------------
// Details and correction history
// ------------------------------------------------------------------------------------------------

export function HistoryDialog({ t, onClose }: { t: Transaction; onClose: () => void }) {
  const h = useApi(() => api.get<Transaction[]>(`/transactions/${t.id}/history`).then((r) => r.data), [t.id]);
  const details: Record<string, unknown> = {
    Type: humanize(t.type), Leg: t.leg, 'Trade date': formatDate(t.tradeDate), Quantity: formatQty(t.quantity), Price: t.price,
    Gross: t.grossAmount, Charges: t.charges, Taxes: t.taxes, Net: t.netAmount, Currency: t.currency, 'FX rate': t.fxRate,
    'Linked transaction': t.linkedTransactionId, Source: humanize(t.source), Reference: t.externalReference, Notes: t.notes,
    Status: t.status, 'Status reason': t.statusReason, Created: new Date(t.createdAt).toLocaleString('en-IN'),
  };
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Transaction #{t.id}</DialogTitle>
      <DialogContent>
        <Box component="dl" sx={{ display: 'grid', gridTemplateColumns: 'max-content 1fr', columnGap: 3, rowGap: 0.5, mb: 3 }}>
          {Object.entries(details).filter(([, v]) => v !== undefined && v !== null && v !== '').map(([k, v]) => (
            <Box key={k} sx={{ display: 'contents' }}>
              <Typography component="dt" color="text.secondary">{k}</Typography>
              <Typography component="dd" sx={{ m: 0 }}>{String(v)}</Typography>
            </Box>
          ))}
        </Box>
        <Typography variant="h6" gutterBottom>Version history</Typography>
        {h.loading ? <Loading /> : h.error ? <ErrorState message={h.error} /> : (
          <TableContainer><Table size="small">
            <TableHead><TableRow><TableCell>#</TableCell><TableCell>Status</TableCell><TableCell>Date</TableCell>
              <TableCell align="right">Qty</TableCell><TableCell align="right">Net</TableCell><TableCell>Reason</TableCell></TableRow></TableHead>
            <TableBody>
              {h.data?.map((v) => (
                <TableRow key={v.id}>
                  <TableCell>{v.id}</TableCell><TableCell>{humanize(v.status)}</TableCell><TableCell>{formatDate(v.tradeDate)}</TableCell>
                  <TableCell align="right">{formatQty(v.quantity)}</TableCell>
                  <TableCell align="right"><Money value={v.netAmount} currency={v.currency} /></TableCell>
                  <TableCell>{v.statusReason ?? '—'}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table></TableContainer>
        )}
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  );
}
