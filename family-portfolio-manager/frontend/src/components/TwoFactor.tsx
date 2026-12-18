import { Alert, Box, Button, Card, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, Link, Stack, Step, StepLabel,
  Stepper, Switch, TextField, Typography } from '@mui/material';
import ShieldIcon from '@mui/icons-material/VerifiedUserOutlined';
import { useState } from 'react';
import { api, errorMessage } from '../api/client';
import type { TwoFactorSetup, TwoFactorStatus } from '../api/types';
import { useAuth } from '../auth/AuthContext';
import { useApi } from '../utils/useApi';

/** Groups a Base32 key in fours so it is easy to type into a phone. */
function grouped(key: string) { return key.replace(/(.{4})/g, '$1 ').trim(); }

function downloadCodes(codes: string[]) {
  const text = `Family Wealth - recovery codes\nEach code works once if you lose your phone. Keep them somewhere safe.\n\n${codes.join('\n')}\n`;
  const url = URL.createObjectURL(new Blob([text], { type: 'text/plain' }));
  const a = document.createElement('a');
  a.href = url; a.download = 'family-wealth-recovery-codes.txt'; a.click();
  URL.revokeObjectURL(url);
}

/** Shows recovery codes once, with copy and save. */
export function RecoveryCodes({ codes }: { codes: string[] }) {
  const [copied, setCopied] = useState(false);
  return (
    <>
      <Alert severity="warning" sx={{ mb: 2 }}>
        Save these codes now. Each one lets you in once if you lose your phone. They will not be shown again.
      </Alert>
      <Box component="ul" aria-label="Recovery codes" sx={{ columns: 2, fontFamily: 'monospace', fontSize: 16, pl: 3, my: 0 }}>
        {codes.map((c) => <li key={c}>{c}</li>)}
      </Box>
      <Stack direction="row" spacing={1} sx={{ mt: 2 }}>
        <Button variant="outlined" onClick={() => downloadCodes(codes)}>Save as file</Button>
        <Button variant="outlined" onClick={async () => {
          try { await navigator.clipboard.writeText(codes.join('\n')); setCopied(true); } catch { /* clipboard blocked: the file works */ }
        }}>{copied ? 'Copied' : 'Copy'}</Button>
      </Stack>
    </>
  );
}

