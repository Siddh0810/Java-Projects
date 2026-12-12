import { Alert, Box, Button, Card, Chip, Collapse, Grid, IconButton, Stack, Tab, Table, TableBody, TableCell, TableContainer, TableHead,
  TablePagination, TableRow, Tabs, Tooltip, Typography } from '@mui/material';
import ExpandMoreIcon from '@mui/icons-material/ExpandMore';
import ExpandLessIcon from '@mui/icons-material/ExpandLess';
import { Fragment, useState } from 'react';
import { Link as RouterLink, useNavigate, useParams } from 'react-router-dom';
import { api, errorMessage } from '../../api/client';
import type { ImportJob, ImportRecordStatus, ImportRecordView, Page, ReconciliationRow } from '../../api/types';
import { useAuth } from '../../auth/AuthContext';
import { ConfirmDialog } from '../../components/ConfirmDialog';
import { Money } from '../../components/Money';
import { PageHeader } from '../../components/PageHeader';
import { EmptyState, ErrorState, Loading } from '../../components/States';
import { formatDate, formatMoney, formatQty, humanize } from '../../utils/format';
import { useApi } from '../../utils/useApi';
import { JobStatusChip, presetLabel, ReconStatusChip, RowStatusChip } from './importUi';
import { ImportSettingsCard } from './ImportSettingsCard';
import { MapValueDialog } from './MapValueDialog';
import { MissingInstrumentsBanner } from './MissingInstruments';
import { mapRequestFor, type MapRequest } from './importLogic';

const TABS: { label: string; statuses: ImportRecordStatus[] }[] = [
  { label: 'All rows', statuses: [] },
  { label: 'Ready', statuses: ['VALID', 'WARNING'] },
  { label: 'Needs decision', statuses: ['POSSIBLE_DUPLICATE'] },
  { label: 'Errors', statuses: ['INVALID'] },
  { label: 'Duplicates', statuses: ['DUPLICATE'] },
  { label: 'Skipped', statuses: ['SKIPPED'] },
  { label: 'Imported', statuses: ['IMPORTED', 'REVERSED'] },
];

