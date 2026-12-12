import { Alert, Avatar, Button, Card, CardActions, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, Grid,
  MenuItem, Stack, TextField, Typography } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import { zodResolver } from '@hookform/resolvers/zod';
import { useState } from 'react';
import { Controller, useForm } from 'react-hook-form';
import { useNavigate } from 'react-router-dom';
import { z } from 'zod';
import { api, errorMessage } from '../api/client';
import { FamilyMember, RELATIONSHIPS } from '../api/types';
import { useAuth } from '../auth/AuthContext';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { PageHeader } from '../components/PageHeader';
import { EmptyState, ErrorState, Loading } from '../components/States';
import { humanize } from '../utils/format';
import { useApi } from '../utils/useApi';

export const memberSchema = z.object({
  fullName: z.string().trim().min(1, 'Required').max(150),
  relationship: z.enum(RELATIONSHIPS),
  dateOfBirth: z.string().optional().refine((d) => !d || new Date(d) < new Date(), 'Must be in the past'),
  email: z.union([z.literal(''), z.string().email('Invalid email')]).optional(),
  phone: z.string().max(30).regex(/^[0-9+()\-\s]*$/, 'Invalid phone').optional(),
  panLast4: z.union([z.literal(''), z.string().regex(/^[A-Z0-9]{4}$/, 'Exactly 4 characters (last 4 of PAN only)')]).optional(),
  notes: z.string().max(2000).optional(),
});
type MemberForm = z.infer<typeof memberSchema>;

export default function FamilyPage() {
  const { isAdmin } = useAuth();
  const navigate = useNavigate();
  const { data, error, loading, reload } = useApi(() => api.get<FamilyMember[]>('/family-members').then((r) => r.data), []);
  const [editing, setEditing] = useState<FamilyMember | 'new' | null>(null);
  const [deleting, setDeleting] = useState<FamilyMember | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);

  return (
    <>
      <PageHeader title="Family Members" subtitle="Everyone whose investments you track"
                  actions={isAdmin && <Button variant="contained" startIcon={<AddIcon />} onClick={() => setEditing('new')}>Add member</Button>} />
      {actionError && <Alert severity="error" sx={{ mb: 2 }} onClose={() => setActionError(null)}>{actionError}</Alert>}
      {loading ? <Loading /> : error ? <ErrorState message={error} onRetry={reload} /> : !data?.length ? (
        <Card><EmptyState title="No family members yet" hint={isAdmin ? 'Start by adding yourself, then other family members.' : 'Ask your administrator to grant you access.'}
                          action={isAdmin && <Button variant="contained" onClick={() => setEditing('new')}>Add member</Button>} /></Card>
      ) : (
        <Grid container spacing={2}>
          {data.map((m) => (
            <Grid item xs={12} sm={6} lg={4} key={m.id}>
              <Card sx={{ height: '100%', display: 'flex', flexDirection: 'column' }}>
                <CardContent sx={{ flexGrow: 1 }}>
                  <Stack direction="row" spacing={2} alignItems="center">
                    <Avatar sx={{ bgcolor: 'primary.main' }}>{m.fullName.charAt(0)}</Avatar>
                    <div>
                      <Typography variant="h6">{m.fullName}</Typography>
                      <Chip size="small" label={humanize(m.relationship)} />
                    </div>
                  </Stack>
                  {m.notes && <Typography variant="body2" color="text.secondary" sx={{ mt: 2 }}>{m.notes}</Typography>}
                </CardContent>
                <CardActions>
                  <Button size="small" onClick={() => navigate(`/holdings/all?member=${m.id}`)}>View portfolio</Button>
                  {isAdmin && <Button size="small" onClick={() => setEditing(m)}>Edit</Button>}
                  {isAdmin && <Button size="small" color="error" onClick={() => setDeleting(m)}>Remove</Button>}
                </CardActions>
              </Card>
            </Grid>
          ))}
        </Grid>
      )}
      {editing && <MemberDialog member={editing === 'new' ? null : editing} onClose={() => setEditing(null)} onSaved={() => { setEditing(null); reload(); }} />}
      <ConfirmDialog open={!!deleting} danger title="Remove family member?" confirmLabel="Remove"
                     message={`${deleting?.fullName} will be removed. Members with transactions cannot be removed; their financial history is preserved.`}
                     onCancel={() => setDeleting(null)}
                     onConfirm={async () => {
                       try { await api.delete(`/family-members/${deleting!.id}`); reload(); } catch (e) { setActionError(errorMessage(e)); }
                       setDeleting(null);
                     }} />
    </>
  );
}

function MemberDialog({ member, onClose, onSaved }: { member: FamilyMember | null; onClose: () => void; onSaved: () => void }) {
  const [error, setError] = useState<string | null>(null);
  const { register, control, handleSubmit, formState: { errors, isSubmitting } } = useForm<MemberForm>({
    resolver: zodResolver(memberSchema),
    defaultValues: { fullName: member?.fullName ?? '', relationship: member?.relationship ?? 'SELF', dateOfBirth: member?.dateOfBirth ?? '',
      email: member?.email ?? '', phone: member?.phone ?? '', panLast4: member?.panLast4 ?? '', notes: member?.notes ?? '' },
  });
  const submit = handleSubmit(async (v) => {
    const body = { ...v, dateOfBirth: v.dateOfBirth || null };
    try {
      if (member) await api.put(`/family-members/${member.id}`, body); else await api.post('/family-members', body);
      onSaved();
    } catch (e) { setError(errorMessage(e)); }
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{member ? 'Edit family member' : 'Add family member'}</DialogTitle>
      <DialogContent>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        <Stack spacing={2} sx={{ mt: 1 }}>
          <TextField label="Full name" required {...register('fullName')} error={!!errors.fullName} helperText={errors.fullName?.message} />
          <Controller name="relationship" control={control} render={({ field }) => (
            <TextField select label="Relationship" {...field}>{RELATIONSHIPS.map((r) => <MenuItem key={r} value={r}>{humanize(r)}</MenuItem>)}</TextField>
          )} />
          <TextField type="date" label="Date of birth (optional)" InputLabelProps={{ shrink: true }} {...register('dateOfBirth')} error={!!errors.dateOfBirth} helperText={errors.dateOfBirth?.message} />
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <TextField fullWidth label="Email (optional)" {...register('email')} error={!!errors.email} helperText={errors.email?.message} />
            <TextField fullWidth label="Phone (optional)" {...register('phone')} error={!!errors.phone} helperText={errors.phone?.message} />
          </Stack>
          <TextField label="PAN last 4 (optional)" {...register('panLast4', { setValueAs: (v: string) => v?.toUpperCase() })}
                     error={!!errors.panLast4} helperText={errors.panLast4?.message ?? 'Only the last 4 characters are stored'} />
          <TextField label="Notes" multiline minRows={2} {...register('notes')} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" onClick={submit} disabled={isSubmitting}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}
