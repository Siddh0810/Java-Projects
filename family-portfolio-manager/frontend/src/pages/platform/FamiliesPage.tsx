import { Alert, Box, Button, Card, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, MenuItem, Stack, Switch,
  Table, TableBody, TableCell, TableContainer, TableHead, TableRow, TextField, Typography } from '@mui/material';
import AddLinkIcon from '@mui/icons-material/AddLink';
import { useState } from 'react';
import { api, errorMessage } from '../../api/client';
import type { CreatedInvite, HouseholdSummary, Invite, SignupSetting } from '../../api/types';
import { PageHeader } from '../../components/PageHeader';
import { ErrorState, Loading } from '../../components/States';
import { formatDate } from '../../utils/format';
import { useApi } from '../../utils/useApi';

const STATUS_COLOR = { OPEN: 'success', USED: 'default', REVOKED: 'default', EXPIRED: 'warning' } as const;

/** Families on this installation, invite links and the sign-up setting. Shows no family's finances. */
export default function FamiliesPage() {
  const families = useApi(() => api.get<HouseholdSummary[]>('/platform/households').then((r) => r.data), []);
  const invites = useApi(() => api.get<Invite[]>('/platform/invites').then((r) => r.data), []);
  const signup = useApi(() => api.get<SignupSetting>('/platform/signup').then((r) => r.data), []);
  const [creating, setCreating] = useState(false);
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);

  const setMode = async (open: boolean) => {
    try { await api.put('/platform/signup', { mode: open ? 'OPEN' : 'INVITE_ONLY' }); signup.reload(); }
    catch (e) { setMsg({ ok: false, text: errorMessage(e) }); }
  };
  const revoke = async (i: Invite) => {
    try { await api.delete(`/platform/invites/${i.id}`); invites.reload(); setMsg({ ok: true, text: 'Invite withdrawn' }); }
    catch (e) { setMsg({ ok: false, text: errorMessage(e) }); }
  };

  return (
    <>
      <PageHeader title="Families & Invites" subtitle="Who uses this app. Each family's finances stay private, including from you."
                  actions={<Button variant="contained" startIcon={<AddLinkIcon />} onClick={() => setCreating(true)}>Create invite link</Button>} />
      {msg && <Alert severity={msg.ok ? 'success' : 'error'} sx={{ mb: 2 }} onClose={() => setMsg(null)}>{msg.text}</Alert>}
      <Stack spacing={3}>
        <Card><CardContent>
          <Typography variant="h6" gutterBottom>Sign-up</Typography>
          {signup.loading ? <Loading /> : signup.error ? <ErrorState message={signup.error} onRetry={signup.reload} /> : (
            <>
              <FormControlLabel control={<Switch checked={signup.data?.mode === 'OPEN'} onChange={(e) => setMode(e.target.checked)} />}
                                label={signup.data?.mode === 'OPEN' ? 'Open: anyone who can reach the app can create a family space' : 'Invite only: new families need an invite link'} />
              {signup.data?.mode === 'OPEN' && <Alert severity="warning" sx={{ mt: 1 }}>Anyone with the address can sign up. Keep this off unless you mean it.</Alert>}
              {signup.data?.fromEnvironment && <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>Using the default from REGISTRATION_MODE until you change it here.</Typography>}
            </>
          )}
        </CardContent></Card>

        <Card>
          <CardContent sx={{ pb: 0 }}><Typography variant="h6">Families</Typography></CardContent>
          {families.loading ? <Loading /> : families.error ? <ErrorState message={families.error} onRetry={families.reload} /> : (
            <TableContainer><Table size="small">
              <TableHead><TableRow><TableCell>Family</TableCell><TableCell align="right">Members</TableCell><TableCell align="right">Users</TableCell>
                <TableCell>Created</TableCell><TableCell>Last sign-in</TableCell></TableRow></TableHead>
              <TableBody>{families.data?.map((f) => (
                <TableRow key={f.id}><TableCell>{f.name}</TableCell><TableCell align="right">{f.members}</TableCell><TableCell align="right">{f.users}</TableCell>
                  <TableCell>{formatDate(f.createdAt.slice(0, 10))}</TableCell><TableCell>{f.lastSignIn ? formatDate(f.lastSignIn.slice(0, 10)) : '—'}</TableCell></TableRow>))}
              </TableBody>
            </Table></TableContainer>
          )}
        </Card>

        <Card>
          <CardContent sx={{ pb: 0 }}><Typography variant="h6">Invite links</Typography>
            <Typography variant="body2" color="text.secondary">Each link creates one new family space and then stops working.</Typography></CardContent>
          {invites.loading ? <Loading /> : invites.error ? <ErrorState message={invites.error} onRetry={invites.reload} /> : invites.data?.length === 0
            ? <CardContent><Typography color="text.secondary">No invites yet.</Typography></CardContent> : (
            <TableContainer><Table size="small">
              <TableHead><TableRow><TableCell>Note</TableCell><TableCell>Status</TableCell><TableCell>Created</TableCell><TableCell>Expires</TableCell><TableCell /></TableRow></TableHead>
              <TableBody>{invites.data?.map((i) => (
                <TableRow key={i.id}>
                  <TableCell>{i.note ?? '—'}</TableCell>
                  <TableCell><Chip size="small" variant="outlined" color={STATUS_COLOR[i.status]} label={i.status.toLowerCase()} /></TableCell>
                  <TableCell>{formatDate(i.createdAt.slice(0, 10))}</TableCell><TableCell>{formatDate(i.expiresAt.slice(0, 10))}</TableCell>
                  <TableCell align="right">{i.status === 'OPEN' && <Button size="small" color="error" onClick={() => revoke(i)}>Withdraw</Button>}</TableCell>
                </TableRow>))}
              </TableBody>
            </Table></TableContainer>
          )}
        </Card>
      </Stack>
      {creating && <InviteDialog onClose={() => { setCreating(false); invites.reload(); }} />}
    </>
  );
}

