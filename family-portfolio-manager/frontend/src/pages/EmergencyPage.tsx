import { Alert, Box, Button, Card, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, GlobalStyles, IconButton, InputAdornment,
  LinearProgress, List, ListItem, ListItemText, Stack, Table, TableBody, TableCell, TableContainer, TableHead, TableRow, TextField, Tooltip, Typography } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import EditIcon from '@mui/icons-material/EditOutlined';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import PrintIcon from '@mui/icons-material/PrintOutlined';
import { useState } from 'react';
import { api, errorMessage } from '../api/client';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { PageHeader } from '../components/PageHeader';
import { EmptyState, ErrorState, Loading } from '../components/States';
import { formatDate } from '../utils/format';
import { useApi } from '../utils/useApi';

export interface Nominee { name: string; relationship?: string; sharePct: number }
export interface EmergencySubject { kind: 'ACCOUNT' | 'NET_WORTH'; id: number; name: string; detail: string; owners: string; nominees: Nominee[]; status: 'OK' | 'MISSING' | 'SHARES' | 'NOT_NEEDED' }
export interface EmergencyContact { id: number; name: string; role: string; phone?: string; email?: string; notes?: string }
export interface EmergencyInfo { willLocation?: string; documentsLocation?: string; lockerDetails?: string; insuranceDetails?: string; instructions?: string }
export interface EmergencyView {
  accounts: EmergencySubject[]; assets: EmergencySubject[]; contacts: EmergencyContact[]; info?: EmergencyInfo; infoUpdatedAt?: string;
  readinessPct: number; checks: { level: 'WARN' | 'INFO'; text: string }[]; infoAvailable: boolean; problem?: string;
}

const STATUS = {
  OK: { label: 'Nominee set', color: 'success' },
  MISSING: { label: 'No nominee', color: 'warning' },
  SHARES: { label: 'Shares not 100%', color: 'warning' },
  NOT_NEEDED: { label: 'Not needed', color: 'default' },
} as const;

const INFO_FIELDS: { key: keyof EmergencyInfo; label: string; hint: string }[] = [
  { key: 'willLocation', label: 'Where the will is', hint: 'Or say that there is no will yet.' },
  { key: 'documentsLocation', label: 'Where the important papers are', hint: 'Policies, property papers, share certificates, password manager.' },
  { key: 'lockerDetails', label: 'Bank locker', hint: 'Bank, branch, who holds the keys. Not the locker PIN.' },
  { key: 'insuranceDetails', label: 'Insurance', hint: 'Life and health policies and how to claim.' },
  { key: 'instructions', label: 'Instructions for the family', hint: 'Who to call first, what to do in the first weeks.' },
];

