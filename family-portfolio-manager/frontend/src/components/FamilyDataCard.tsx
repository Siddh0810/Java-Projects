import { Alert, Button, Card, CardContent, Dialog, DialogActions, DialogContent, DialogTitle, Stack, TextField, Typography } from '@mui/material';
import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { api, download, errorMessage } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { isoDate } from '../utils/format';

/** The family's own space: its name, a full download of its data, and deleting it for good (family administrator). */
export function FamilyDataCard() {
  const { household, isAdmin, reloadHousehold } = useAuth();
  const [name, setName] = useState(household?.name ?? '');
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const [busy, setBusy] = useState(false);
  const [deleting, setDeleting] = useState(false);
  useEffect(() => { setName(household?.name ?? ''); }, [household?.name]);
  if (!household) return null;
  return (
    <Card><CardContent>
      <Typography variant="h6" gutterBottom>Your family</Typography>
      {msg && <Alert severity={msg.ok ? 'success' : 'error'} sx={{ mb: 2 }} onClose={() => setMsg(null)}>{msg.text}</Alert>}
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        {household.members} family member{household.members === 1 ? '' : 's'} · {household.users} user{household.users === 1 ? '' : 's'}.
        Other families using this app cannot see any of your data.
      </Typography>
      {isAdmin ? (
        <Stack spacing={2}>
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <TextField fullWidth label="Family name" value={name} onChange={(e) => setName(e.target.value)} inputProps={{ maxLength: 100 }} />
            <Button variant="outlined" disabled={!name.trim() || name.trim() === household.name} onClick={async () => {
              try { await api.put('/household', { name: name.trim() }); reloadHousehold(); setMsg({ ok: true, text: 'Family name saved' }); }
              catch (e) { setMsg({ ok: false, text: errorMessage(e) }); }
            }}>Save</Button>
          </Stack>
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1}>
            <Button variant="outlined" disabled={busy} onClick={async () => {
              setBusy(true);
              try { await download('/household/export', {}, `family-data-${isoDate()}.zip`); }
              catch (e) { setMsg({ ok: false, text: errorMessage(e) }); } finally { setBusy(false); }
            }}>{busy ? 'Preparing…' : 'Download all family data'}</Button>
            <Button color="error" onClick={() => setDeleting(true)}>Delete family space…</Button>
          </Stack>
          <Typography variant="body2" color="text.secondary">The download is a ZIP with one spreadsheet (CSV) per kind of record and your stored documents.</Typography>
        </Stack>
      ) : (
        <Typography>{household.name}</Typography>
      )}
      {deleting && <DeleteFamilyDialog familyName={household.name} onClose={() => setDeleting(false)} />}
    </CardContent></Card>
  );
}

function DeleteFamilyDialog({ familyName, onClose }: { familyName: string; onClose: () => void }) {
  const { logout } = useAuth();
  const navigate = useNavigate();
  const [confirmName, setConfirmName] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const matches = confirmName.trim().toLowerCase() === familyName.trim().toLowerCase();
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Delete “{familyName}” permanently?</DialogTitle>
      <DialogContent>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        <Alert severity="error" sx={{ mb: 2 }}>
          This removes every family member, account, transaction, holding, SIP, net worth entry, watchlist, document and user of this family.
          It cannot be undone. Download your data first if you may need it.
        </Alert>
        <Stack spacing={2}>
          <TextField label={`Type the family name (${familyName}) to confirm`} value={confirmName} onChange={(e) => setConfirmName(e.target.value)} />
          <TextField label="Your password" type="password" autoComplete="current-password" value={password} onChange={(e) => setPassword(e.target.value)} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button color="error" variant="contained" disabled={!matches || !password || busy} onClick={async () => {
          setBusy(true);
          setError(null);
          try {
            await api.post('/household/delete', { confirmName, password });
            await logout().catch(() => undefined);
            navigate('/login', { replace: true });
          } catch (e) { setError(errorMessage(e)); setBusy(false); }
        }}>Delete everything</Button>
      </DialogActions>
    </Dialog>
  );
}
