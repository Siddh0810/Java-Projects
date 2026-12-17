import { Alert, Box, Button, Card, CardContent, Checkbox, FormControlLabel, MenuItem, Stack, Table, TableBody, TableCell, TableHead,
  TableRow, TextField, Typography } from '@mui/material';
import { useState } from 'react';
import { api, errorMessage } from '../../api/client';
import type { DemergerCandidate, DemergerResult } from '../../api/types';
import { useAuth } from '../../auth/AuthContext';
import { ConfirmDialog } from '../../components/ConfirmDialog';
import { formatDate, formatMoney, formatQty } from '../../utils/format';
import { useApi } from '../../utils/useApi';

/**
 * Demerger shares that a broker report imported as purchases dated with the parent's purchase.
 * Recording the demerger on its real date makes history exact; nothing changes until confirmed.
 */
export function DemergerReview() {
  const { canWrite } = useAuth();
  const list = useApi(() => api.get<DemergerCandidate[]>('/corporate-actions/demerger-review').then((r) => r.data), []);
  const [done, setDone] = useState<string | null>(null);
  if (!canWrite || !list.data?.length) return done ? <Alert severity="success" sx={{ mb: 2 }} onClose={() => setDone(null)}>{done}</Alert> : null;
  return (
    <Box sx={{ mb: 3 }}>
      {done && <Alert severity="success" sx={{ mb: 2 }} onClose={() => setDone(null)}>{done}</Alert>}
      <Typography variant="h6">Demergers to record</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
        These shares came from demergers, but the broker report dated them with the original purchase of the parent company, so past
        values are incomplete until they started trading. Enter each demerger's date to record it properly: the parent purchase gets its
        full original cost back, the demerger moves the same cost to the new shares on that date, and the placeholder purchases are reversed.
        They are found from the broker's own labels and from purchases dated before the shares ever traded (this needs price history,
        Platform → Market Data).
      </Typography>
      {list.data.map((c) => (
        <CandidateCard key={`${c.familyMemberId}-${c.accountId}-${c.suggestedParentId ?? c.children[0].instrumentId}`} c={c}
                       onRecorded={(text) => { setDone(text); list.reload(); }} />
      ))}
    </Box>
  );
}

