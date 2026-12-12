import { Alert, Box, Button, Card, Chip, Dialog, DialogActions, DialogContent, DialogTitle, IconButton, InputAdornment, Menu, MenuItem,
  Stack, Table, TableBody, TableCell, TableContainer, TableHead, TablePagination, TableRow, TextField, Tooltip, Typography } from '@mui/material';
import UploadIcon from '@mui/icons-material/UploadFileOutlined';
import SearchIcon from '@mui/icons-material/Search';
import MoreIcon from '@mui/icons-material/MoreVert';
import LockIcon from '@mui/icons-material/LockOutlined';
import { useEffect, useState } from 'react';
import { api, download, errorMessage } from '../api/client';
import type { Account, DocumentCategory, DocumentStatus, DocumentView, FamilyMember, Instrument, Page } from '../api/types';
import { DOCUMENT_CATEGORIES } from '../api/types';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { InstrumentPicker } from '../components/InstrumentPicker';
import { PageHeader } from '../components/PageHeader';
import { EmptyState, ErrorState, Loading } from '../components/States';
import { formatDate, isoDate } from '../utils/format';
import { useApi } from '../utils/useApi';

const CATEGORY: Record<DocumentCategory, string> = {
  CONTRACT_NOTE: 'Contract note', MF_STATEMENT: 'Mutual fund statement', CAS: 'CAS', CAPITAL_GAINS: 'Capital gains statement',
  DIVIDEND: 'Dividend statement', ACCOUNT_STATEMENT: 'Account statement', TAX: 'Tax document', OTHER: 'Other',
};
const size = (b: number) => b >= 1048576 ? `${(b / 1048576).toFixed(1)} MB` : `${Math.max(1, Math.round(b / 1024))} KB`;

