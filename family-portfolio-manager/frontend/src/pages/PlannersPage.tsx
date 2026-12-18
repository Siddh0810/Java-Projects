import { Alert, Box, Button, Chip, InputAdornment, MenuItem, Slider, Stack, Tab, Table, TableBody, TableCell, TableContainer,
  TableHead, TableRow, Tabs, TextField, Typography } from '@mui/material';
import { useEffect, useState } from 'react';
import { Navigate, useNavigate, useParams } from 'react-router-dom';
import { api, errorMessage } from '../api/client';
import type { FamilyMember } from '../api/types';
import { MemberScope } from '../components/MemberScope';
import { Money } from '../components/Money';
import { PageHeader } from '../components/PageHeader';
import { EmptyState, ErrorState, Loading } from '../components/States';
import { humanize } from '../utils/format';
import { useApi } from '../utils/useApi';
import { Notes, Section, Stat, scoped } from './insights/shared';

// ---- API shapes ----
type AssetClass = 'EQUITY' | 'DEBT' | 'HYBRID' | 'GOLD' | 'REAL_ESTATE' | 'CASH' | 'OTHER';
type GoalStatus = 'ON_TRACK' | 'BEHIND' | 'DUE' | 'NO_INVESTMENTS';
export interface WhatIf {
  classes: { assetClass: AssetClass; before: number; fallPct: number; after: number }[]; netWorthBefore: number; netWorthAfter: number; change: number;
  goals: { id: number; name: string; corpusBefore: number; corpusAfter: number; fundedBefore: number; fundedAfter: number; statusBefore: GoalStatus; statusAfter: GoalStatus; extraSipAfter: number }[];
  notes: string[];
}
export interface LoanItem { id: number; name: string; memberName: string; category: string; outstanding?: number; interestRatePct?: number; emi?: number }
interface LoanRun { months: number; totalInterest: number; paysOff: boolean }
export interface LoanPlan {
  result: { without: LoanRun; with: LoanRun; interestSaved: number; monthsSaved: number; investedInstead: number; investGain: number; better: 'PREPAY' | 'INVEST' | 'EMI_TOO_LOW' };
  notes: string[];
}
interface RetirementResult {
  yearsToRetire: number; yearsInRetirement: number; monthlyExpenseAtRetirement: number; corpusNeeded: number; projectedCorpus: number; shortfall: number;
  extraMonthlySip: number; lastsYears: number; lastsForLife: boolean;
}
export interface RetirementPlan { plan: RetirementResult; retireEarlier?: RetirementResult; retireLater?: RetirementResult; notes: string[] }

const TABS = [
  { key: 'what-if', label: 'What if' },
  { key: 'loans', label: 'Loans' },
  { key: 'retirement', label: 'Retirement' },
] as const;

const STATUS: Record<GoalStatus, { label: string; color: 'success' | 'warning' | 'info' | 'default' }> = {
  ON_TRACK: { label: 'On track', color: 'success' }, BEHIND: { label: 'Behind', color: 'warning' }, DUE: { label: 'Due', color: 'info' }, NO_INVESTMENTS: { label: 'Nothing set aside', color: 'default' },
};

function years(months: number) {
  const y = Math.floor(months / 12), m = months % 12;
  return [y ? `${y} yr` : '', m ? `${m} mo` : ''].filter(Boolean).join(' ') || '0 mo';
}

/** Planners on your own figures: market falls, loan prepayment and retirement. Calculations only, never advice. */
export default function PlannersPage() {
  const { tab = 'what-if' } = useParams();
  const navigate = useNavigate();
  const [scope, setScope] = useState<number[]>([]);
  const members = useApi(() => api.get<FamilyMember[]>('/family-members').then((r) => r.data), []);
  const current = TABS.find((t) => t.key === tab);
  if (!current) return <Navigate to="/planners" replace />;
  return (
    <>
      <PageHeader title="Planners" subtitle="Try out what-ifs on your own figures. Estimates to help you think, not advice."
                  actions={members.data && <MemberScope members={members.data} value={scope} onChange={setScope} />} />
      <Box sx={{ borderBottom: 1, borderColor: 'divider', mb: 2 }}>
        <Tabs value={current.key} onChange={(_, v) => navigate(`/planners/${v}`)} variant="scrollable" allowScrollButtonsMobile>
          {TABS.map((t) => <Tab key={t.key} value={t.key} label={t.label} />)}
        </Tabs>
      </Box>
      {current.key === 'what-if' && <WhatIfTab scope={scope} />}
      {current.key === 'loans' && <LoansTab scope={scope} />}
      {current.key === 'retirement' && <RetirementTab scope={scope} />}
    </>
  );
}

