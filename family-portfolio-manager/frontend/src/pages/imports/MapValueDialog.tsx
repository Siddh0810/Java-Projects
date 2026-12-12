import { Alert, Button, Dialog, DialogActions, DialogContent, DialogContentText, DialogTitle, MenuItem, Stack, TextField } from '@mui/material';
import { useState } from 'react';
import { api, errorMessage } from '../../api/client';
import type { Account, FamilyMember, Instrument, TransactionType } from '../../api/types';
import type { MapRequest } from './importLogic';
import { CASH_TXN_TYPES as CASH, MF_TXN_TYPES, SECURITY_TXN_TYPES } from '../../api/types';
import { InstrumentPicker } from '../../components/InstrumentPicker';
import { InstrumentDialog } from '../InstrumentsPage';
import { humanize } from '../../utils/format';
import { useApi } from '../../utils/useApi';

const LINKED = new Set(['TRANSFER_IN', 'TRANSFER_OUT', 'MERGER', 'DEMERGER']);
const TYPES = Array.from(new Set<string>([...SECURITY_TXN_TYPES, ...MF_TXN_TYPES, ...CASH])).filter((t) => !LINKED.has(t)) as TransactionType[];


/**
 * "This value in my file means ..." — saved as a remembered mapping, then the import is validated
 * again so every row with the same value is fixed at once.
 */
export function MapValueDialog({ jobId, request, onClose, onSaved }: { jobId: number; request: MapRequest; onClose: () => void; onSaved: () => void }) {
  const members = useApi(() => request.type === 'MEMBER' ? api.get<FamilyMember[]>('/family-members').then((r) => r.data) : Promise.resolve([] as FamilyMember[]), [request.type]);
  const accounts = useApi(() => request.type === 'ACCOUNT' ? api.get<Account[]>('/accounts').then((r) => r.data) : Promise.resolve([] as Account[]), [request.type]);
  const [instrument, setInstrument] = useState<Instrument | null>(null);
  const [targetId, setTargetId] = useState<number | ''>('');
  const [targetType, setTargetType] = useState<TransactionType | ''>('');
  const [creating, setCreating] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const chosen = request.type === 'INSTRUMENT' ? instrument?.id : request.type === 'TRANSACTION_TYPE' ? targetType : targetId;
  const save = async () => {
    setBusy(true);
    setError(null);
    try {
      await api.post(`/imports/${jobId}/mappings`, {
        type: request.type, sourceValue: request.sourceValue,
        targetId: request.type === 'INSTRUMENT' ? instrument?.id : request.type === 'TRANSACTION_TYPE' ? null : targetId,
        targetType: request.type === 'TRANSACTION_TYPE' ? targetType : null,
      });
      await api.post(`/imports/${jobId}/revalidate`);
      onSaved();
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>What does “{request.display}” mean?</DialogTitle>
      <DialogContent>
        <DialogContentText sx={{ mb: 2 }}>
          The answer is remembered for future imports, and every row with this value is checked again.
        </DialogContentText>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        {request.type === 'INSTRUMENT' && (
          <Stack spacing={1}>
            <InstrumentPicker value={instrument} onChange={setInstrument} label="Matching instrument" />
            <Button size="small" sx={{ alignSelf: 'flex-start' }} onClick={() => setCreating(true)}>It is not in the list: add a new instrument</Button>
          </Stack>
        )}
        {request.type === 'MEMBER' && (
          <TextField select fullWidth label="Family member" value={targetId} onChange={(e) => setTargetId(Number(e.target.value))}>
            {(members.data ?? []).map((m) => <MenuItem key={m.id} value={m.id}>{m.fullName}</MenuItem>)}
          </TextField>
        )}
        {request.type === 'ACCOUNT' && (
          <TextField select fullWidth label="Account" value={targetId} onChange={(e) => setTargetId(Number(e.target.value))}>
            {(accounts.data ?? []).map((a) => <MenuItem key={a.id} value={a.id}>{a.name}</MenuItem>)}
          </TextField>
        )}
        {request.type === 'TRANSACTION_TYPE' && (
          <TextField select fullWidth label="Ledger transaction type" value={targetType} onChange={(e) => setTargetType(e.target.value as TransactionType)}
                     helperText="Buy/sell on a mutual fund is recorded as the matching mutual fund type automatically">
            {TYPES.map((t) => <MenuItem key={t} value={t}>{humanize(t)}</MenuItem>)}
          </TextField>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!chosen || busy} onClick={save}>{busy ? 'Saving…' : 'Save and re-check'}</Button>
      </DialogActions>
      {creating && <InstrumentDialog instrument={null} onClose={() => setCreating(false)} onSaved={(i) => { setCreating(false); setInstrument(i); }} />}
    </Dialog>
  );
}
