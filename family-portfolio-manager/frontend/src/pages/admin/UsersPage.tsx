import { Alert, Button, Card, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, FormGroup, MenuItem,
  Stack, Switch, Table, TableBody, TableCell, TableContainer, TableHead, TableRow, TextField, Typography } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import { useEffect, useState } from 'react';
import { api, errorMessage } from '../../api/client';
import type { FamilyMember, MemberPermission, Role, UserView } from '../../api/types';
import { useAuth } from '../../auth/AuthContext';
import { PageHeader } from '../../components/PageHeader';
import { ErrorState, Loading } from '../../components/States';
import { ConfirmDialog } from '../../components/ConfirmDialog';
import { humanize } from '../../utils/format';
import { useApi } from '../../utils/useApi';
import { passwordSchema } from '../AuthPages';

const ROLES: Role[] = ['ADMIN', 'FAMILY_MEMBER', 'READ_ONLY'];

export default function UsersPage() {
  const users = useApi(() => api.get<UserView[]>('/admin/users').then((r) => r.data), []);
  const members = useApi(() => api.get<FamilyMember[]>('/family-members').then((r) => r.data), []);
  const [editing, setEditing] = useState<UserView | 'new' | null>(null);
  const [resetting, setResetting] = useState<UserView | null>(null);
  const [notice, setNotice] = useState<{ ok: boolean; text: string } | null>(null);
  const { isPlatformAdmin, user: me } = useAuth();
  const memberName = (id?: number) => members.data?.find((m) => m.id === id)?.fullName;

  return (
    <>
      <PageHeader title="Users & Access" subtitle="Roles and family-member-level permissions"
                  actions={<Button variant="contained" startIcon={<AddIcon />} onClick={() => setEditing('new')}>Create user</Button>} />
      <Alert severity="info" sx={{ mb: 2 }}>
        Admins see and edit everything in this family. Family members and read-only users see only the members granted below (plus their own linked profile).
        Other families using this app never see your family's data.
        Only users with edit permission on a member can record that member's transactions.
      </Alert>
      {notice && <Alert severity={notice.ok ? 'success' : 'error'} sx={{ mb: 2 }} onClose={() => setNotice(null)}>{notice.text}</Alert>}
      <Card>
        {users.loading ? <Loading /> : users.error ? <ErrorState message={users.error} onRetry={users.reload} /> : (
          <TableContainer><Table size="small">
            <TableHead><TableRow><TableCell>Name</TableCell><TableCell>Email</TableCell><TableCell>Roles</TableCell><TableCell>Linked member</TableCell><TableCell>Two-step</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>{users.data?.map((u) => (
              <TableRow key={u.id} hover>
                <TableCell>{u.fullName}</TableCell><TableCell>{u.email}</TableCell>
                <TableCell>{u.roles.map((r) => <Chip key={r} size="small" sx={{ mr: 0.5 }} label={humanize(r)} />)}</TableCell>
                <TableCell>{memberName(u.linkedMemberId) ?? '—'}</TableCell>
                <TableCell>
                  {u.twoFactorEnabled ? <Chip size="small" color="success" label="On" /> : <Chip size="small" variant="outlined" label="Off" />}
                  {u.twoFactorEnabled && u.id !== me?.id && (
                    <Button size="small" sx={{ ml: 1 }} onClick={() => setResetting(u)}>Reset</Button>
                  )}
                </TableCell>
                <TableCell>{u.enabled ? <Chip size="small" color="success" variant="outlined" label="Active" /> : <Chip size="small" label="Disabled" />}</TableCell>
                <TableCell align="right">
                  {u.roles.includes('PLATFORM_ADMIN') && !isPlatformAdmin
                    ? <Typography variant="body2" color="text.secondary">Runs the app</Typography>
                    : <Button size="small" onClick={() => setEditing(u)}>Manage</Button>}
                </TableCell>
              </TableRow>))}
            </TableBody>
          </Table></TableContainer>
        )}
        <ConfirmDialog open={!!resetting} title="Reset two-step sign-in?" danger confirmLabel="Reset"
                       message={resetting ? `For a lost phone: ${resetting.fullName} is signed out everywhere and sets up two-step sign-in again (or signs in with just the password, if the family does not require it).` : ''}
                       onCancel={() => setResetting(null)}
                       onConfirm={async () => {
                         try { await api.post(`/admin/users/${resetting!.id}/two-factor/reset`); setNotice({ ok: true, text: `Two-step sign-in reset for ${resetting!.fullName}.` }); }
                         catch (e) { setNotice({ ok: false, text: errorMessage(e) }); }
                         setResetting(null); users.reload();
                       }} />
      </Card>
      {editing && members.data && <UserDialog user={editing === 'new' ? null : editing} members={members.data}
                                              onClose={() => setEditing(null)} onSaved={() => { setEditing(null); users.reload(); }} />}
    </>
  );
}

