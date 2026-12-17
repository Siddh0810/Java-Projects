import { Alert, Button, Card, Chip, Dialog, DialogActions, DialogContent, DialogTitle, IconButton, MenuItem, Stack, Table, TableBody,
  TableCell, TableContainer, TableHead, TableRow, TextField, Typography } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import { zodResolver } from '@hookform/resolvers/zod';
import { useState } from 'react';
import { Controller, useFieldArray, useForm } from 'react-hook-form';
import { z } from 'zod';
import { api, errorMessage } from '../api/client';
import { Account, ACCOUNT_TYPES, FamilyMember } from '../api/types';
import { useAuth } from '../auth/AuthContext';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { PageHeader } from '../components/PageHeader';
import { EmptyState, ErrorState, Loading } from '../components/States';
import { humanize } from '../utils/format';
import { useApi } from '../utils/useApi';

const schema = z.object({
  name: z.string().trim().min(1, 'Required').max(150),
  accountType: z.enum(ACCOUNT_TYPES),
  institution: z.string().max(150).optional(),
  accountRefMasked: z.string().max(40).regex(/^[Xx*\-\s0-9A-Za-z]*$/, 'Use a masked reference like XXXX1234').optional(),
  folioNumber: z.string().max(40).optional(),
  baseCurrency: z.string().regex(/^[A-Z]{3}$/),
  openedOn: z.string().optional(),
  closedOn: z.string().optional(),
  notes: z.string().max(2000).optional(),
  owners: z.array(z.object({ familyMemberId: z.coerce.number<number>().positive('Select a member'), role: z.enum(['PRIMARY', 'JOINT', 'NOMINEE', 'GUARDIAN']) }))
    .min(1).refine((o) => o.filter((x) => x.role === 'PRIMARY').length === 1, 'Exactly one primary owner'),
});
type Form = z.infer<typeof schema>;

