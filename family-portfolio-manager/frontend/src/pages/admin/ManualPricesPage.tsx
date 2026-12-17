import { Alert, Button, Card, CardContent, Grid, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material';
import { useState } from 'react';
import { api, errorMessage } from '../../api/client';
import type { DataQuality, Instrument } from '../../api/types';
import { InstrumentPicker } from '../../components/InstrumentPicker';
import { Money } from '../../components/Money';
import { PageHeader } from '../../components/PageHeader';
import { QualityChip } from '../../components/QualityChip';
import { formatDate, isoDate } from '../../utils/format';
import { useApi } from '../../utils/useApi';
import { useAuth } from '../../auth/AuthContext';

interface PriceRow { instrumentId: number; priceDate: string; price: number; currency: string; quality: DataQuality; effectiveQuality: DataQuality; provider: string; fetchedAt: string }
const today = () => isoDate();

export default function ManualPricesPage() {
  const [instrument, setInstrument] = useState<Instrument | null>(null);
  const [date, setDate] = useState(today());
  const [price, setPrice] = useState('');
  const [fxCcy, setFxCcy] = useState('USD');
  const [fxDate, setFxDate] = useState(today());
  const [fxRate, setFxRate] = useState('');
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const { isPlatformAdmin } = useAuth();
  const history = useApi(() => instrument ? api.get<PriceRow[]>(`/market-data/prices/${instrument.id}`).then((r) => r.data) : Promise.resolve([]), [instrument?.id]);

  return (
    <>
      <PageHeader title="Manual Prices" subtitle="For assets no market data provider covers (fixed deposits, unlisted shares...) or when a provider is not configured" />
      <Alert severity="info" sx={{ mb: 2 }}>
        Manual values are stored with source MANUAL and shown as such everywhere. They are never presented as live market prices.
        {!isPlatformAdmin && ' Prices are shared by every family on this app, so you can set one only for a security that no other family holds or watches.'}
      </Alert>
      {msg && <Alert severity={msg.ok ? 'success' : 'error'} sx={{ mb: 2 }} onClose={() => setMsg(null)}>{msg.text}</Alert>}
      <Grid container spacing={2}>
        <Grid item xs={12} md={7}>
          <Card><CardContent>
            <Typography variant="h6" gutterBottom>Price / NAV</Typography>
            <Stack spacing={2}>
              <InstrumentPicker value={instrument} onChange={setInstrument} />
              <Stack direction="row" spacing={2}>
                <TextField type="date" label="As of" InputLabelProps={{ shrink: true }} inputProps={{ max: today() }} value={date} onChange={(e) => setDate(e.target.value)} />
                <TextField label={`Price${instrument ? ` (${instrument.currency})` : ''}`} value={price} onChange={(e) => setPrice(e.target.value)} />
                <Button variant="contained" disabled={!instrument || !(Number(price) > 0)} onClick={async () => {
                  try {
                    await api.post('/market-data/manual-prices', { instrumentId: instrument!.id, priceDate: date, price });
                    setMsg({ ok: true, text: 'Price saved' }); setPrice(''); history.reload();
                  } catch (e) { setMsg({ ok: false, text: errorMessage(e) }); }
                }}>Save</Button>
              </Stack>
              {instrument && (
                <Table size="small">
                  <TableHead><TableRow><TableCell>Date</TableCell><TableCell align="right">Price</TableCell><TableCell>Source</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
                  <TableBody>
                    {history.data?.slice(0, 20).map((p) => (
                      <TableRow key={`${p.priceDate}-${p.provider}`}>
                        <TableCell>{formatDate(p.priceDate)}</TableCell><TableCell align="right"><Money value={p.price} currency={p.currency} /></TableCell>
                        <TableCell>{p.provider}</TableCell><TableCell><QualityChip quality={p.effectiveQuality} date={p.priceDate} provider={p.provider} /></TableCell>
                      </TableRow>))}
                    {!history.data?.length && <TableRow><TableCell colSpan={4}>No prices recorded</TableCell></TableRow>}
                  </TableBody>
                </Table>
              )}
            </Stack>
          </CardContent></Card>
        </Grid>
        {isPlatformAdmin && <Grid item xs={12} md={5}>
          <Card><CardContent>
            <Typography variant="h6" gutterBottom>Exchange rate to INR</Typography>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>Needed to value foreign-currency holdings. Without a rate they are reported as unvalued.</Typography>
            <Stack spacing={2}>
              <Stack direction="row" spacing={2}>
                <TextField label="Currency" value={fxCcy} onChange={(e) => setFxCcy(e.target.value.toUpperCase())} inputProps={{ maxLength: 3 }} sx={{ width: 100 }} />
                <TextField type="date" label="Date" InputLabelProps={{ shrink: true }} value={fxDate} onChange={(e) => setFxDate(e.target.value)} />
              </Stack>
              <Stack direction="row" spacing={2}>
                <TextField label={`1 ${fxCcy} = ? INR`} value={fxRate} onChange={(e) => setFxRate(e.target.value)} />
                <Button variant="contained" disabled={!/^[A-Z]{3}$/.test(fxCcy) || !(Number(fxRate) > 0)} onClick={async () => {
                  try { await api.post('/market-data/manual-fx-rates', { fromCurrency: fxCcy, rateDate: fxDate, rate: fxRate }); setMsg({ ok: true, text: 'Exchange rate saved' }); setFxRate(''); }
                  catch (e) { setMsg({ ok: false, text: errorMessage(e) }); }
                }}>Save</Button>
              </Stack>
            </Stack>
          </CardContent></Card>
        </Grid>}
      </Grid>
    </>
  );
}
