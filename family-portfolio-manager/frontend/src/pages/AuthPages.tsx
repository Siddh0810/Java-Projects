import { Alert, Box, Button, Card, CardContent, Link, Stack, TextField, Typography } from '@mui/material';
import { zodResolver } from '@hookform/resolvers/zod';
import { useEffect, useState } from 'react';
import { useForm } from 'react-hook-form';
import { Link as RouterLink, Navigate, useLocation, useNavigate, useSearchParams } from 'react-router-dom';
import { z } from 'zod';
import { api, errorMessage } from '../api/client';
import { useAuth } from '../auth/AuthContext';

export const passwordSchema = z.string()
  .min(10, 'At least 10 characters').max(128)
  .regex(/[a-z]/, 'Include a lower-case letter').regex(/[A-Z]/, 'Include an upper-case letter').regex(/\d/, 'Include a digit');

function Shell({ title, children }: { title: string; children: React.ReactNode }) {
  return (
    <Box sx={{ minHeight: '100vh', display: 'grid', placeItems: 'center', p: 2, bgcolor: 'background.default' }}>
      <Card sx={{ width: '100%', maxWidth: 420 }}>
        <CardContent sx={{ p: 4 }}>
          <Typography variant="overline" color="primary" sx={{ fontWeight: 800 }}>Family Wealth Manager</Typography>
          <Typography variant="h5" component="h1" sx={{ mb: 3 }}>{title}</Typography>
          {children}
        </CardContent>
      </Card>
    </Box>
  );
}

const loginSchema = z.object({ email: z.string().email('Enter a valid email'), password: z.string().min(1, 'Required') });