export default function DocumentsPage() {
  const [q, setQ] = useState('');
  const [query, setQuery] = useState('');
  const [category, setCategory] = useState<DocumentCategory | ''>('');
  const [memberId, setMemberId] = useState<number | ''>('');
  const [page, setPage] = useState(0);
  const [editing, setEditing] = useState<{ doc?: DocumentView } | null>(null);
  const [deleting, setDeleting] = useState<DocumentView | null>(null);
  const [menu, setMenu] = useState<{ el: HTMLElement; doc: DocumentView } | null>(null);
  const [error, setError] = useState<string | null>(null);
  const status = useApi(() => api.get<DocumentStatus>('/documents/status').then((r) => r.data), []);
  const members = useApi(() => api.get<FamilyMember[]>('/family-members').then((r) => r.data), []);
  const docs = useApi(() => api.get<Page<DocumentView>>('/documents', {
    params: { q: query || undefined, category: category || undefined, memberId: memberId || undefined, page, size: 25 },
  }).then((r) => r.data), [query, category, memberId, page]);
  useEffect(() => { const t = setTimeout(() => { setQuery(q.trim()); setPage(0); }, 300); return () => clearTimeout(t); }, [q]);

  const canUpload = !!status.data?.available && (members.data ?? []).some((m) => m.canEdit);
  const get = async (d: DocumentView) => {
    setError(null);
    try { await download(`/documents/${d.id}/download`, {}, d.originalFilename); } catch (e) { setError(errorMessage(e)); }
  };

  return (
    <>
      <PageHeader title="Documents" subtitle="Statements, contract notes and tax papers, stored encrypted"
                  actions={<Button variant="contained" startIcon={<UploadIcon />} disabled={!canUpload} onClick={() => setEditing({})}>Upload</Button>} />
      {status.data && !status.data.available && <Alert severity="warning" sx={{ mb: 2 }}>{status.data.problem}</Alert>}
      {error && <Alert severity="error" sx={{ mb: 2 }} onClose={() => setError(null)}>{error}</Alert>}

      <Card>
        <Stack direction={{ xs: 'column', md: 'row' }} spacing={1.5} sx={{ p: 2 }}>
          <TextField size="small" placeholder="Search title, file name or notes" value={q} onChange={(e) => setQ(e.target.value)} sx={{ flex: 1 }}
                     InputProps={{ startAdornment: <InputAdornment position="start"><SearchIcon fontSize="small" /></InputAdornment> }} />
          <TextField select size="small" label="Type" value={category} onChange={(e) => { setCategory(e.target.value as DocumentCategory | ''); setPage(0); }}
                     sx={{ minWidth: 200 }} SelectProps={{ displayEmpty: true }} InputLabelProps={{ shrink: true }}>
            <MenuItem value="">All types</MenuItem>
            {DOCUMENT_CATEGORIES.map((c) => <MenuItem key={c} value={c}>{CATEGORY[c]}</MenuItem>)}
          </TextField>
          <TextField select size="small" label="Member" value={memberId} onChange={(e) => { setMemberId(e.target.value === '' ? '' : Number(e.target.value)); setPage(0); }}
                     sx={{ minWidth: 180 }} SelectProps={{ displayEmpty: true }} InputLabelProps={{ shrink: true }}>
            <MenuItem value="">Entire family</MenuItem>
            {(members.data ?? []).map((m) => <MenuItem key={m.id} value={m.id}>{m.fullName}</MenuItem>)}
          </TextField>
        </Stack>
        {docs.loading && !docs.data ? <Loading /> : docs.error || !docs.data ? <ErrorState message={docs.error ?? 'Unavailable'} onRetry={docs.reload} /> :
          !docs.data.content.length ? (
            <EmptyState title={query || category || memberId ? 'No matching documents' : 'No documents yet'}
                        hint="Upload contract notes, fund statements, CAS, capital gains or dividend statements (PDF, Excel or CSV)." />
          ) : (<>
            <TableContainer><Table size="small">
              <TableHead><TableRow><TableCell>Document</TableCell><TableCell>Type</TableCell><TableCell>Member</TableCell><TableCell>Linked to</TableCell>
                <TableCell>Dated</TableCell><TableCell align="right">Size</TableCell><TableCell>Uploaded</TableCell><TableCell /></TableRow></TableHead>
              <TableBody>{docs.data.content.map((d) => (
                <TableRow key={d.id} hover>
                  <TableCell>
                    <Button size="small" onClick={() => get(d)} sx={{ p: 0, minWidth: 0, textTransform: 'none', fontWeight: 600, textAlign: 'left' }}>{d.title}</Button>
                    <Typography variant="caption" color="text.secondary" display="block">{d.originalFilename}</Typography>
                    {d.notes && <Typography variant="caption" color="text.secondary" display="block" sx={{ fontStyle: 'italic' }}>{d.notes}</Typography>}
                  </TableCell>
                  <TableCell><Chip size="small" variant="outlined" label={CATEGORY[d.category]} /> <Chip size="small" label={d.fileType} /></TableCell>
                  <TableCell>{d.memberName}</TableCell>
                  <TableCell>{[d.accountName, d.instrumentName].filter(Boolean).join(' · ') || '—'}</TableCell>
                  <TableCell>{d.documentDate ? formatDate(d.documentDate) : '—'}</TableCell>
                  <TableCell align="right">{size(d.sizeBytes)}</TableCell>
                  <TableCell>{formatDate(isoDate(new Date(d.uploadedAt)))}</TableCell>
                  <TableCell align="right"><IconButton size="small" aria-label="Document actions" onClick={(e) => setMenu({ el: e.currentTarget, doc: d })}><MoreIcon /></IconButton></TableCell>
                </TableRow>))}
              </TableBody>
            </Table></TableContainer>
            <TablePagination component="div" count={docs.data.totalElements} page={page} rowsPerPage={25} rowsPerPageOptions={[25]} onPageChange={(_, p) => setPage(p)} />
          </>)}
      </Card>
      <Stack direction="row" spacing={0.5} alignItems="center" sx={{ mt: 1 }}>
        <LockIcon sx={{ fontSize: 14, color: 'text.secondary' }} />
        <Typography variant="caption" color="text.secondary">
          Files are checked by content (PDF, Excel, CSV only, up to {status.data ? size(status.data.maxFileBytes) : '20 MB'}) and stored encrypted.
          Opening and deleting documents is recorded in the audit trail.
        </Typography>
      </Stack>

      <Menu anchorEl={menu?.el} open={!!menu} onClose={() => setMenu(null)}>
        {menu && <MenuItem onClick={() => { get(menu.doc); setMenu(null); }}>Download</MenuItem>}
        {menu?.doc.canEdit && <MenuItem onClick={() => { setEditing({ doc: menu.doc }); setMenu(null); }}>Edit details</MenuItem>}
        {menu?.doc.canEdit && <MenuItem sx={{ color: 'error.main' }} onClick={() => { setDeleting(menu.doc); setMenu(null); }}>Delete</MenuItem>}
      </Menu>
      {deleting && <ConfirmDialog open danger requireReason title={`Delete "${deleting.title}"?`} confirmLabel="Delete"
        message="It disappears from the list for everyone. The encrypted file is kept for the audit trail, with who deleted it and why."
        onCancel={() => setDeleting(null)}
        onConfirm={async (reason) => {
          try { await api.delete(`/documents/${deleting.id}`, { data: { reason } }); docs.reload(); } catch (e) { setError(errorMessage(e)); }
          setDeleting(null);
        }} />}
      {editing && <DocumentDialog doc={editing.doc} members={members.data ?? []} maxBytes={status.data?.maxFileBytes ?? 20971520}
                                  onClose={() => setEditing(null)} onSaved={() => { setEditing(null); docs.reload(); }} />}
    </>
  );
}