export default function ImportJobPage() {
  const { id } = useParams();
  const jobId = Number(id);
  const navigate = useNavigate();
  const { canWrite } = useAuth();
  const job = useApi(() => api.get<ImportJob>(`/imports/${jobId}`).then((r) => r.data), [jobId]);
  const [version, setVersion] = useState(0);
  const [showSettings, setShowSettings] = useState(false);
  const [confirm, setConfirm] = useState<'commit' | 'cancel' | 'reverse' | null>(null);
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const [busy, setBusy] = useState(false);

  if (job.loading && !job.data) return <Loading />;
  if (job.error || !job.data) return <ErrorState message={job.error ?? 'Not found'} onRetry={job.reload} />;
  const j = job.data;
  const refresh = (next?: ImportJob) => { if (next) job.setData(next); else job.reload(); setVersion((v) => v + 1); };
  const editable = canWrite && ['READY', 'NEEDS_MAPPING', 'FAILED', 'RECONCILED'].includes(j.status);
  const act = async (fn: () => Promise<ImportJob | void>, ok?: string) => {
    setBusy(true);
    setMsg(null);
    try {
      const next = await fn();
      refresh(next as ImportJob | undefined);
      if (ok) setMsg({ ok: true, text: ok });
    } catch (e) {
      setMsg({ ok: false, text: errorMessage(e) });
      refresh();
    } finally {
      setBusy(false);
    }
  };
  const counts = j.statusCounts;
  const n = (s: ImportRecordStatus) => counts[s] ?? 0;

  return (
    <>
      <PageHeader title={`Import #${j.id}`} subtitle={`${j.fileName ?? ''} · ${presetLabel(j.preset)} · uploaded ${new Date(j.createdAt).toLocaleString('en-IN')}`}
                  actions={<Stack direction="row" spacing={1} alignItems="center">
                    <JobStatusChip status={j.status} />
                    <Button component={RouterLink} to="/imports">All imports</Button>
                    {editable && <Button disabled={busy} onClick={() => setShowSettings((s) => !s)}>{showSettings ? 'Hide settings' : 'Columns & settings'}</Button>}
                    {editable && j.status !== 'NEEDS_MAPPING' && <Button disabled={busy} onClick={() => act(() => api.post<ImportJob>(`/imports/${jobId}/revalidate`).then((r) => r.data), 'Validated again')}>Re-check</Button>}
                    {canWrite && ['READY', 'NEEDS_MAPPING', 'FAILED', 'RECONCILED'].includes(j.status) && <Button color="inherit" disabled={busy} onClick={() => setConfirm('cancel')}>Discard</Button>}
                    {j.kind === 'TRANSACTIONS' && j.status === 'READY' && (
                      <Tooltip title={j.canCommit ? '' : j.pendingDecisions ? 'Decide on the possible duplicates first' : 'No rows are ready to import'}>
                        <span><Button variant="contained" disabled={!j.canCommit || busy} onClick={() => setConfirm('commit')}>Import {j.validRecords} row{j.validRecords === 1 ? '' : 's'}</Button></span>
                      </Tooltip>)}
                    {j.canReverse && <Button color="error" variant="outlined" disabled={busy} onClick={() => setConfirm('reverse')}>Undo import</Button>}
                  </Stack>} />

      {msg && <Alert severity={msg.ok ? 'success' : 'error'} sx={{ mb: 2 }} onClose={() => setMsg(null)}>{msg.text}</Alert>}
      {j.errorSummary && <Alert severity={j.status === 'FAILED' ? 'error' : 'warning'} sx={{ mb: 2 }}>{j.errorSummary}</Alert>}
      {j.notices.map((t) => <Alert key={t} severity="info" sx={{ mb: 1 }}>{t}</Alert>)}
      {j.kind === 'TRANSACTIONS' && j.status === 'READY' && canWrite &&
        <MissingInstrumentsBanner jobId={jobId} version={version} onCreated={(text) => { setMsg({ ok: true, text }); refresh(); }} />}

      {(showSettings || j.status === 'NEEDS_MAPPING') && editable && j.headers.length > 0 &&
        <ImportSettingsCard key={`${j.id}-${version}`} job={j} onSaved={(next) => { setShowSettings(false); refresh(next); }} />}

      {j.kind === 'TRANSACTIONS' && j.status !== 'NEEDS_MAPPING' && j.status !== 'FAILED' && (
        <>
          <Grid container spacing={1.5} sx={{ mb: 2 }}>
            <Stat label="Rows read" value={j.totalRecords} />
            <Stat label="Ready to import" value={j.status === 'READY' ? j.validRecords : n('IMPORTED')} color="success.main" />
            <Stat label="Need a decision" value={j.pendingDecisions} color={j.pendingDecisions ? 'warning.main' : undefined} />
            <Stat label="Errors" value={n('INVALID')} color={n('INVALID') ? 'error.main' : undefined} />
            <Stat label="Already in ledger" value={n('DUPLICATE')} />
            <Stat label="Warnings" value={j.warningCount} />
          </Grid>
          {j.status === 'READY' && (
            <Alert severity="info" sx={{ mb: 2 }}>
              Rows with errors, duplicates and skipped rows are not imported. Importing is all-or-nothing: if any ready row is rejected by the
              ledger, nothing is saved and that row is marked so you can review it.
            </Alert>
          )}
          <RecordsTable job={j} version={version} onChanged={refresh} setMsg={setMsg} />
        </>
      )}
      {j.kind === 'HOLDINGS' && j.status === 'RECONCILED' && <ReconciliationTable jobId={jobId} version={version} canWrite={canWrite} />}

      <ConfirmDialog open={confirm === 'commit'} title={`Import ${j.validRecords} transactions?`} confirmLabel="Import"
                     message="Each row is posted through the same checks as a manual entry and holdings are recalculated. You can undo the whole import later; undone transactions are kept as reversed, never deleted."
                     onCancel={() => setConfirm(null)}
                     onConfirm={async () => { setConfirm(null); await act(() => api.post<ImportJob>(`/imports/${jobId}/commit`).then((r) => r.data), 'Import completed'); }} />
      <ConfirmDialog open={confirm === 'cancel'} title="Discard this upload?" confirmLabel="Discard"
                     message="The staged rows are not imported. The uploaded file is kept for the audit trail." onCancel={() => setConfirm(null)}
                     onConfirm={async () => { setConfirm(null); await act(() => api.post<ImportJob>(`/imports/${jobId}/cancel`).then((r) => r.data)); navigate('/imports'); }} />
      <ConfirmDialog open={confirm === 'reverse'} title="Undo this import?" confirmLabel="Undo import" danger requireReason
                     message="Every transaction created by this import is reversed (kept in history) and holdings are recalculated. If later transactions depend on them, for example a sale of imported shares, the undo is refused and nothing changes."
                     onCancel={() => setConfirm(null)}
                     onConfirm={async (reason) => { setConfirm(null); await act(() => api.post<ImportJob>(`/imports/${jobId}/reverse`, { reason }).then((r) => r.data), 'Import undone'); }} />
    </>
  );
}

