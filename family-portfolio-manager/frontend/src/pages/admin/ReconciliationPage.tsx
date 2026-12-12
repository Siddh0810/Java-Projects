import { Alert, Button, Card, Stack, Table, TableBody, TableCell, TableContainer, TableHead, TableRow } from '@mui/material';
import { useState } from 'react';
import { api, errorMessage } from '../../api/client';
import type { Mismatch } from '../../api/types';
import { ConfirmDialog } from '../../components/ConfirmDialog';
import { PageHeader } from '../../components/PageHeader';
import { EmptyState, ErrorState, Loading } from '../../components/States';
import { useApi } from '../../utils/useApi';

export default function ReconciliationPage() {
  const check = useApi(() => api.get<Mismatch[]>('/admin/holdings/reconciliation').then((r) => r.data), []);
  const [confirm, setConfirm] = useState(false);
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  return (
    <>
      <PageHeader title="Ledger reconciliation" subtitle="Compares stored holdings with a fresh replay of every ledger transaction"
                  actions={<Stack direction="row" spacing={1}>
                    <Button onClick={check.reload}>Re-run check</Button>
                    <Button variant="contained" onClick={() => setConfirm(true)}>Rebuild holdings from ledger</Button>
                  </Stack>} />
      {msg && <Alert severity={msg.ok ? 'success' : 'error'} sx={{ mb: 2 }} onClose={() => setMsg(null)}>{msg.text}</Alert>}
      <Card>
        {check.loading ? <Loading /> : check.error ? <ErrorState message={check.error} onRetry={check.reload} /> : !check.data?.length ? (
          <EmptyState title="Everything reconciles" hint="Stored holdings, cost basis, realized P&L and income match the transaction ledger exactly." />
        ) : (
          <TableContainer><Table size="small">
            <TableHead><TableRow><TableCell>Member</TableCell><TableCell>Account</TableCell><TableCell>Instrument</TableCell><TableCell>Field</TableCell>
              <TableCell align="right">Stored</TableCell><TableCell align="right">Recalculated</TableCell><TableCell>Detail</TableCell></TableRow></TableHead>
            <TableBody>{check.data.map((m, i) => (
              <TableRow key={i}><TableCell>#{m.key.memberId}</TableCell><TableCell>#{m.key.accountId}</TableCell><TableCell>#{m.key.instrumentId}</TableCell>
                <TableCell>{m.field}</TableCell><TableCell align="right">{m.stored ?? '—'}</TableCell><TableCell align="right">{m.recalculated ?? '—'}</TableCell><TableCell>{m.detail}</TableCell></TableRow>))}
            </TableBody>
          </Table></TableContainer>
        )}
      </Card>
      <ConfirmDialog open={confirm} title="Rebuild all holdings?" confirmLabel="Rebuild"
                     message="Holdings, lots and realized P&L are re-derived from the ledger. Transactions themselves are never changed. If any position's ledger is inconsistent the rebuild is rolled back and the error is shown."
                     onCancel={() => setConfirm(false)}
                     onConfirm={async () => {
                       try { const r = await api.post('/admin/holdings/rebuild'); setMsg({ ok: true, text: `Rebuilt ${r.data.positionsRebuilt} positions` }); check.reload(); }
                       catch (e) { setMsg({ ok: false, text: errorMessage(e) }); }
                       setConfirm(false);
                     }} />
    </>
  );
}