function DocumentDialog({ doc, members, maxBytes, onClose, onSaved }: { doc?: DocumentView; members: FamilyMember[]; maxBytes: number; onClose: () => void; onSaved: () => void }) {
  const editable = members.filter((m) => m.canEdit);
  const [file, setFile] = useState<File | null>(null);
  const [memberId, setMemberId] = useState<number | ''>(doc?.familyMemberId ?? (editable.length === 1 ? editable[0].id : ''));
  const [accountId, setAccountId] = useState<number | ''>(doc?.accountId ?? '');
  const [instrument, setInstrument] = useState<Instrument | null>(doc?.instrumentId ? { id: doc.instrumentId, name: doc.instrumentName ?? '', assetType: 'OTHER', currency: 'INR', active: true } : null);
  const [category, setCategory] = useState<DocumentCategory>(doc?.category ?? 'ACCOUNT_STATEMENT');
  const [title, setTitle] = useState(doc?.title ?? '');
  const [date, setDate] = useState(doc?.documentDate ?? '');
  const [notes, setNotes] = useState(doc?.notes ?? '');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const accounts = useApi(() => api.get<Account[]>('/accounts').then((r) => r.data), []);
  const owned = (accounts.data ?? []).filter((a) => memberId !== '' && a.owners.some((o) => o.familyMemberId === memberId));

  const pick = (f: File | null) => {
    setError(null);
    if (f && f.size > maxBytes) { setError(`The file is ${size(f.size)}; the limit is ${size(maxBytes)}.`); setFile(null); return; }
    if (f && !/\.(pdf|xlsx|xls|csv)$/i.test(f.name)) { setError('Only PDF, Excel (.xlsx, .xls) and CSV files can be uploaded.'); setFile(null); return; }
    setFile(f);
  };
  const save = async () => {
    setBusy(true); setError(null);
    const meta = { familyMemberId: memberId, accountId: accountId || undefined, instrumentId: instrument?.id, category,
      title: title || undefined, documentDate: date || undefined, notes: notes || undefined };
    try {
      if (doc) await api.put(`/documents/${doc.id}`, meta);
      else {
        const form = new FormData();
        form.append('file', file!);
        form.append('meta', new Blob([JSON.stringify(meta)], { type: 'application/json' }));
        await api.post('/documents', form);
      }
      onSaved();
    } catch (e) { setError(errorMessage(e)); } finally { setBusy(false); }
  };

  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>{doc ? 'Edit document details' : 'Upload a document'}</DialogTitle>
      <DialogContent>
        <Stack spacing={2} sx={{ mt: 1 }}>
          {error && <Alert severity="error">{error}</Alert>}
          {!doc && (
            <Box sx={{ border: 1, borderStyle: 'dashed', borderColor: 'divider', borderRadius: 2, p: 2, textAlign: 'center' }}
                 onDragOver={(e) => e.preventDefault()} onDrop={(e) => { e.preventDefault(); pick(e.dataTransfer.files[0] ?? null); }}>
              <Button component="label" startIcon={<UploadIcon />}>
                Choose file<input hidden type="file" accept=".pdf,.xlsx,.xls,.csv" onChange={(e) => pick(e.target.files?.[0] ?? null)} />
              </Button>
              <Typography variant="body2" color={file ? 'text.primary' : 'text.secondary'}>
                {file ? `${file.name} · ${size(file.size)}` : `or drop it here · PDF, Excel or CSV up to ${size(maxBytes)}`}
              </Typography>
            </Box>)}
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <TextField select fullWidth label="Type" value={category} onChange={(e) => setCategory(e.target.value as DocumentCategory)}>
              {DOCUMENT_CATEGORIES.map((c) => <MenuItem key={c} value={c}>{CATEGORY[c]}</MenuItem>)}</TextField>
            <TextField fullWidth label="Document date" type="date" value={date} onChange={(e) => setDate(e.target.value)} InputLabelProps={{ shrink: true }}
                       inputProps={{ max: isoDate() }} helperText="Statement or trade date (optional)" />
          </Stack>
          <TextField label="Title" value={title} onChange={(e) => setTitle(e.target.value)} inputProps={{ maxLength: 200 }} helperText={doc ? undefined : 'Leave empty to use the file name'} />
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <TextField select fullWidth label="Family member" value={memberId} onChange={(e) => { setMemberId(Number(e.target.value)); setAccountId(''); }}>
              {editable.map((m) => <MenuItem key={m.id} value={m.id}>{m.fullName}</MenuItem>)}</TextField>
            <TextField select fullWidth label="Account (optional)" value={accountId} disabled={memberId === ''}
                       onChange={(e) => setAccountId(e.target.value === '' ? '' : Number(e.target.value))} SelectProps={{ displayEmpty: true }} InputLabelProps={{ shrink: true }}>
              <MenuItem value="">None</MenuItem>
              {owned.map((a) => <MenuItem key={a.id} value={a.id}>{a.name}</MenuItem>)}</TextField>
          </Stack>
          <InstrumentPicker value={instrument} onChange={setInstrument} label="Investment (optional)" />
          <TextField label="Notes" value={notes} onChange={(e) => setNotes(e.target.value)} inputProps={{ maxLength: 1000 }} multiline minRows={2} />
          {category === 'CAS' && <Alert severity="info">Stored as a document. Reading transactions out of CAS PDFs is not available yet; import your broker or
            fund-house reports under Import.</Alert>}
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button>
        <Tooltip title={!doc && !file ? 'Choose a file first' : ''}>
          <span><Button variant="contained" disabled={busy || memberId === '' || (!doc && !file)} onClick={save}>{doc ? 'Save' : busy ? 'Uploading…' : 'Upload'}</Button></span>
        </Tooltip>
      </DialogActions>
    </Dialog>
  );
}