function Stat({ label, value, color }: { label: string; value: number; color?: string }) {
  return (
    <Grid item xs={6} sm={4} md={2}>
      <Card sx={{ p: 1.5 }}>
        <Typography variant="body2" color="text.secondary">{label}</Typography>
        <Typography variant="h6" sx={{ color }}>{value}</Typography>
      </Card>
    </Grid>
  );
}

function RecordsTable({ job, version, onChanged, setMsg }: { job: ImportJob; version: number; onChanged: (j?: ImportJob) => void; setMsg: (m: { ok: boolean; text: string } | null) => void }) {
  const { canWrite } = useAuth();
  const [tab, setTab] = useState(job.pendingDecisions ? 2 : 0);
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(50);
  const [open, setOpen] = useState<number | null>(null);
  const [mapping, setMapping] = useState<MapRequest | null>(null);
  const statuses = TABS[tab].statuses;
  const rows = useApi(() => api.get<Page<ImportRecordView>>(`/imports/${job.id}/records`, {
    params: { status: statuses.length ? statuses : undefined, page, size }, paramsSerializer: { indexes: null },
  }).then((r) => r.data), [job.id, tab, page, size, version]);
  const decidable = job.status === 'READY' && canWrite;

  const decide = async (ids: number[], decision: 'IMPORT' | 'SKIP') => {
    try {
      const res = await api.post<ImportJob>(`/imports/${job.id}/decisions`, { decision, recordIds: ids });
      onChanged(res.data);
    } catch (e) {
      setMsg({ ok: false, text: errorMessage(e) });
    }
  };

  return (
    <Card>
      <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between" alignItems={{ md: 'center' }} sx={{ px: 1 }}>
        <Tabs value={tab} onChange={(_, v) => { setTab(v); setPage(0); }} variant="scrollable">
          {TABS.map((t) => <Tab key={t.label} label={t.label} />)}
        </Tabs>
        {tab === 2 && decidable && !!rows.data?.content.length && (
          <Stack direction="row" spacing={1} sx={{ p: 1 }}>
            <Button size="small" onClick={() => decide(rows.data!.content.map((r) => r.id), 'SKIP')}>Skip all shown</Button>
            <Button size="small" onClick={() => decide(rows.data!.content.map((r) => r.id), 'IMPORT')}>Import all shown</Button>
          </Stack>
        )}
      </Stack>
      {rows.loading && !rows.data ? <Loading /> : rows.error ? <ErrorState message={rows.error} onRetry={rows.reload} /> : !rows.data?.content.length ? (
        <EmptyState title="No rows here" />
      ) : (
        <>
          <TableContainer><Table size="small">
            <TableHead><TableRow>
              <TableCell padding="checkbox" /><TableCell>Line</TableCell><TableCell>Status</TableCell><TableCell>Date</TableCell><TableCell>Type</TableCell>
              <TableCell>Investment</TableCell><TableCell align="right">Qty</TableCell><TableCell align="right">Price</TableCell><TableCell align="right">Amount</TableCell>
              <TableCell>Member · account</TableCell><TableCell>Notes</TableCell><TableCell />
            </TableRow></TableHead>
            <TableBody>{rows.data.content.map((r) => {
              const nr = r.normalized;
              const req = mapRequestFor(r, job);
              const firstIssue = r.errors[0] ?? r.warnings[0];
              return (
                <Fragment key={r.id}>
                  <TableRow hover>
                    <TableCell padding="checkbox"><IconButton size="small" onClick={() => setOpen(open === r.id ? null : r.id)}>{open === r.id ? <ExpandLessIcon /> : <ExpandMoreIcon />}</IconButton></TableCell>
                    <TableCell>{r.rowNumber}</TableCell>
                    <TableCell><RowStatusChip status={r.status} />{r.decision && r.status === 'POSSIBLE_DUPLICATE' && <Chip size="small" sx={{ ml: 0.5 }} label={r.decision === 'IMPORT' ? 'Will import' : 'Will skip'} />}</TableCell>
                    <TableCell>{nr?.tradeDate ? formatDate(nr.tradeDate) : '—'}</TableCell>
                    <TableCell>{nr?.type ? humanize(nr.type) : '—'}</TableCell>
                    <TableCell>{nr?.instrumentLabel ?? '—'}</TableCell>
                    <TableCell align="right">{nr?.quantity != null ? formatQty(nr.quantity) : '—'}</TableCell>
                    <TableCell align="right">{nr?.price != null ? <Money value={nr.price} currency={nr.currency} /> : '—'}</TableCell>
                    <TableCell align="right">{nr?.grossAmount != null ? <Money value={nr.grossAmount} currency={nr.currency} /> : '—'}</TableCell>
                    <TableCell>{[nr?.memberLabel, nr?.accountLabel].filter(Boolean).join(' · ') || '—'}</TableCell>
                    <TableCell sx={{ maxWidth: 320 }}>
                      {firstIssue && <Typography variant="body2" color={r.errors.length ? 'error' : 'warning.main'} noWrap title={firstIssue.message}>{firstIssue.message}</Typography>}
                      {r.errors.length + r.warnings.length > 1 && <Typography variant="caption" color="text.secondary">+{r.errors.length + r.warnings.length - 1} more</Typography>}
                    </TableCell>
                    <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                      {decidable && req && <Button size="small" onClick={() => setMapping(req)}>Fix</Button>}
                      {decidable && r.status === 'POSSIBLE_DUPLICATE' && (<>
                        <Button size="small" disabled={r.decision === 'IMPORT'} onClick={() => decide([r.id], 'IMPORT')}>Import</Button>
                        <Button size="small" disabled={r.decision === 'SKIP'} onClick={() => decide([r.id], 'SKIP')}>Skip</Button>
                      </>)}
                      {decidable && (r.status === 'VALID' || r.status === 'WARNING') && <Button size="small" color="inherit" onClick={() => decide([r.id], 'SKIP')}>Skip</Button>}
                      {decidable && r.status === 'SKIPPED' && <Button size="small" onClick={() => decide([r.id], 'IMPORT')}>Include</Button>}
                    </TableCell>
                  </TableRow>
                  <TableRow>
                    <TableCell colSpan={12} sx={{ py: 0, borderBottom: open === r.id ? undefined : 'none' }}>
                      <Collapse in={open === r.id} unmountOnExit><RowDetail r={r} /></Collapse>
                    </TableCell>
                  </TableRow>
                </Fragment>);
            })}</TableBody>
          </Table></TableContainer>
          <TablePagination component="div" count={rows.data.totalElements} page={page} rowsPerPage={size} rowsPerPageOptions={[25, 50, 100, 200]}
                           onPageChange={(_, p) => setPage(p)} onRowsPerPageChange={(e) => { setSize(Number(e.target.value)); setPage(0); }} />
        </>
      )}
      {mapping && <MapValueDialog jobId={job.id} request={mapping} onClose={() => setMapping(null)}
                                  onSaved={() => { setMapping(null); onChanged(); setMsg({ ok: true, text: 'Mapping saved and rows checked again' }); }} />}
    </Card>
  );
}

