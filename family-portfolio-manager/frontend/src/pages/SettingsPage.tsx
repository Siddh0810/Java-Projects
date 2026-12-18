import { Alert, Button, Card, CardContent, Stack, TextField, Typography, FormControlLabel, Switch } from '@mui/material';
import { zodResolver } from '@hookform/resolvers/zod';
import { useState } from 'react';
import { useForm } from 'react-hook-form';
import { z } from 'zod';
import { api, errorMessage } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { useColorMode } from '../App';
import { PageHeader } from '../components/PageHeader';
import { FamilyDataCard } from '../components/FamilyDataCard';
import { TwoFactorCard } from '../components/TwoFactor';
import { passwordSchema } from './AuthPages';

const schema = z.object({ currentPassword: z.string().min(1, 'Required'), newPassword: passwordSchema, confirm: z.string() })
  .refine((v) => v.newPassword === v.confirm, { path: ['confirm'], message: 'Passwords do not match' });

export default function SettingsPage() {
  const { user, setUser } = useAuth();
  const { mode, toggle } = useColorMode();
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const [name, setName] = useState(user?.fullName ?? '');
  const { register, handleSubmit, reset, formState: { errors, isSubmitting } } = useForm<z.infer<typeof schema>>({ resolver: zodResolver(schema) });

  return (
    <>
      <PageHeader title="Settings" subtitle="Profile, family, security and appearance" />
      {msg && <Alert severity={msg.ok ? 'success' : 'error'} sx={{ mb: 2 }} onClose={() => setMsg(null)}>{msg.text}</Alert>}
      <Stack spacing={3} sx={{ maxWidth: 560 }}>
        <Card><CardContent>
          <Typography variant="h6" gutterBottom>Profile</Typography>
          <Stack direction="row" spacing={2}>
            <TextField fullWidth label="Full name" value={name} onChange={(e) => setName(e.target.value)} />
            <Button variant="outlined" disabled={!name.trim()} onClick={async () => {
              try { const r = await api.put('/auth/me', { fullName: name }); setUser(r.data); setMsg({ ok: true, text: 'Profile updated' }); }
              catch (e) { setMsg({ ok: false, text: errorMessage(e) }); }
            }}>Save</Button>
          </Stack>
          <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>{user?.email}</Typography>
        </CardContent></Card>
        <TwoFactorCard />
        <FamilyDataCard />
        <Card><CardContent>
          <Typography variant="h6" gutterBottom>Appearance</Typography>
          <FormControlLabel control={<Switch checked={mode === 'dark'} onChange={toggle} />} label="Dark mode" />
        </CardContent></Card>
        <Card><CardContent>
          <Typography variant="h6" gutterBottom>Change password</Typography>
          <Stack component="form" spacing={2} noValidate onSubmit={handleSubmit(async (v) => {
            try {
              await api.post('/auth/change-password', { currentPassword: v.currentPassword, newPassword: v.newPassword });
              reset(); setMsg({ ok: true, text: 'Password changed. Other sessions have been signed out.' });
            } catch (e) { setMsg({ ok: false, text: errorMessage(e) }); }
          })}>
            <TextField type="password" label="Current password" {...register('currentPassword')} error={!!errors.currentPassword} helperText={errors.currentPassword?.message} />
            <TextField type="password" label="New password" {...register('newPassword')} error={!!errors.newPassword} helperText={errors.newPassword?.message} />
            <TextField type="password" label="Confirm new password" {...register('confirm')} error={!!errors.confirm} helperText={errors.confirm?.message} />
            <Button type="submit" variant="contained" disabled={isSubmitting} sx={{ alignSelf: 'flex-start' }}>Change password</Button>
          </Stack>
        </CardContent></Card>
      </Stack>
    </>
  );
}
