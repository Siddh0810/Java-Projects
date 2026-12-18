import { Alert, Box, Button, Card, CardContent, Checkbox, FormControlLabel, FormHelperText, Link, Stack, TextField, Typography } from '@mui/material';
import { zodResolver } from '@hookform/resolvers/zod';
import { useEffect, useState } from 'react';
import { useForm } from 'react-hook-form';
import { Link as RouterLink, Navigate, useLocation, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { z } from 'zod';
import { api, errorMessage } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import type { RegistrationStatus } from '../api/types';
import { clearSignOutReason, peekSignOutReason } from '../auth/session';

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

const loginSchema = z.object({ email: z.string().trim().email('Enter a valid email'), password: z.string().min(1, 'Required') });

export function LoginPage() {
  const { user, login, verifyCode } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const [error, setError] = useState<string | null>(null);
  const [challenge, setChallenge] = useState<string | null>(null);
  const [code, setCode] = useState('');
  const [useRecovery, setUseRecovery] = useState(false);
  const [checking, setChecking] = useState(false);
  const [signedOut] = useState(peekSignOutReason);
  useEffect(() => { clearSignOutReason(); }, []);   // shown once: a later visit to this page starts clean
  const { register, handleSubmit, formState: { errors, isSubmitting } } = useForm<z.infer<typeof loginSchema>>({ resolver: zodResolver(loginSchema) });
  if (user) return <Navigate to="/" replace />;
  const from = (location.state as { from?: { pathname: string } })?.from?.pathname ?? '/';
  if (challenge) return (
    <Shell title="Enter your code">
      {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
      <Stack component="form" spacing={2} noValidate onSubmit={async (e) => {
        e.preventDefault();
        setError(null); setChecking(true);
        try { await verifyCode(challenge, code); navigate(from, { replace: true }); }
        catch (err) {
          const expired = (err as { response?: { data?: { code?: string } } })?.response?.data?.code === 'TWO_FACTOR_EXPIRED';
          if (expired) { setChallenge(null); setCode(''); }
          setError(errorMessage(err));
        } finally { setChecking(false); }
      }}>
        <Typography color="text.secondary">
          {useRecovery ? 'Enter one of your recovery codes. Each one works once.' : 'Open your authenticator app and enter the 6-digit code for Family Wealth.'}
        </Typography>
        <TextField autoFocus label={useRecovery ? 'Recovery code' : '6-digit code'} value={code}
                   onChange={(e) => setCode(useRecovery ? e.target.value.toUpperCase() : e.target.value.replace(/\D/g, '').slice(0, 6))}
                   inputProps={{ inputMode: useRecovery ? 'text' : 'numeric', autoComplete: 'one-time-code' }} />
        <Button type="submit" variant="contained" size="large" disabled={checking || (useRecovery ? code.length < 12 : code.length !== 6)}>Verify</Button>
        <Stack direction="row" justifyContent="space-between">
          <Link component="button" type="button" onClick={() => { setUseRecovery(!useRecovery); setCode(''); setError(null); }}>
            {useRecovery ? 'Use the app code instead' : 'Lost your phone? Use a recovery code'}
          </Link>
          <Link component="button" type="button" onClick={() => { setChallenge(null); setCode(''); setError(null); }}>Start again</Link>
        </Stack>
      </Stack>
    </Shell>
  );
  return (
    <Shell title="Sign in">
      {signedOut === 'idle' && <Alert severity="info" sx={{ mb: 2 }}>You were signed out after a period of inactivity, to keep your family's data safe.</Alert>}
      {signedOut === 'expired' && <Alert severity="info" sx={{ mb: 2 }}>Your sign-in has expired. Please sign in again.</Alert>}
      {(location.state as { registered?: boolean })?.registered && <Alert severity="success" sx={{ mb: 2 }}>Your family space is ready. Sign in to start.</Alert>}
      {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
      <Stack component="form" spacing={2} noValidate onSubmit={handleSubmit(async (v) => {
        setError(null);
        try {
          const r = await login(v.email, v.password);
          if (r.challenge) { setChallenge(r.challenge); setCode(''); setUseRecovery(false); } else navigate(from, { replace: true });
        } catch (e) { setError(errorMessage(e)); }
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
  householdName: z.string().max(100).optional(),
  fullName: z.string().min(1, 'Required').max(150), email: z.string().trim().email('Enter a valid email'),
  password: passwordSchema, confirm: z.string(),
  acceptTerms: z.boolean().refine((v) => v, 'Please accept the terms and privacy notice'),
}).refine((v) => v.password === v.confirm, { path: ['confirm'], message: 'Passwords do not match' });

/** Creates a new family space with this person as its administrator. */
function SignUpForm({ inviteToken, disabled }: { inviteToken?: string; disabled?: boolean }) {
  const navigate = useNavigate();
  const [error, setError] = useState<string | null>(null);
  const { register, handleSubmit, formState: { errors, isSubmitting } } = useForm<z.infer<typeof registerSchema>>({
    resolver: zodResolver(registerSchema), defaultValues: { acceptTerms: false },
  });
  return (
    <>
      {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
      <Stack component="form" spacing={2} noValidate onSubmit={handleSubmit(async ({ confirm: _c, ...v }) => {
        setError(null);
        try {
          await api.post('/auth/register', { ...v, householdName: v.householdName?.trim() || undefined, inviteToken });
          navigate('/login', { state: { registered: true } });
        } catch (e) { setError(errorMessage(e)); }
      })}>
        <TextField label="Family name" placeholder="e.g. Sharma family" {...register('householdName')}
                   helperText="Shown at the top of the app. You can change it later." />
        <TextField label="Your name" {...register('fullName')} error={!!errors.fullName} helperText={errors.fullName?.message} />
        <TextField label="Email" type="email" autoComplete="email" {...register('email')} error={!!errors.email} helperText={errors.email?.message} />
        <TextField label="Password" type="password" autoComplete="new-password" {...register('password')} error={!!errors.password}
                   helperText={errors.password?.message ?? '10+ characters with upper-case, lower-case and a digit'} />
        <TextField label="Confirm password" type="password" autoComplete="new-password" {...register('confirm')} error={!!errors.confirm} helperText={errors.confirm?.message} />
        <Box>
          <FormControlLabel control={<Checkbox {...register('acceptTerms')} />}
                            label={<>I accept the <Link component={RouterLink} to="/terms" target="_blank" rel="noopener">terms and privacy notice</Link></>} />
          {errors.acceptTerms && <FormHelperText error>{errors.acceptTerms.message}</FormHelperText>}
        </Box>
        <Button type="submit" variant="contained" size="large" disabled={isSubmitting || disabled}>Create family space</Button>
        <Link component={RouterLink} to="/login">Already have an account? Sign in</Link>
      </Stack>
    </>
  );
}

export function RegisterPage() {
  const [status, setStatus] = useState<RegistrationStatus | null>(null);
  useEffect(() => { api.get<RegistrationStatus>('/auth/registration-status').then((r) => setStatus(r.data)).catch(() => setStatus(null)); }, []);
  const closed = status !== null && !status.registrationOpen;
  return (
    <Shell title="Create your family space">
      {status?.bootstrapRequired && <Alert severity="info" sx={{ mb: 2 }}>This is the first account. You will manage your family and also run this app (prices, invites, server checks).</Alert>}
      {closed && <Alert severity="warning" sx={{ mb: 2 }}>Sign-up needs an invite link. Ask the person who runs this app for one. If your family already uses the app, ask your family administrator to add you.</Alert>}
      {status?.registrationOpen && !status.bootstrapRequired && <Alert severity="info" sx={{ mb: 2 }}>You will get a private space for your family. Nobody from other families can see it.</Alert>}
      <SignUpForm disabled={closed} />
    </Shell>
  );
}

/** The page an invite link opens: /join/<token>. */
export function JoinPage() {
  const { token = '' } = useParams();
  const [check, setCheck] = useState<{ valid: boolean; expiresAt?: string } | null>(null);
  useEffect(() => {
    api.post('/auth/invite-check', { token }).then((r) => setCheck(r.data)).catch(() => setCheck({ valid: false }));
  }, [token]);
  return (
    <Shell title="Create your family space">
      {check === null ? <Typography color="text.secondary">Checking your invite…</Typography> : check.valid ? (
        <>
          <Alert severity="success" sx={{ mb: 2 }}>
            You have been invited to use Family Wealth Manager. Your family gets its own private space.
            {check.expiresAt && ` The invite is valid until ${new Date(check.expiresAt).toLocaleDateString()}.`}
          </Alert>
          <SignUpForm inviteToken={token} />
        </>
      ) : (
        <>
          <Alert severity="error" sx={{ mb: 2 }}>This invite link is not valid any more: it was used, has expired or was withdrawn. Ask for a new one.</Alert>
          <Link component={RouterLink} to="/login">Go to sign in</Link>
        </>
      )}
    </Shell>
  );
}

export function ForgotPasswordPage() {
  const [done, setDone] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const { register, handleSubmit, formState: { errors, isSubmitting } } = useForm<{ email: string }>({ resolver: zodResolver(z.object({ email: z.string().trim().email('Enter a valid email') })) });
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