function InviteDialog({ onClose }: { onClose: () => void }) {
  const [note, setNote] = useState('');
  const [days, setDays] = useState(7);
  const [created, setCreated] = useState<CreatedInvite | null>(null);
  const [copied, setCopied] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const create = async () => {
    setError(null);
    try { setCreated((await api.post<CreatedInvite>('/platform/invites', { note: note || undefined, validDays: days })).data); }
    catch (e) { setError(errorMessage(e)); }
  };
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{created ? 'Invite link ready' : 'Create invite link'}</DialogTitle>
      <DialogContent>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        {created ? (
          <Stack spacing={2} sx={{ mt: 1 }}>
            <Alert severity="info">Send this link privately (for example by WhatsApp to the person). It is shown only now; if you lose it, withdraw it and create another.</Alert>
            <TextField label="Invite link" value={created.link} InputProps={{ readOnly: true }} fullWidth onFocus={(e) => e.target.select()} />
            <Box><Button variant="outlined" onClick={async () => {
              try { await navigator.clipboard.writeText(created.link); setCopied(true); } catch { setCopied(false); }
            }}>{copied ? 'Copied' : 'Copy link'}</Button></Box>
          </Stack>
        ) : (
          <Stack spacing={2} sx={{ mt: 1 }}>
            <TextField label="Note (who is it for?)" value={note} onChange={(e) => setNote(e.target.value)} inputProps={{ maxLength: 200 }} />
            <TextField select label="Valid for" value={days} onChange={(e) => setDays(Number(e.target.value))}>
              {[1, 3, 7, 14, 30].map((d) => <MenuItem key={d} value={d}>{d} day{d > 1 ? 's' : ''}</MenuItem>)}
            </TextField>
          </Stack>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>{created ? 'Done' : 'Cancel'}</Button>
        {!created && <Button variant="contained" onClick={create}>Create link</Button>}
      </DialogActions>
    </Dialog>
  );
}