function RowDetail({ r }: { r: ImportRecordView }) {
  return (
    <Box sx={{ py: 1.5 }}>
      <Grid container spacing={2}>
        <Grid item xs={12} md={6}>
          <Typography variant="subtitle2">Problems</Typography>
          {!r.errors.length && !r.warnings.length && <Typography variant="body2" color="text.secondary">None</Typography>}
          {r.errors.map((e, i) => <Typography key={`e${i}`} variant="body2" color="error">• {e.field ? `${e.field}: ` : ''}{e.message}</Typography>)}
          {r.warnings.map((w, i) => <Typography key={`w${i}`} variant="body2" color="warning.main">• {w.field ? `${w.field}: ` : ''}{w.message}</Typography>)}
          {r.duplicates.length > 0 && (<>
            <Typography variant="subtitle2" sx={{ mt: 1.5 }}>Matching ledger transactions</Typography>
            {r.duplicates.map((d) => (
              <Typography key={d.ledgerTransactionId} variant="body2">
                #{d.ledgerTransactionId} · {d.tradeDate ? formatDate(d.tradeDate) : ''} · {d.type ? humanize(d.type) : ''} · qty {formatQty(d.quantity)}
                {d.grossAmount != null ? ` · ${formatMoney(d.grossAmount)}` : ''}{d.externalReference ? ` · ref ${d.externalReference}` : ''}
                {d.source ? ` · ${humanize(d.source)}` : ''} ({d.matchType === 'EXTERNAL_REF' ? 'same reference' : `${Math.round(d.score * 100)}% similar`})
              </Typography>))}
          </>)}
          {r.ledgerTransactionId && <Typography variant="body2" sx={{ mt: 1 }}>Ledger transaction #{r.ledgerTransactionId}</Typography>}
        </Grid>
        <Grid item xs={12} md={6}>
          <Typography variant="subtitle2">As it appears in your file</Typography>
          <Table size="small">
            <TableBody>{Object.entries(r.raw).filter(([, v]) => v !== '').map(([k, v]) => (
              <TableRow key={k}><TableCell sx={{ color: 'text.secondary', width: '40%' }}>{k}</TableCell><TableCell>{v}</TableCell></TableRow>))}
            </TableBody>
          </Table>
        </Grid>
      </Grid>
    </Box>
  );
}

function ReconciliationTable({ jobId, version, canWrite }: { jobId: number; version: number; canWrite: boolean }) {
  const rows = useApi(() => api.get<ReconciliationRow[]>(`/imports/${jobId}/reconciliation`).then((r) => r.data), [jobId, version]);
  const [ack, setAck] = useState<ReconciliationRow | null>(null);
  if (rows.loading && !rows.data) return <Loading />;
  if (rows.error) return <ErrorState message={rows.error} onRetry={rows.reload} />;
  const data = rows.data ?? [];
  const problems = data.filter((r) => r.status !== 'MATCHED').length;
  return (
    <>
      <Alert severity={problems ? 'warning' : 'success'} sx={{ mb: 2 }}>
        {problems
          ? `${problems} position(s) differ from your ledger. Nothing has been changed: record the missing transactions or correct existing ones, then upload the statement again.`
          : 'Every position in the statement matches the ledger.'}
      </Alert>
      <Card>
        <TableContainer><Table size="small">
          <TableHead><TableRow>
            <TableCell>Investment</TableCell><TableCell>Member · account</TableCell><TableCell>Result</TableCell>
            <TableCell align="right">Statement qty</TableCell><TableCell align="right">Ledger qty</TableCell><TableCell align="right">Difference</TableCell>
            <TableCell align="right">Statement avg cost</TableCell><TableCell align="right">Ledger avg cost</TableCell><TableCell>Note</TableCell><TableCell />
          </TableRow></TableHead>
          <TableBody>{data.map((r) => (
            <TableRow key={r.id}>
              <TableCell>{r.instrumentLabel ?? '—'}{r.rowNumber ? <Typography variant="caption" color="text.secondary"> · line {r.rowNumber}</Typography> : null}</TableCell>
              <TableCell>{[r.memberName, r.accountName].filter(Boolean).join(' · ') || '—'}</TableCell>
              <TableCell><ReconStatusChip status={r.status} /></TableCell>
              <TableCell align="right">{formatQty(r.statementQuantity)}</TableCell>
              <TableCell align="right">{formatQty(r.ledgerQuantity)}</TableCell>
              <TableCell align="right" sx={{ color: r.difference ? 'error.main' : undefined }}>{r.difference != null ? formatQty(r.difference) : '—'}</TableCell>
              <TableCell align="right">{r.statementAvgCost != null ? formatMoney(r.statementAvgCost) : '—'}</TableCell>
              <TableCell align="right">{r.ledgerAvgCost != null ? formatMoney(r.ledgerAvgCost) : '—'}</TableCell>
              <TableCell sx={{ maxWidth: 240 }}>{r.resolutionNote ?? ''}</TableCell>
              <TableCell align="right">{canWrite && r.status !== 'MATCHED' && !r.acknowledgedAt && <Button size="small" onClick={() => setAck(r)}>Acknowledge</Button>}</TableCell>
            </TableRow>))}
          </TableBody>
        </Table></TableContainer>
      </Card>
      <ConfirmDialog open={!!ack} title="Acknowledge difference" confirmLabel="Save note" requireReason
                     message="Record why this difference is expected (for example: shares pledged, or bought before tracking started). The ledger is not changed."
                     onCancel={() => setAck(null)}
                     onConfirm={async (note) => { await api.post(`/imports/${jobId}/reconciliation/${ack!.id}/acknowledge`, { note }); setAck(null); rows.reload(); }} />
    </>
  );
}