export default function AccountsPage() {
  const { isAdmin } = useAuth();
  const accounts = useApi(() => api.get<Account[]>('/accounts').then((r) => r.data), []);
  const members = useApi(() => api.get<FamilyMember[]>('/family-members').then((r) => r.data), []);
  const [editing, setEditing] = useState<Account | 'new' | null>(null);
  const [deleting, setDeleting] = useState<Account | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const name = (id: number) => members.data?.find((m) => m.id === id)?.fullName ?? `#${id}`;

  return (
    <>
      <PageHeader title="Investment Accounts" subtitle="Demat accounts, MF folios, bank and other accounts. Only masked references are stored."
                  actions={isAdmin && <Button variant="contained" startIcon={<AddIcon />} onClick={() => setEditing('new')} disabled={!members.data?.length}>Add account</Button>} />
      {err && <Alert severity="error" sx={{ mb: 2 }} onClose={() => setErr(null)}>{err}</Alert>}
      <Card>
        {accounts.loading ? <Loading /> : accounts.error ? <ErrorState message={accounts.error} onRetry={accounts.reload} /> : !accounts.data?.length ? (
          <EmptyState title="No accounts yet" hint={members.data?.length ? 'Add a demat account or mutual fund folio to start recording transactions.' : 'Add a family member first.'} />
        ) : (
          <TableContainer>
            <Table size="small">
              <TableHead><TableRow><TableCell>Name</TableCell><TableCell>Type</TableCell><TableCell>Institution</TableCell><TableCell>Reference</TableCell><TableCell>Owners</TableCell><TableCell>Status</TableCell>{isAdmin && <TableCell />}</TableRow></TableHead>
              <TableBody>
                {accounts.data.map((a) => (
                  <TableRow key={a.id} hover>
                    <TableCell><Typography fontWeight={600}>{a.name}</Typography></TableCell>
                    <TableCell>{humanize(a.accountType)}</TableCell>
                    <TableCell>{a.institution ?? '—'}</TableCell>
                    <TableCell>{a.accountRefMasked ?? a.folioNumber ?? '—'}</TableCell>
                    <TableCell>{a.owners.map((o) => <Chip key={o.familyMemberId} size="small" sx={{ mr: 0.5 }} label={`${name(o.familyMemberId)} · ${o.role.toLowerCase()}`} />)}</TableCell>
                    <TableCell>{a.closedOn ? <Chip size="small" label={`Closed ${a.closedOn}`} /> : <Chip size="small" color="success" variant="outlined" label="Open" />}</TableCell>
                    {isAdmin && <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                      <Button size="small" onClick={() => setEditing(a)}>Edit</Button>
                      <Button size="small" color="error" onClick={() => setDeleting(a)}>Delete</Button>
                    </TableCell>}
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </TableContainer>
        )}
      </Card>
      {editing && members.data && <AccountDialog account={editing === 'new' ? null : editing} members={members.data}
                                                  onClose={() => setEditing(null)} onSaved={() => { setEditing(null); accounts.reload(); }} />}
      <ConfirmDialog open={!!deleting} danger title="Delete account?" confirmLabel="Delete"
                     message="Accounts with transactions cannot be deleted (set a closing date instead)."
                     onCancel={() => setDeleting(null)}
                     onConfirm={async () => { try { await api.delete(`/accounts/${deleting!.id}`); accounts.reload(); } catch (e) { setErr(errorMessage(e)); } setDeleting(null); }} />
    </>
  );
}

function AccountDialog({ account, members, onClose, onSaved }: { account: Account | null; members: FamilyMember[]; onClose: () => void; onSaved: () => void }) {
  const [error, setError] = useState<string | null>(null);
  const { register, control, handleSubmit, formState: { errors, isSubmitting } } = useForm<Form>({
    resolver: zodResolver(schema),
    defaultValues: {
      name: account?.name ?? '', accountType: account?.accountType ?? 'DEMAT', institution: account?.institution ?? '',
      accountRefMasked: account?.accountRefMasked ?? '', folioNumber: account?.folioNumber ?? '', baseCurrency: account?.baseCurrency ?? 'INR',
      openedOn: account?.openedOn ?? '', closedOn: account?.closedOn ?? '', notes: account?.notes ?? '',
      owners: account?.owners ?? [{ familyMemberId: members[0]?.id, role: 'PRIMARY' }],
    },
  });
  const owners = useFieldArray({ control, name: 'owners' });
  const submit = handleSubmit(async (v) => {
    const body = { ...v, openedOn: v.openedOn || null, closedOn: v.closedOn || null };
    try { if (account) await api.put(`/accounts/${account.id}`, body); else await api.post('/accounts', body); onSaved(); }
    catch (e) { setError(errorMessage(e)); }
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{account ? 'Edit account' : 'Add account'}</DialogTitle>
      <DialogContent>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        <Alert severity="info" sx={{ mb: 2 }}>Never enter brokerage logins, passwords or OTPs. This app only tracks holdings.</Alert>
        <Stack spacing={2}>
          <TextField label="Account name" placeholder="e.g. Zerodha - Self" {...register('name')} error={!!errors.name} helperText={errors.name?.message} />
          <Controller name="accountType" control={control} render={({ field }) => (
            <TextField select label="Type" {...field}>{ACCOUNT_TYPES.map((t) => <MenuItem key={t} value={t}>{humanize(t)}</MenuItem>)}</TextField>
          )} />
          <TextField label="Institution / broker / AMC" {...register('institution')} />
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <TextField fullWidth label="Masked reference" placeholder="XXXX1234" {...register('accountRefMasked')} error={!!errors.accountRefMasked} helperText={errors.accountRefMasked?.message} />
            <TextField fullWidth label="Folio number" {...register('folioNumber')} />
          </Stack>
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <TextField fullWidth label="Currency" {...register('baseCurrency')} error={!!errors.baseCurrency} />
            <TextField fullWidth type="date" label="Opened on" InputLabelProps={{ shrink: true }} {...register('openedOn')} />
            <TextField fullWidth type="date" label="Closed on" InputLabelProps={{ shrink: true }} {...register('closedOn')} />
          </Stack>
          <Typography variant="subtitle2">Owners (legal ownership)</Typography>
          {owners.fields.map((f, i) => (
            <Stack direction="row" spacing={1} key={f.id}>
              <Controller name={`owners.${i}.familyMemberId`} control={control} render={({ field }) => (
                <TextField select fullWidth label="Member" {...field}>{members.map((m) => <MenuItem key={m.id} value={m.id}>{m.fullName}</MenuItem>)}</TextField>
              )} />
              <Controller name={`owners.${i}.role`} control={control} render={({ field }) => (
                <TextField select sx={{ minWidth: 140 }} label="Role" {...field}>{['PRIMARY', 'JOINT', 'NOMINEE', 'GUARDIAN'].map((r) => <MenuItem key={r} value={r}>{humanize(r)}</MenuItem>)}</TextField>
              )} />
              <IconButton aria-label="Remove owner" disabled={owners.fields.length === 1} onClick={() => owners.remove(i)}><DeleteIcon /></IconButton>
            </Stack>
          ))}
          {errors.owners && <Typography color="error" variant="body2">{errors.owners.message ?? errors.owners.root?.message}</Typography>}
          <Button size="small" sx={{ alignSelf: 'flex-start' }} onClick={() => owners.append({ familyMemberId: members[0]?.id, role: 'JOINT' })}>Add owner</Button>
          <TextField label="Notes" multiline minRows={2} {...register('notes')} />
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" onClick={submit} disabled={isSubmitting}>Save</Button></DialogActions>
    </Dialog>
  );
}
