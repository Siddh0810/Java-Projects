import { Alert, Stack, Table, TableBody, TableCell, TableContainer, TableHead, TableRow, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { TaxResult, TaxView } from '../../api/types';
import { Money } from '../../components/Money';
import { EmptyState, ErrorState, Loading } from '../../components/States';
import { formatDate, formatQty } from '../../utils/format';
import { useApi } from '../../utils/useApi';
import { Notes, Section, Stat, scoped } from './shared';

export function TaxTab({ scope }: { scope: number[] }) {
  const t = useApi(() => api.get<TaxView>('/insights/tax', scoped(scope)).then((r) => r.data), [scope.join()]);
  if (t.loading && !t.data) return <Loading />;
  if (t.error || !t.data) return <ErrorState message={t.error ?? 'Unavailable'} onRetry={t.reload} />;
  const v = t.data;
  return (
    <>
      <Alert severity="info" sx={{ mb: 2 }}>
        Each person can make up to ₹1,25,000 of long-term gains on shares and equity funds tax-free every financial year ({v.financialYear}).
        Selling and buying back uses that allowance and raises your cost for later. Check with your tax adviser before acting.
      </Alert>
      {!v.members.length && <EmptyState title="No one to show" hint="Pick family members with investments." />}
      {v.members.map((m) => <MemberTax key={m.memberId} name={m.memberName} r={m.result} />)}
      <Notes notes={v.notes} />
      <Typography variant="caption" color="text.secondary">Prices as on {formatDate(v.asOf)}.</Typography>
    </>
  );
}

function MemberTax({ name, r }: { name: string; r: TaxResult }) {
  return (
    <Section title={name}>
      <Stack direction="row" sx={{ flexWrap: 'wrap', gap: 1.5, mb: 2 }}>
        <Stat label="Long-term gains booked this year" value={<Money value={r.realizedEquityLtcg} />} />
        <Stat label="Tax-free allowance left" value={<Money value={r.exemptionLeft} />} hint={`of ${'₹1,25,000'}`} />
        <Stat label="Tax saved by using it, up to" value={<Money value={r.taxAvoidedUpTo} />} hint="at 12.5%" />
      </Stack>
      {r.suggestions.length ? (
        <>
          <Typography variant="subtitle2" gutterBottom>Could sell and buy back to use the allowance</Typography>
          <TableContainer><Table size="small" aria-label={`Suggestions for ${name}`}>
            <TableHead><TableRow><TableCell>Holding</TableCell><TableCell align="right">Units</TableCell><TableCell align="right">Sale value</TableCell>
              <TableCell align="right">Long-term gain</TableCell><TableCell>Note</TableCell></TableRow></TableHead>
            <TableBody>{r.suggestions.map((s) => (
              <TableRow key={s.holdingId}>
                <TableCell>{s.name}</TableCell>
                <TableCell align="right">{formatQty(s.units)}</TableCell>
                <TableCell align="right"><Money value={s.saleValue} /></TableCell>
                <TableCell align="right"><Money value={s.gain} /></TableCell>
                <TableCell>{s.note ?? ''}</TableCell>
              </TableRow>
            ))}</TableBody>
          </Table></TableContainer>
        </>
      ) : (
        <Typography variant="body2" color="text.secondary">
          {r.exemptionLeft > 0 ? 'No long-term gains to book right now.' : 'The allowance for this year is already used.'}
        </Typography>
      )}
      {r.losses.length > 0 && (
        <>
          <Typography variant="subtitle2" sx={{ mt: 2 }} gutterBottom>Holdings at a loss (selling could offset gains)</Typography>
          <TableContainer><Table size="small" aria-label={`Losses for ${name}`}>
            <TableHead><TableRow><TableCell>Holding</TableCell><TableCell align="right">Loss</TableCell><TableCell>Oldest units</TableCell></TableRow></TableHead>
            <TableBody>{r.losses.map((l) => (
              <TableRow key={l.holdingId}>
                <TableCell>{l.name}</TableCell>
                <TableCell align="right"><Money value={l.loss} /></TableCell>
                <TableCell>{l.firstLotTerm === 'LONG_TERM' ? 'Long term' : 'Short term'}</TableCell>
              </TableRow>
            ))}</TableBody>
          </Table></TableContainer>
        </>
      )}
      {r.flags.length > 0 && <Notes notes={r.flags} />}
    </Section>
  );
}