function CandidateCard({ c, onRecorded }: { c: DemergerCandidate; onRecorded: (text: string) => void }) {
  const [parentId, setParentId] = useState<number | ''>(c.suggestedParentId ?? '');
  const [children, setChildren] = useState<number[]>(c.children.map((x) => x.instrumentId));
  const [date, setDate] = useState('');
  const [preview, setPreview] = useState<DemergerResult | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [confirm, setConfirm] = useState(false);
  const latestPurchase = c.children.flatMap((x) => x.purchaseDates).sort().at(-1);
  const firstTraded = c.children.map((x) => x.firstPriceDate).filter(Boolean).sort()[0];
  const body = { familyMemberId: c.familyMemberId, accountId: c.accountId, parentInstrumentId: parentId || null, childInstrumentIds: children, demergerDate: date };
  const ready = !!parentId && children.length > 0 && !!date;

  const run = async (record: boolean) => {
    setBusy(true);
    setError(null);
    try {
      const r = await api.post<DemergerResult>(`/corporate-actions/demerger-review${record ? '' : '/preview'}`, body);
      if (record) onRecorded(`Demerger of ${r.data.parentLabel} recorded on ${formatDate(date)}: ${r.data.parentPurchasesCorrected} purchase(s) corrected, `
        + `${r.data.children.length} new holding(s) carried from the parent. Past values are recalculated automatically.`);
      else setPreview(r.data);
    } catch (e) {
      setError(errorMessage(e));
      setPreview(null);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Card variant="outlined" sx={{ mb: 2 }}>
      <CardContent>
        <Typography variant="subtitle2" color="text.secondary">{c.memberName} · {c.accountName}</Typography>
        <Stack direction={{ xs: 'column', md: 'row' }} spacing={2} sx={{ mt: 1.5 }} alignItems={{ md: 'flex-start' }}>
          <TextField select label="Parent company" value={parentId} sx={{ minWidth: 260 }}
                     onChange={(e) => { setParentId(Number(e.target.value)); setPreview(null); }}
                     helperText={c.parentOptions.length ? (c.suggestedParentId ? 'Found from matching purchase dates' : 'Several holdings match the purchase dates: choose the parent')
                       : 'No holding has purchases on the same dates'}>
            {c.parentOptions.map((o) => <MenuItem key={o.instrumentId} value={o.instrumentId}>{o.label}</MenuItem>)}
          </TextField>
          <TextField type="date" label="Demerger date" InputLabelProps={{ shrink: true }} value={date}
                     inputProps={{ min: latestPurchase, max: new Date().toISOString().slice(0, 10) }}
                     onChange={(e) => { setDate(e.target.value); setPreview(null); }} sx={{ minWidth: 200 }}
                     helperText={`The effective/record date from the company's announcement${firstTraded ? `; it is before the new shares first traded (${formatDate(firstTraded)})` : ''}.`} />
        </Stack>
        <Typography variant="subtitle2" sx={{ mt: 2 }}>New companies</Typography>
        {c.children.map((x) => (
          <FormControlLabel key={x.instrumentId} sx={{ display: 'flex' }}
                            control={<Checkbox checked={children.includes(x.instrumentId)}
                                               onChange={(e) => { setChildren((s) => e.target.checked ? [...s, x.instrumentId] : s.filter((i) => i !== x.instrumentId)); setPreview(null); }} />}
                            label={<span>{x.label} · {formatQty(x.quantity)} shares · cost {formatMoney(x.cost)} · dated {x.purchaseDates.map((d) => formatDate(d)).join(', ')}
                              {x.firstPriceDate && <Typography component="span" variant="caption" color="text.secondary"> · first traded {formatDate(x.firstPriceDate)}</Typography>}</span>} />
        ))}
        {error && <Alert severity="error" sx={{ mt: 1 }}>{error}</Alert>}
        {preview && (
          <Box sx={{ mt: 2 }}>
            <Typography variant="subtitle2">Preview (nothing saved yet)</Typography>
            <Typography variant="body2" sx={{ mb: 1 }}>
              {preview.parentLabel}: {preview.parentPurchasesCorrected} purchase(s) corrected, {formatMoney(preview.costAddedToParent)} of cost restored.
              Cost held on {formatDate(date)}: {formatMoney(preview.parentCostOnDemergerDateBefore)} before the demerger, {formatMoney(preview.parentCostAfter)} now.
            </Typography>
            <Table size="small">
              <TableHead><TableRow><TableCell>New company</TableCell><TableCell align="right">Shares</TableCell><TableCell align="right">Share of parent cost</TableCell>
                <TableCell align="right">Imported cost</TableCell><TableCell align="right">Cost after demerger</TableCell></TableRow></TableHead>
              <TableBody>{preview.children.map((x) => (
                <TableRow key={x.instrumentId}>
                  <TableCell>{x.label}</TableCell><TableCell align="right">{formatQty(x.quantity)}</TableCell>
                  <TableCell align="right">{(Number(x.costApportionPct) * 100).toFixed(4)}%</TableCell>
                  <TableCell align="right">{formatMoney(x.placeholderCost)}</TableCell><TableCell align="right">{formatMoney(x.costAfter)}</TableCell>
                </TableRow>))}
              </TableBody>
            </Table>
            {preview.notes.map((n) => <Typography key={n} variant="caption" color="text.secondary" display="block">• {n}</Typography>)}
          </Box>
        )}
        <Stack direction="row" spacing={1} sx={{ mt: 2 }}>
          <Button variant="outlined" disabled={!ready || busy} onClick={() => run(false)}>{busy && !preview ? 'Checking…' : 'Preview'}</Button>
          <Button variant="contained" disabled={!ready || !preview || busy} onClick={() => setConfirm(true)}>Record demerger</Button>
        </Stack>
      </CardContent>
      <ConfirmDialog open={confirm} title="Record this demerger?" confirmLabel="Record"
                     message="The parent purchases are corrected (originals kept in their history), the demerger is recorded on the date you entered, and the imported placeholder purchases are reversed. You can reverse the demerger later if the date was wrong."
                     onCancel={() => setConfirm(false)} onConfirm={async () => { setConfirm(false); await run(true); }} />
    </Card>
  );
}