// ---------------------------------------------------------------- what if

function WhatIfTab({ scope }: { scope: number[] }) {
  const [falls, setFalls] = useState({ equity: 20, debt: 0, gold: 0, realEstate: 0 });
  const [applied, setApplied] = useState(falls);
  useEffect(() => { const t = setTimeout(() => setApplied(falls), 350); return () => clearTimeout(t); }, [falls]);
  const w = useApi(() => api.get<WhatIf>('/planners/what-if', scoped(scope, applied)).then((r) => r.data), [scope.join(), JSON.stringify(applied)]);
  const slider = (k: keyof typeof falls, label: string) => (
    <Box sx={{ flex: '1 1 200px', px: 1 }}>
      <Typography id={`fall-${k}`} variant="body2">{label}: <strong>{falls[k] > 0 ? `falls ${falls[k]}%` : falls[k] < 0 ? `rises ${-falls[k]}%` : 'no change'}</strong></Typography>
      <Slider aria-labelledby={`fall-${k}`} value={falls[k]} min={-30} max={60} step={5} marks={[{ value: 0, label: '0' }]}
              onChange={(_, v) => setFalls({ ...falls, [k]: v as number })} />
    </Box>
  );
  return (
    <>
      <Section title="If markets move" subtitle="Move the sliders to see a sudden fall (or rise) applied to today's values.">
        <Stack direction="row" sx={{ flexWrap: 'wrap', gap: 2, mb: 1 }}>
          {slider('equity', 'Shares and equity funds')}{slider('debt', 'Debt and deposits')}{slider('gold', 'Gold')}{slider('realEstate', 'Property')}
        </Stack>
        {w.loading && !w.data ? <Loading /> : w.error ? <ErrorState message={w.error} onRetry={w.reload} /> : w.data && (
          <>
            <Stack direction="row" sx={{ flexWrap: 'wrap', gap: 1.5, mb: 2 }}>
              <Stat label="Net worth now" value={<Money value={w.data.netWorthBefore} />} />
              <Stat label="After the move" value={<Money value={w.data.netWorthAfter} />} />
              <Stat label="Change" value={<Typography component="span" variant="h6" color={w.data.change < 0 ? 'error.main' : 'success.main'}><Money value={w.data.change} /></Typography>} />
            </Stack>
            <TableContainer><Table size="small" aria-label="By type of asset">
              <TableHead><TableRow><TableCell>Type</TableCell><TableCell align="right">Now</TableCell><TableCell align="right">After</TableCell></TableRow></TableHead>
              <TableBody>{w.data.classes.map((c) => (
                <TableRow key={c.assetClass}><TableCell>{humanize(c.assetClass)}</TableCell><TableCell align="right"><Money value={c.before} /></TableCell>
                  <TableCell align="right"><Money value={c.after} /></TableCell></TableRow>
              ))}</TableBody>
            </Table></TableContainer>
          </>
        )}
      </Section>
      {w.data && w.data.goals.length > 0 && (
        <Section title="Your goals after the move">
          <TableContainer><Table size="small" aria-label="Goals after the move">
            <TableHead><TableRow><TableCell>Goal</TableCell><TableCell align="right">Set aside</TableCell><TableCell>Now</TableCell><TableCell>After</TableCell>
              <TableCell align="right">Extra SIP needed after</TableCell></TableRow></TableHead>
            <TableBody>{w.data.goals.map((g) => (
              <TableRow key={g.id}>
                <TableCell>{g.name}</TableCell>
                <TableCell align="right"><Money value={g.corpusBefore} /> → <Money value={g.corpusAfter} /></TableCell>
                <TableCell><Chip size="small" label={STATUS[g.statusBefore].label} color={STATUS[g.statusBefore].color} /></TableCell>
                <TableCell><Chip size="small" label={STATUS[g.statusAfter].label} color={STATUS[g.statusAfter].color} /></TableCell>
                <TableCell align="right"><Money value={g.extraSipAfter} /></TableCell>
              </TableRow>
            ))}</TableBody>
          </Table></TableContainer>
        </Section>
      )}
      {w.data && <Notes notes={w.data.notes} />}
    </>
  );
}

// ---------------------------------------------------------------- loans