/** Password → key for the authenticator app → first code → recovery codes. */
export function TwoFactorSetupWizard({ onDone, onCancel }: { onDone: () => void; onCancel?: () => void }) {
  const [step, setStep] = useState(0);
  const [password, setPassword] = useState('');
  const [setup, setSetup] = useState<TwoFactorSetup | null>(null);
  const [code, setCode] = useState('');
  const [codes, setCodes] = useState<string[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const run = async (fn: () => Promise<void>) => {
    setBusy(true); setError(null);
    try { await fn(); } catch (e) { setError(errorMessage(e)); } finally { setBusy(false); }
  };

  return (
    <Box>
      <Stepper activeStep={step} alternativeLabel sx={{ mb: 3 }}>
        {['Confirm it is you', 'Add to your app', 'Save recovery codes'].map((l) => <Step key={l}><StepLabel>{l}</StepLabel></Step>)}
      </Stepper>
      {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
      {step === 0 && (
        <Stack spacing={2} component="form" onSubmit={(e) => { e.preventDefault(); void run(async () => {
          setSetup((await api.post<TwoFactorSetup>('/auth/2fa/setup', { password })).data); setStep(1);
        }); }}>
          <Typography>You will need an authenticator app on your phone, such as Google Authenticator or Microsoft Authenticator.</Typography>
          <TextField label="Your password" type="password" autoComplete="current-password" value={password} onChange={(e) => setPassword(e.target.value)} />
          <Stack direction="row" spacing={1} justifyContent="flex-end">
            {onCancel && <Button onClick={onCancel}>Cancel</Button>}
            <Button type="submit" variant="contained" disabled={!password || busy}>Continue</Button>
          </Stack>
        </Stack>
      )}
      {step === 1 && setup && (
        <Stack spacing={2} component="form" onSubmit={(e) => { e.preventDefault(); void run(async () => {
          setCodes((await api.post<{ codes: string[] }>('/auth/2fa/enable', { code })).data.codes); setStep(2);
        }); }}>
          <Typography>In your authenticator app choose <strong>Add account</strong>, then <strong>Enter a setup key</strong>:</Typography>
          <Box sx={{ p: 2, bgcolor: 'action.hover', borderRadius: 1 }}>
            <Typography variant="caption" color="text.secondary">Account</Typography>
            <Typography sx={{ mb: 1 }}>{setup.issuer} ({setup.account})</Typography>
            <Typography variant="caption" color="text.secondary">Key (time based)</Typography>
            <Typography aria-label="Setup key" sx={{ fontFamily: 'monospace', fontSize: 18, letterSpacing: 1, wordBreak: 'break-all' }}>{grouped(setup.secret)}</Typography>
          </Box>
          <Typography variant="body2" color="text.secondary">
            On this phone? <Link href={setup.otpauthUri}>Open in authenticator app</Link>.
          </Typography>
          <TextField label="6-digit code from the app" value={code} onChange={(e) => setCode(e.target.value.replace(/\D/g, '').slice(0, 6))}
                     inputProps={{ inputMode: 'numeric', autoComplete: 'one-time-code' }} />
          <Stack direction="row" spacing={1} justifyContent="flex-end">
            {onCancel && <Button onClick={onCancel}>Cancel</Button>}
            <Button type="submit" variant="contained" disabled={code.length !== 6 || busy}>Switch on</Button>
          </Stack>
        </Stack>
      )}
      {step === 2 && (
        <>
          <RecoveryCodes codes={codes} />
          <Stack direction="row" justifyContent="flex-end" sx={{ mt: 2 }}>
            <Button variant="contained" onClick={onDone}>I have saved them</Button>
          </Stack>
        </>
      )}
    </Box>
  );
}

/** Settings: two-step sign-in for me, and (administrators) whether the family requires it. */
export function TwoFactorCard() {
  const { isAdmin, reloadUser } = useAuth();
  const status = useApi(() => api.get<TwoFactorStatus>('/auth/2fa').then((r) => r.data), []);
  const rule = useApi(() => (isAdmin ? api.get<{ requireTwoFactor: boolean }>('/household/security').then((r) => r.data) : Promise.resolve(null)), [isAdmin]);
  const [dialog, setDialog] = useState<'setup' | 'off' | 'codes' | null>(null);
  const [error, setError] = useState<string | null>(null);
  const s = status.data;
  const done = () => { setDialog(null); status.reload(); rule.reload(); void reloadUser(); };

  return (
    <Card><CardContent>
      <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 1 }}>
        <ShieldIcon color="primary" />
        <Typography variant="h6" component="h2">Two-step sign-in</Typography>
        {s && <Chip size="small" color={s.enabled ? 'success' : 'default'} label={s.enabled ? 'On' : 'Off'} />}
      </Stack>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        After your password, the app also asks for a 6-digit code from an app on your phone. Someone who learns your password still cannot get in.
      </Typography>
      {error && <Alert severity="error" sx={{ mb: 2 }} onClose={() => setError(null)}>{error}</Alert>}
      {s && !s.available && <Alert severity="warning" sx={{ mb: 2 }}>{s.problem}</Alert>}
      {s && (s.enabled ? (
        <Stack spacing={1}>
          <Typography variant="body2">{s.recoveryCodesLeft} recovery code{s.recoveryCodesLeft === 1 ? '' : 's'} left.</Typography>
          {s.recoveryCodesLeft <= 3 && <Alert severity="warning">Few recovery codes left: make new ones.</Alert>}
          <Stack direction="row" spacing={1}>
            <Button variant="outlined" onClick={() => setDialog('codes')}>New recovery codes</Button>
            <Button color="error" onClick={() => setDialog('off')} disabled={s.requiredByFamily}>Switch off</Button>
          </Stack>
          {s.requiredByFamily && <Typography variant="caption" color="text.secondary">Your family requires it, so it stays on.</Typography>}
        </Stack>
      ) : (
        <Button variant="contained" onClick={() => setDialog('setup')} disabled={!s.available}>Set up two-step sign-in</Button>
      ))}
      {isAdmin && rule.data && (
        <Box sx={{ mt: 2, pt: 2, borderTop: 1, borderColor: 'divider' }}>
          <FormControlLabel control={<Switch checked={rule.data.requireTwoFactor} onChange={async (e) => {
            setError(null);
            try { await api.put('/household/security', { requireTwoFactor: e.target.checked }); rule.reload(); } catch (err) { setError(errorMessage(err)); }
          }} />} label="Require two-step sign-in for everyone in the family" />
          <Typography variant="caption" display="block" color="text.secondary">
            People without it are asked to set it up before they can see anything. Switch it on for yourself first.
          </Typography>
        </Box>
      )}
      <Dialog open={dialog === 'setup'} onClose={() => setDialog(null)} fullWidth maxWidth="sm">
        <DialogTitle>Set up two-step sign-in</DialogTitle>
        <DialogContent><TwoFactorSetupWizard onDone={done} onCancel={() => setDialog(null)} /></DialogContent>
      </Dialog>
      {(dialog === 'off' || dialog === 'codes') && <PasswordAndCode mode={dialog} onClose={() => setDialog(null)} onDone={done} />}
    </CardContent></Card>
  );
}