/** What the family needs if something happens to someone: nominees, contacts, and where things are. Family administrators only. */
export default function EmergencyPage() {
  const v = useApi(() => api.get<EmergencyView>('/emergency').then((r) => r.data), []);
  const [nominating, setNominating] = useState<EmergencySubject | null>(null);
  const [contact, setContact] = useState<EmergencyContact | 'new' | null>(null);
  const [removing, setRemoving] = useState<EmergencyContact | null>(null);
  const [editingInfo, setEditingInfo] = useState(false);
  const [error, setError] = useState<string | null>(null);
  if (v.loading && !v.data) return <Loading />;
  if (v.error || !v.data) return <ErrorState message={v.error ?? 'Unavailable'} onRetry={v.reload} />;
  const d = v.data;
  const subjects = [...d.accounts, ...d.assets];

  return (
    <>
      <GlobalStyles styles={{ '@media print': { 'header, nav, .MuiDrawer-root, .no-print': { display: 'none !important' }, main: { padding: '0 !important', margin: '0 !important' } } }} />
      <PageHeader title="Emergency file" subtitle="What your family needs if something happens to someone: nominees, who to call, and where things are."
                  actions={<Button className="no-print" startIcon={<PrintIcon />} onClick={() => window.print()}>Print</Button>} />
      {error && <Alert severity="error" className="no-print" sx={{ mb: 2 }} onClose={() => setError(null)}>{error}</Alert>}
      <Card sx={{ mb: 2 }}><CardContent>
        <Stack direction="row" justifyContent="space-between" alignItems="baseline">
          <Typography variant="h6" component="h2">Readiness</Typography>
          <Typography variant="h5" component="p">{d.readinessPct}%</Typography>
        </Stack>
        <LinearProgress variant="determinate" value={d.readinessPct} aria-label="Readiness" sx={{ height: 8, borderRadius: 4, my: 1 }} />
        {d.checks.length === 0 ? <Typography color="success.main">Everything is in place.</Typography> : (
          <List dense aria-label="To do">
            {d.checks.map((c) => <ListItem key={c.text} disableGutters><ListItemText primary={(c.level === 'WARN' ? '⚠ ' : '• ') + c.text} /></ListItem>)}
          </List>
        )}
      </CardContent></Card>

      <Card sx={{ mb: 2 }}><CardContent>
        <Typography variant="h6" component="h2" gutterBottom>Nominees</Typography>
        {!subjects.length ? <EmptyState title="No accounts or assets yet" /> : (
          <TableContainer><Table size="small" aria-label="Nominees">
            <TableHead><TableRow><TableCell>Account or asset</TableCell><TableCell>Held by</TableCell><TableCell>Nominees</TableCell>
              <TableCell>Status</TableCell><TableCell className="no-print" /></TableRow></TableHead>
            <TableBody>{subjects.map((s) => (
              <TableRow key={`${s.kind}-${s.id}`}>
                <TableCell>{s.name}<Typography variant="caption" display="block" color="text.secondary">{s.detail}</Typography></TableCell>
                <TableCell>{s.owners}</TableCell>
                <TableCell>{s.nominees.length ? s.nominees.map((n) => `${n.name}${n.relationship ? ` (${n.relationship})` : ''} ${Number(n.sharePct)}%`).join(', ') : '—'}</TableCell>
                <TableCell><Chip size="small" label={STATUS[s.status].label} color={STATUS[s.status].color} variant={s.status === 'NOT_NEEDED' ? 'outlined' : 'filled'} /></TableCell>
                <TableCell align="right" className="no-print">
                  <Tooltip title="Edit nominees"><IconButton size="small" aria-label={`Nominees for ${s.name}`} onClick={() => setNominating(s)}><EditIcon fontSize="small" /></IconButton></Tooltip>
                </TableCell>
              </TableRow>
            ))}</TableBody>
          </Table></TableContainer>
        )}
        <Typography variant="caption" color="text.secondary">Recording a nominee here does not register it with the bank or fund house: do that with them too.</Typography>
      </CardContent></Card>

      <Card sx={{ mb: 2 }}><CardContent>
        <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
          <Typography variant="h6" component="h2">People to contact</Typography>
          <Button className="no-print" startIcon={<AddIcon />} onClick={() => setContact('new')}>Add</Button>
        </Stack>
        {!d.contacts.length ? <Typography color="text.secondary">No one yet. Add your CA, lawyer, insurance agent or a trusted relative.</Typography> : (
          <TableContainer><Table size="small" aria-label="People to contact">
            <TableBody>{d.contacts.map((c) => (
              <TableRow key={c.id}>
                <TableCell><strong>{c.name}</strong><Typography variant="caption" display="block" color="text.secondary">{c.role}</Typography></TableCell>
                <TableCell>{c.phone ?? ''}{c.phone && c.email ? <br /> : null}{c.email ?? ''}</TableCell>
                <TableCell>{c.notes ?? ''}</TableCell>
                <TableCell align="right" className="no-print" sx={{ whiteSpace: 'nowrap' }}>
                  <IconButton size="small" aria-label={`Edit ${c.name}`} onClick={() => setContact(c)}><EditIcon fontSize="small" /></IconButton>
                  <IconButton size="small" aria-label={`Remove ${c.name}`} onClick={() => setRemoving(c)}><DeleteIcon fontSize="small" /></IconButton>
                </TableCell>
              </TableRow>
            ))}</TableBody>
          </Table></TableContainer>
        )}
      </CardContent></Card>

      <Card><CardContent>
        <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
          <Typography variant="h6" component="h2">Where things are</Typography>
          <Button className="no-print" startIcon={<EditIcon />} disabled={!d.infoAvailable} onClick={() => setEditingInfo(true)}>Edit</Button>
        </Stack>
        {!d.infoAvailable && <Alert severity="warning" sx={{ mb: 1 }}>{d.problem}</Alert>}
        <Stack spacing={1.5}>
          {INFO_FIELDS.map((f) => (
            <Box key={f.key}>
              <Typography variant="caption" color="text.secondary">{f.label}</Typography>
              <Typography sx={{ whiteSpace: 'pre-wrap' }}>{d.info?.[f.key] || '—'}</Typography>
            </Box>
          ))}
        </Stack>
        <Typography variant="caption" color="text.secondary" display="block" sx={{ mt: 1 }}>
          Stored encrypted. {d.infoUpdatedAt ? `Last changed ${formatDate(d.infoUpdatedAt)}.` : ''} Never write passwords or PINs here.
        </Typography>
      </CardContent></Card>

      {nominating && <NomineesDialog subject={nominating} onClose={() => setNominating(null)} onSaved={() => { setNominating(null); v.reload(); }} />}
      {contact && <ContactDialog contact={contact === 'new' ? null : contact} onClose={() => setContact(null)} onSaved={() => { setContact(null); v.reload(); }} />}
      {editingInfo && <InfoDialog info={d.info ?? {}} onClose={() => setEditingInfo(false)} onSaved={() => { setEditingInfo(false); v.reload(); }} />}
      <ConfirmDialog open={!!removing} title="Remove contact?" danger confirmLabel="Remove" message={removing ? `${removing.name} will be removed from the file.` : ''}
                     onCancel={() => setRemoving(null)}
                     onConfirm={async () => {
                       try { await api.delete(`/emergency/contacts/${removing!.id}`); } catch (e) { setError(errorMessage(e)); }
                       setRemoving(null); v.reload();
                     }} />
    </>
  );
}