function LoansTab({ scope }: { scope: number[] }) {
  const loans = useApi(() => api.get<LoanItem[]>('/planners/loans', scoped(scope)).then((r) => r.data), [scope.join()]);
  const [pick, setPick] = useState<number | ''>('');
  const [f, setF] = useState({ outstanding: '', rate: '', emi: '', prepayment: '', investReturn: '10' });
  const [plan, setPlan] = useState<LoanPlan | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const choose = (id: number | '') => {
    setPick(id);
    const l = loans.data?.find((x) => x.id === id);
    if (l) setF({ ...f, outstanding: l.outstanding?.toString() ?? '', rate: l.interestRatePct?.toString() ?? '', emi: l.emi?.toString() ?? '' });
  };
  const ok = Number(f.outstanding) > 0 && f.rate !== '' && Number(f.rate) >= 0 && Number(f.emi) > 0 && Number(f.prepayment) >= 0;
  const run = async () => {
    setBusy(true); setError(null);
    try {
      setPlan((await api.post<LoanPlan>('/planners/loan', { outstanding: Number(f.outstanding), annualRatePct: Number(f.rate), emi: Number(f.emi),
        prepayment: Number(f.prepayment || 0), investReturnPct: Number(f.investReturn) })).data);
    } catch (e) { setError(errorMessage(e)); setPlan(null); } finally { setBusy(false); }
  };
  const r = plan?.result;
  const field = (k: keyof typeof f, label: string, adorn: string, start = false) => (
    <TextField label={label} type="number" value={f[k]} onChange={(e) => setF({ ...f, [k]: e.target.value })} sx={{ flex: '1 1 160px' }}
               InputProps={start ? { startAdornment: <InputAdornment position="start">{adorn}</InputAdornment> } : { endAdornment: <InputAdornment position="end">{adorn}</InputAdornment> }} />
  );
  return (
    <Section title="Prepay the loan, or invest?" subtitle="A one-time prepayment that keeps the EMI and ends the loan sooner, against investing the same money.">
      {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
      {loans.data && loans.data.length > 0 && (
        <TextField select fullWidth label="Your loans" value={pick} onChange={(e) => choose(e.target.value === '' ? '' : Number(e.target.value))} sx={{ mb: 2 }}
                   helperText="From Net Worth. Add the interest rate here: Net Worth does not keep it.">
          <MenuItem value="">Enter the figures myself</MenuItem>
          {loans.data.map((l) => <MenuItem key={l.id} value={l.id}>{l.name} ({l.memberName})</MenuItem>)}
        </TextField>
      )}
      <Stack direction="row" sx={{ flexWrap: 'wrap', gap: 2, mb: 2 }}>
        {field('outstanding', 'Still owed', '₹', true)}{field('rate', 'Interest rate a year', '%')}{field('emi', 'EMI', '₹', true)}
        {field('prepayment', 'Prepayment', '₹', true)}{field('investReturn', 'Return if invested instead', '%')}
      </Stack>
      <Button variant="contained" onClick={run} disabled={!ok || busy}>Work it out</Button>
      {r && (
        <Box sx={{ mt: 3 }}>
          {r.better === 'EMI_TOO_LOW' ? <Alert severity="warning">This EMI does not clear the loan at this rate. Check the figures.</Alert> : <>
            <Stack direction="row" sx={{ flexWrap: 'wrap', gap: 1.5, mb: 2 }}>
              <Stat label="Interest saved" value={<Money value={r.interestSaved} />} />
              <Stat label="Loan ends sooner by" value={years(r.monthsSaved)} hint={`${years(r.with.months)} left instead of ${years(r.without.months)}`} />
              <Stat label="If invested instead, gain after tax" value={<Money value={r.investGain} />} hint={`grows to about ${Math.round(r.investedInstead).toLocaleString('en-IN')}`} />
            </Stack>
            <Alert severity={r.better === 'PREPAY' ? 'success' : 'info'}>
              {r.better === 'PREPAY' ? 'On these figures, prepaying comes out ahead (and its saving is certain).' : 'On these figures, investing comes out ahead, if the return is achieved. The loan saving is certain; investment returns are not.'}
            </Alert>
          </>}
          <Notes notes={plan!.notes} />
        </Box>
      )}
      {loans.loading && <Loading />}
      {loans.data && loans.data.length === 0 && !plan && <Typography variant="body2" color="text.secondary" sx={{ mt: 2 }}>No loans in Net Worth: enter the figures above.</Typography>}
    </Section>
  );
}

// ---------------------------------------------------------------- retirement

function RetirementTab({ scope }: { scope: number[] }) {
  const start = useApi(() => api.get<{ corpus: number }>('/planners/retirement/start', scoped(scope)).then((r) => r.data), [scope.join()]);
  const [f, setF] = useState({ currentAge: '35', retireAge: '60', lifeExpectancy: '85', monthlyExpense: '50000', inflationPct: '6', returnBeforePct: '11',
    returnAfterPct: '7', corpus: '', monthlySip: '0' });
  useEffect(() => { if (start.data && f.corpus === '') setF((x) => ({ ...x, corpus: String(Math.round(start.data!.corpus)) })); }, [start.data]); // eslint-disable-line
  const [plan, setPlan] = useState<RetirementPlan | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const run = async () => {
    setBusy(true); setError(null);
    try {
      setPlan((await api.post<RetirementPlan>('/planners/retirement', Object.fromEntries(Object.entries(f).map(([k, v]) => [k, Number(v)])))).data);
    } catch (e) { setError(errorMessage(e)); setPlan(null); } finally { setBusy(false); }
  };
  const field = (k: keyof typeof f, label: string, adorn?: string, start2 = false) => (
    <TextField label={label} type="number" value={f[k]} onChange={(e) => setF({ ...f, [k]: e.target.value })} sx={{ flex: '1 1 150px' }}
               InputProps={adorn ? (start2 ? { startAdornment: <InputAdornment position="start">{adorn}</InputAdornment> } : { endAdornment: <InputAdornment position="end">{adorn}</InputAdornment> }) : undefined} />
  );
  const p = plan?.plan;
  if (start.error) return <ErrorState message={start.error} onRetry={start.reload} />;
  return (
    <>
      <Section title="Will we have enough to retire?" subtitle="Monthly expenses in today's money; the corpus starts from your investments and deposits (not your home).">
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        <Stack direction="row" sx={{ flexWrap: 'wrap', gap: 2, mb: 2 }}>
          {field('currentAge', 'Age now')}{field('retireAge', 'Retire at')}{field('lifeExpectancy', 'Plan until age')}
          {field('monthlyExpense', 'Monthly expenses today', '₹', true)}{field('inflationPct', 'Inflation', '%')}
          {field('returnBeforePct', 'Return until retiring', '%')}{field('returnAfterPct', 'Return after retiring', '%')}
          {field('corpus', 'Saved so far', '₹', true)}{field('monthlySip', 'Monthly investing', '₹', true)}
        </Stack>
        <Button variant="contained" onClick={run} disabled={busy || f.corpus === ''}>Work it out</Button>
      </Section>
      {p && (
        <Section title={p.shortfall > 0 ? 'Short of the goal' : 'On course'}>
          <Stack direction="row" sx={{ flexWrap: 'wrap', gap: 1.5, mb: 2 }}>
            <Stat label="Needed at retirement" value={<Money value={p.corpusNeeded} />} hint={`for ${p.yearsInRetirement} years`} />
            <Stat label="On course for" value={<Money value={p.projectedCorpus} />} hint={`in ${p.yearsToRetire} years`} />
            <Stat label="Extra monthly investing needed" value={<Money value={p.extraMonthlySip} />} />
            <Stat label="The money lasts" value={p.lastsForLife ? 'For life' : `${p.lastsYears} years`} />
          </Stack>
          <Typography variant="body2" sx={{ mb: 2 }}>Monthly expenses at retirement will be about <strong><Money value={p.monthlyExpenseAtRetirement} /></strong> with inflation.</Typography>
          <TableContainer><Table size="small" aria-label="Retiring earlier or later">
            <TableHead><TableRow><TableCell>Retire at</TableCell><TableCell align="right">Needed</TableCell><TableCell align="right">On course for</TableCell>
              <TableCell align="right">Extra a month</TableCell></TableRow></TableHead>
            <TableBody>{[['3 years earlier', plan!.retireEarlier], ['As planned', p], ['3 years later', plan!.retireLater]].map(([label, x]) => x && (
              <TableRow key={label as string}>
                <TableCell>{label as string}</TableCell>
                <TableCell align="right"><Money value={(x as RetirementResult).corpusNeeded} /></TableCell>
                <TableCell align="right"><Money value={(x as RetirementResult).projectedCorpus} /></TableCell>
                <TableCell align="right"><Money value={(x as RetirementResult).extraMonthlySip} /></TableCell>
              </TableRow>
            ))}</TableBody>
          </Table></TableContainer>
          <Notes notes={plan!.notes} />
        </Section>
      )}
      {!p && !start.loading && start.data?.corpus === 0 && <EmptyState title="Nothing saved yet" hint="Enter what you have, or add your investments first." />}
    </>
  );
}