function PasswordAndCode({ mode, onClose, onDone }: { mode: 'off' | 'codes'; onClose: () => void; onDone: () => void }) {
  const [password, setPassword] = useState('');
  const [code, setCode] = useState('');
  const [codes, setCodes] = useState<string[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const submit = async () => {
    setBusy(true); setError(null);
    try {
      if (mode === 'off') { await api.post('/auth/2fa/disable', { password, code }); onDone(); }
      else setCodes((await api.post<{ codes: string[] }>('/auth/2fa/recovery-codes', { password, code })).data.codes);
    } catch (e) { setError(errorMessage(e)); } finally { setBusy(false); }
  };
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xs">
      <DialogTitle>{mode === 'off' ? 'Switch off two-step sign-in?' : 'New recovery codes'}</DialogTitle>
      <DialogContent>
        {codes ? <RecoveryCodes codes={codes} /> : (
          <Stack spacing={2} sx={{ mt: 1 }}>
            {error && <Alert severity="error">{error}</Alert>}
            {mode === 'codes' && <Typography variant="body2">Your old recovery codes stop working.</Typography>}
            <TextField label="Your password" type="password" autoComplete="current-password" value={password} onChange={(e) => setPassword(e.target.value)} />
            <TextField label={mode === 'off' ? 'Code from the app (or a recovery code)' : 'Code from the app'} value={code} onChange={(e) => setCode(e.target.value.trim())} />
          </Stack>
        )}
      </DialogContent>
      <DialogActions>
        {codes ? <Button variant="contained" onClick={onDone}>I have saved them</Button> : <>
          <Button onClick={onClose}>Cancel</Button>
          <Button variant="contained" color={mode === 'off' ? 'error' : 'primary'} disabled={!password || !code || busy} onClick={submit}>
            {mode === 'off' ? 'Switch off' : 'Make new codes'}
          </Button>
        </>}
      </DialogActions>
    </Dialog>
  );
}

/** Full page shown instead of the app while the family requires two-step sign-in and this user has not set it up. */
export function TwoFactorGate() {
  const { user, reloadUser, logout } = useAuth();
  return (
    <Box sx={{ minHeight: '100vh', display: 'grid', placeItems: 'center', p: 2, bgcolor: 'background.default' }}>
      <Card sx={{ width: '100%', maxWidth: 560 }}><CardContent>
        <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 1 }}>
          <ShieldIcon color="primary" />
          <Typography variant="h5" component="h1">Set up two-step sign-in</Typography>
        </Stack>
        <Typography color="text.secondary" sx={{ mb: 3 }}>
          Your family has asked everyone to use two-step sign-in to keep its information safe. It takes about a minute, {user?.fullName}.
        </Typography>
        <TwoFactorSetupWizard onDone={() => { void reloadUser(); }} />
        <Button sx={{ mt: 2 }} onClick={() => logout()}>Sign out</Button>
      </CardContent></Card>
    </Box>
  );
}