function NomineesDialog({ subject, onClose, onSaved }: { subject: EmergencySubject; onClose: () => void; onSaved: () => void }) {
  const [rows, setRows] = useState<{ name: string; relationship: string; share: string }[]>(
    subject.nominees.length ? subject.nominees.map((n) => ({ name: n.name, relationship: n.relationship ?? '', share: String(n.sharePct) })) : [{ name: '', relationship: '', share: '100' }]);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const filled = rows.filter((r) => r.name.trim());
  const total = filled.reduce((s, r) => s + (Number(r.share) || 0), 0);
  const ok = filled.length === 0 || Math.abs(total - 100) < 0.01;
  const set = (i: number, k: 'name' | 'relationship' | 'share', val: string) => setRows(rows.map((r, j) => (j === i ? { ...r, [k]: val } : r)));

  const save = async () => {
    setBusy(true); setError(null);
    try {
      await api.put('/emergency/nominees', { subjectKind: subject.kind, subjectId: subject.id,
        nominees: filled.map((r) => ({ name: r.name.trim(), relationship: r.relationship.trim() || undefined, sharePct: Number(r.share) })) });
      onSaved();
    } catch (e) { setError(errorMessage(e)); } finally { setBusy(false); }
  };

  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Nominees for {subject.name}</DialogTitle>
      <DialogContent>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        <Stack spacing={1.5} sx={{ mt: 1 }}>
          {rows.map((r, i) => (
            <Stack key={i} direction={{ xs: 'column', sm: 'row' }} spacing={1} alignItems={{ sm: 'center' }}>
              <TextField size="small" label={`Nominee ${i + 1}`} value={r.name} onChange={(e) => set(i, 'name', e.target.value)} sx={{ flex: 2 }} inputProps={{ maxLength: 150 }} />
              <TextField size="small" label="Relationship" value={r.relationship} onChange={(e) => set(i, 'relationship', e.target.value)} sx={{ flex: 1 }} inputProps={{ maxLength: 40 }} />
              <TextField size="small" label="Share" type="number" value={r.share} onChange={(e) => set(i, 'share', e.target.value)} sx={{ width: 110 }}
                         InputProps={{ endAdornment: <InputAdornment position="end">%</InputAdornment> }} inputProps={{ min: 0.01, max: 100, step: 0.01, 'aria-label': `Share of nominee ${i + 1}` }} />
              <IconButton aria-label={`Remove nominee ${i + 1}`} onClick={() => setRows(rows.filter((_, j) => j !== i))}><DeleteIcon fontSize="small" /></IconButton>
            </Stack>
          ))}
          <Box><Button startIcon={<AddIcon />} disabled={rows.length >= 10} onClick={() => setRows([...rows, { name: '', relationship: '', share: '' }])}>Add nominee</Button></Box>
          <Typography role="status" color={ok ? 'text.secondary' : 'error'}>{filled.length ? `Total ${total.toFixed(2)}%${ok ? '' : ' — must be 100%'}` : 'No nominees'}</Typography>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" onClick={save} disabled={!ok || busy}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}

function ContactDialog({ contact, onClose, onSaved }: { contact: EmergencyContact | null; onClose: () => void; onSaved: () => void }) {
  const [f, setF] = useState({ name: contact?.name ?? '', role: contact?.role ?? '', phone: contact?.phone ?? '', email: contact?.email ?? '', notes: contact?.notes ?? '' });
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const save = async () => {
    setBusy(true); setError(null);
    const body = { name: f.name.trim(), role: f.role.trim(), phone: f.phone.trim() || undefined, email: f.email.trim() || undefined, notes: f.notes.trim() || undefined };
    try {
      if (contact) await api.put(`/emergency/contacts/${contact.id}`, body); else await api.post('/emergency/contacts', body);
      onSaved();
    } catch (e) { setError(errorMessage(e)); } finally { setBusy(false); }
  };
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{contact ? 'Edit contact' : 'Add contact'}</DialogTitle>
      <DialogContent>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        <Stack spacing={2} sx={{ mt: 1 }}>
          <TextField label="Name" value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} required inputProps={{ maxLength: 150 }} />
          <TextField label="Role" placeholder="CA, lawyer, insurance agent, brother…" value={f.role} onChange={(e) => setF({ ...f, role: e.target.value })} required inputProps={{ maxLength: 60 }} />
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <TextField fullWidth label="Phone" value={f.phone} onChange={(e) => setF({ ...f, phone: e.target.value })} inputProps={{ maxLength: 40 }} />
            <TextField fullWidth label="Email" type="email" value={f.email} onChange={(e) => setF({ ...f, email: e.target.value })} inputProps={{ maxLength: 200 }} />
          </Stack>
          <TextField label="Notes" value={f.notes} onChange={(e) => setF({ ...f, notes: e.target.value })} multiline minRows={2} inputProps={{ maxLength: 500 }} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" onClick={save} disabled={!f.name.trim() || !f.role.trim() || busy}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}

function InfoDialog({ info, onClose, onSaved }: { info: EmergencyInfo; onClose: () => void; onSaved: () => void }) {
  const [f, setF] = useState<EmergencyInfo>(info);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const save = async () => {
    setBusy(true); setError(null);
    try { await api.put('/emergency/info', f); onSaved(); } catch (e) { setError(errorMessage(e)); } finally { setBusy(false); }
  };
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Where things are</DialogTitle>
      <DialogContent>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        <Alert severity="info" sx={{ mb: 2 }}>Never write passwords, PINs or OTPs here. Say where they are kept instead.</Alert>
        <Stack spacing={2}>
          {INFO_FIELDS.map((x) => (
            <TextField key={x.key} label={x.label} helperText={x.hint} value={f[x.key] ?? ''} multiline minRows={2}
                       onChange={(e) => setF({ ...f, [x.key]: e.target.value })} inputProps={{ maxLength: x.key === 'instructions' ? 4000 : 2000 }} />
          ))}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" onClick={save} disabled={busy}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}