export function LoginPage() {
  const { user, login } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const [error, setError] = useState<string | null>(null);
  const { register, handleSubmit, formState: { errors, isSubmitting } } = useForm<z.infer<typeof loginSchema>>({ resolver: zodResolver(loginSchema) });
  if (user) return <Navigate to="/" replace />;
  const from = (location.state as { from?: { pathname: string } })?.from?.pathname ?? '/';
  return (
    <Shell title="Sign in">
      {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
      <Stack component="form" spacing={2} noValidate onSubmit={handleSubmit(async (v) => {
        setError(null);
        try { await login(v.email, v.password); navigate(from, { replace: true }); } catch (e) { setError(errorMessage(e)); }
      })}>
        <TextField label="Email" type="email" autoComplete="email" {...register('email')} error={!!errors.email} helperText={errors.email?.message} />
        <TextField label="Password" type="password" autoComplete="current-password" {...register('password')} error={!!errors.password} helperText={errors.password?.message} />
        <Button type="submit" variant="contained" size="large" disabled={isSubmitting}>Sign in</Button>
        <Stack direction="row" justifyContent="space-between">
          <Link component={RouterLink} to="/forgot-password">Forgot password?</Link>
          <Link component={RouterLink} to="/register">Create account</Link>
        </Stack>
      </Stack>
    </Shell>
  );
}

const registerSchema = z.object({
  fullName: z.string().min(1, 'Required').max(150), email: z.string().email('Enter a valid email'),
  password: passwordSchema, confirm: z.string(),
}).refine((v) => v.password === v.confirm, { path: ['confirm'], message: 'Passwords do not match' });

export function RegisterPage() {
  const navigate = useNavigate();
  const [status, setStatus] = useState<{ registrationOpen: boolean; bootstrapRequired: boolean } | null>(null);
  const [error, setError] = useState<string | null>(null);
  const { register, handleSubmit, formState: { errors, isSubmitting } } = useForm<z.infer<typeof registerSchema>>({ resolver: zodResolver(registerSchema) });
  useEffect(() => { api.get('/auth/registration-status').then((r) => setStatus(r.data)).catch(() => setStatus(null)); }, []);
  return (
    <Shell title="Create account">
      {status?.bootstrapRequired && <Alert severity="info" sx={{ mb: 2 }}>This is the first account, so it will become the family administrator.</Alert>}
      {status && !status.registrationOpen && <Alert severity="warning" sx={{ mb: 2 }}>Self-registration is disabled. Ask your family administrator for an account.</Alert>}
      {status?.registrationOpen && !status.bootstrapRequired && <Alert severity="info" sx={{ mb: 2 }}>New accounts see no financial data until an administrator grants access.</Alert>}
      {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
      <Stack component="form" spacing={2} noValidate onSubmit={handleSubmit(async ({ confirm: _c, ...v }) => {
        setError(null);
        try { await api.post('/auth/register', v); navigate('/login'); } catch (e) { setError(errorMessage(e)); }
      })}>
        <TextField label="Full name" {...register('fullName')} error={!!errors.fullName} helperText={errors.fullName?.message} />
        <TextField label="Email" type="email" autoComplete="email" {...register('email')} error={!!errors.email} helperText={errors.email?.message} />
        <TextField label="Password" type="password" autoComplete="new-password" {...register('password')} error={!!errors.password}
                   helperText={errors.password?.message ?? '10+ characters with upper-case, lower-case and a digit'} />
        <TextField label="Confirm password" type="password" autoComplete="new-password" {...register('confirm')} error={!!errors.confirm} helperText={errors.confirm?.message} />
        <Button type="submit" variant="contained" size="large" disabled={isSubmitting || status?.registrationOpen === false}>Create account</Button>
        <Link component={RouterLink} to="/login">Already have an account? Sign in</Link>
      </Stack>
    </Shell>
  );
}

export function ForgotPasswordPage() {
  const [done, setDone] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const { register, handleSubmit, formState: { errors, isSubmitting } } = useForm<{ email: string }>({ resolver: zodResolver(z.object({ email: z.string().email('Enter a valid email') })) });
  return (
    <Shell title="Reset password">
      {done ? <Alert severity="success">{done}</Alert> : (
        <Stack component="form" spacing={2} noValidate onSubmit={handleSubmit(async (v) => {
          try { const r = await api.post('/auth/forgot-password', v); setDone(r.data.message); } catch (e) { setError(errorMessage(e)); }
        })}>
          {error && <Alert severity="error">{error}</Alert>}
          <TextField label="Email" type="email" {...register('email')} error={!!errors.email} helperText={errors.email?.message} />
          <Button type="submit" variant="contained" disabled={isSubmitting}>Send reset link</Button>
        </Stack>
      )}
      <Link component={RouterLink} to="/login" sx={{ display: 'block', mt: 2 }}>Back to sign in</Link>
    </Shell>
  );
}

const resetSchema = z.object({ newPassword: passwordSchema, confirm: z.string() })
  .refine((v) => v.newPassword === v.confirm, { path: ['confirm'], message: 'Passwords do not match' });

export function ResetPasswordPage() {
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const [error, setError] = useState<string | null>(null);
  const token = params.get('token') ?? '';
  const { register, handleSubmit, formState: { errors, isSubmitting } } = useForm<z.infer<typeof resetSchema>>({ resolver: zodResolver(resetSchema) });
  return (
    <Shell title="Choose a new password">
      {!token && <Alert severity="error">This reset link is incomplete.</Alert>}
      {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
      <Stack component="form" spacing={2} noValidate onSubmit={handleSubmit(async (v) => {
        try { await api.post('/auth/reset-password', { token, newPassword: v.newPassword }); navigate('/login'); } catch (e) { setError(errorMessage(e)); }
      })}>
        <TextField label="New password" type="password" {...register('newPassword')} error={!!errors.newPassword} helperText={errors.newPassword?.message} />
        <TextField label="Confirm password" type="password" {...register('confirm')} error={!!errors.confirm} helperText={errors.confirm?.message} />
        <Button type="submit" variant="contained" disabled={!token || isSubmitting}>Update password</Button>
      </Stack>
    </Shell>
  );
}
