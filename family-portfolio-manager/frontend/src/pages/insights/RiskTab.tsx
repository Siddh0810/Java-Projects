import { Alert, Stack, Table, TableBody, TableCell, TableContainer, TableHead, TableRow, Tooltip, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { RiskMetrics, RiskView } from '../../api/types';
import { Money } from '../../components/Money';
import { EmptyState, ErrorState, Loading } from '../../components/States';
import { formatPct } from '../../utils/format';
import { useApi } from '../../utils/useApi';
import { Notes, Section, Stat, pct, scoped } from './shared';

function Signed({ v }: { v?: number | null }) {
  if (v === undefined || v === null) return <>—</>;
  return <Typography component="span" variant="body2" sx={{ color: v < 0 ? 'error.main' : v > 0 ? 'success.main' : undefined, fontVariantNumeric: 'tabular-nums' }}>
    {v < 0 ? '▼ ' : v > 0 ? '▲ ' : ''}{formatPct(v)}
  </Typography>;
}

function Missing({ m }: { m: RiskMetrics }) {
  return <Tooltip title={m.note ?? ''}><Typography component="span" variant="body2" color="text.secondary">{m.reliable || m.points < 2 ? 'not enough history' : 'check prices'}</Typography></Tooltip>;
}

export function RiskTab({ scope }: { scope: number[] }) {
  const r = useApi(() => api.get<RiskView>('/insights/risk', scoped(scope)).then((x) => x.data), [scope.join()]);
  if (r.loading && !r.data) return <Loading />;
  if (r.error || !r.data) return <ErrorState message={r.error ?? 'Unavailable'} onRetry={r.reload} />;
  const v = r.data;
  const b = v.benchmark;

  return (
    <Section title="Risk and returns" subtitle="How each holding has moved over the last year, from the prices on record, next to the market.">
      <Stack direction="row" sx={{ flexWrap: 'wrap', gap: 1.5, mb: 2 }}>
        <Stat label="Your holdings, last 1 year" value={<Signed v={v.weightedReturn1yPct} />} hint={`covers ${pct(v.weightedCoveragePct, 0)} of value`} />
        {v.benchmarkName && <Stat label={`${v.benchmarkName}, last 1 year`} value={<Signed v={b?.return1yPct} />} hint={b?.volatility1yPct !== undefined ? `volatility ${pct(b.volatility1yPct, 1)}` : undefined} />}
      </Stack>
      {!v.holdings.length ? <EmptyState title="No priced holdings" /> : (
        <TableContainer><Table size="small" aria-label="Risk by holding">
          <TableHead><TableRow>
            <TableCell>Holding</TableCell><TableCell align="right">Value</TableCell><TableCell align="right">1 year</TableCell>
            <TableCell align="right">vs market</TableCell><TableCell align="right">3 years a year</TableCell><TableCell align="right">Volatility</TableCell>
            <TableCell align="right">Worst fall</TableCell><TableCell align="right">Beta</TableCell>
          </TableRow></TableHead>
          <TableBody>{v.holdings.map((h) => {
            const m = h.metrics;
            const has = m.reliable && m.return1yPct !== undefined;
            return (
              <TableRow key={h.instrumentId}>
                <TableCell>{h.name}<Typography variant="caption" display="block" color="text.secondary">{pct(h.weightPct, 1)} of value</Typography></TableCell>
                <TableCell align="right"><Money value={h.value} /></TableCell>
                <TableCell align="right">{has ? <Signed v={m.return1yPct} /> : <Missing m={m} />}</TableCell>
                <TableCell align="right"><Signed v={h.excess1yPct} /></TableCell>
                <TableCell align="right"><Signed v={m.cagr3yPct} /></TableCell>
                <TableCell align="right">{pct(m.volatility1yPct, 1)}</TableCell>
                <TableCell align="right">{m.maxDrawdown1yPct === undefined ? '—' : <Signed v={m.maxDrawdown1yPct} />}</TableCell>
                <TableCell align="right">{m.beta1y ?? '—'}</TableCell>
              </TableRow>
            );
          })}</TableBody>
        </Table></TableContainer>
      )}
      {v.holdings.some((h) => !h.metrics.reliable && h.metrics.points >= 2) && (
        <Alert severity="warning" sx={{ mt: 2 }}>Some prices jump in a way that looks like a split or bonus that is not recorded. Record it in Transactions and the figures will appear.</Alert>
      )}
      <Notes notes={v.notes} />
    </Section>
  );
}