function UserDialog({ user, members, onClose, onSaved }: { user: UserView | null; members: FamilyMember[]; onClose: () => void; onSaved: () => void }) {
  const { user: me } = useAuth();
  const [email, setEmail] = useState('');
  const [fullName, setFullName] = useState('');
  const [password, setPassword] = useState('');
  const [roles, setRoles] = useState<Role[]>(user?.roles ?? ['FAMILY_MEMBER']);
  const [enabled, setEnabled] = useState(user?.enabled ?? true);
  const [linked, setLinked] = useState<number | ''>(user?.linkedMemberId ?? '');
  const [perms, setPerms] = useState<Record<number, MemberPermission>>({});
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    if (user) api.get<MemberPermission[]>(`/admin/users/${user.id}/permissions`)
      .then((r) => setPerms(Object.fromEntries(r.data.map((p) => [p.familyMemberId, p])))).catch((e) => setError(errorMessage(e)));
  }, [user]);

  const isAdmin = roles.includes('ADMIN');
  const readOnly = roles.includes('READ_ONLY') && !isAdmin;
  const setPerm = (id: number, change: Partial<MemberPermission>) =>
    setPerms((p) => ({ ...p, [id]: { ...(p[id] ?? { familyMemberId: id, canView: false, canEdit: false }), ...change } }));

  const save = async () => {
    setBusy(true);
    setError(null);
    try {
      let id = user?.id;
      if (!user) {
        const pw = passwordSchema.safeParse(password);
        if (!pw.success) throw new Error(pw.error.issues[0].message);
        id = (await api.post<UserView>('/admin/users', { email, fullName, temporaryPassword: password, roles, linkedMemberId: linked || null })).data.id;
      } else {
        await api.put(`/admin/users/${user.id}`, { roles, enabled, linkedMemberId: linked || null });
      }
      if (!isAdmin) {
        await api.put(`/admin/users/${id}/permissions`, { permissions: Object.values(perms).filter((p) => p.canView || p.canEdit)
          .map((p) => ({ ...p, canView: true, canEdit: readOnly ? false : p.canEdit })) });
      }
      onSaved();
    } catch (e) { setError(e instanceof Error && !('response' in e) ? e.message : errorMessage(e)); } finally { setBusy(false); }
  };

  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{user ? `Manage ${user.fullName}` : 'Create user'}</DialogTitle>
      <DialogContent>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        <Stack spacing={2} sx={{ mt: 1 }}>
          {!user && (<>
            <TextField label="Full name" value={fullName} onChange={(e) => setFullName(e.target.value)} />
            <TextField label="Email" type="email" value={email} onChange={(e) => setEmail(e.target.value)} />
            <TextField label="Temporary password" type="password" value={password} onChange={(e) => setPassword(e.target.value)}
                       helperText="Share it securely; ask the user to change it after first login" />
          </>)}
          <TextField select label="Role" value={roles.find((r) => r !== 'PLATFORM_ADMIN') ?? 'FAMILY_MEMBER'}
                     onChange={(e) => setRoles([e.target.value as Role, ...(roles.includes('PLATFORM_ADMIN') ? ['PLATFORM_ADMIN' as Role] : [])])}
                     disabled={user?.id === me?.id} helperText={user?.id === me?.id ? 'You cannot change your own role' : undefined}>
            {ROLES.map((r) => <MenuItem key={r} value={r}>{humanize(r)}</MenuItem>)}
          </TextField>
          <TextField select label="Linked family member (their own profile)" value={linked} onChange={(e) => setLinked(e.target.value === '' ? '' : Number(e.target.value))}>
            <MenuItem value="">None</MenuItem>{members.map((m) => <MenuItem key={m.id} value={m.id}>{m.fullName}</MenuItem>)}
          </TextField>
          {user && user.id !== me?.id && <FormControlLabel control={<Switch checked={enabled} onChange={(e) => setEnabled(e.target.checked)} />} label="Account enabled" />}
          {!isAdmin && (<>
            <Typography variant="subtitle2">Family member access</Typography>
            <FormGroup>
              {members.map((m) => (
                <Stack key={m.id} direction="row" alignItems="center" spacing={2}>
                  <Typography sx={{ minWidth: 160 }}>{m.fullName}</Typography>
                  <FormControlLabel control={<Checkbox checked={!!perms[m.id]?.canView || !!perms[m.id]?.canEdit}
                                                        onChange={(e) => setPerm(m.id, { canView: e.target.checked, canEdit: e.target.checked && !!perms[m.id]?.canEdit })} />} label="View" />
                  <FormControlLabel disabled={readOnly} control={<Checkbox checked={!!perms[m.id]?.canEdit}
                                                        onChange={(e) => setPerm(m.id, { canEdit: e.target.checked, canView: e.target.checked || !!perms[m.id]?.canView })} />} label="Edit" />
                </Stack>
              ))}
            </FormGroup>
          </>)}
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" onClick={save} disabled={busy}>Save</Button></DialogActions>
    </Dialog>
  );
}
