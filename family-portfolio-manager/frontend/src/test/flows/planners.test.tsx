import { screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import type { LoanPlan, RetirementPlan, WhatIf } from '../../pages/PlannersPage';
import { ADMIN, MEMBERS } from '../fixtures';
import { renderApp } from '../render';
import { FakeServer } from '../server';

const WHATIF: WhatIf = {
  netWorthBefore: 1000000, netWorthAfter: 970000, change: -30000, notes: ['A sudden fall applied to today\'s values.'],
  classes: [{ assetClass: 'EQUITY', before: 150000, fallPct: 20, after: 120000 }, { assetClass: 'DEBT', before: 850000, fallPct: 0, after: 850000 }],
  goals: [{ id: 1, name: 'Car', corpusBefore: 200000, corpusAfter: 170000, fundedBefore: 100, fundedAfter: 92, statusBefore: 'ON_TRACK', statusAfter: 'BEHIND', extraSipAfter: 1300 }],
};
const LOAN: LoanPlan = {
  notes: ['Home loan tax benefits (section 24(b), 80C) are not included.'],
  result: { without: { months: 240, totalInterest: 3248210, paysOff: true }, with: { months: 162, totalInterest: 1704870, paysOff: true },
    interestSaved: 1543340.08, monthsSaved: 78, investedInstead: 3363749.97, investGain: 2505781.23, better: 'PREPAY' },
};
const RETIRE: RetirementPlan = {
  notes: ['Review it every year.'],
  plan: { yearsToRetire: 25, yearsInRetirement: 25, monthlyExpenseAtRetirement: 214593.54, corpusNeeded: 57402469.87, projectedCorpus: 56240150.45,
    shortfall: 1162319.42, extraMonthlySip: 799.69, lastsYears: 24.4, lastsForLife: false },
  retireEarlier: { yearsToRetire: 22, yearsInRetirement: 28, monthlyExpenseAtRetirement: 180000, corpusNeeded: 50000000, projectedCorpus: 40000000, shortfall: 10000000, extraMonthlySip: 9000, lastsYears: 20, lastsForLife: false },
};

describe('Planners', () => {
  it('shows what a market fall does to net worth and to each goal', async () => {
    const s = new FakeServer().on('GET /family-members', MEMBERS).on('GET /planners/what-if', WHATIF);
    renderApp('/planners', { user: ADMIN, server: s });
    expect(await screen.findByText('₹9,70,000.00')).toBeInTheDocument();
    const goals = within(screen.getByRole('table', { name: 'Goals after the move' }));
    const car = within(goals.getByText('Car').closest('tr')!);
    expect(car.getByText('On track')).toBeInTheDocument();                              // now
    expect(car.getByText('Behind')).toBeInTheDocument();                                // after the fall
    expect(s.calls('GET', '/planners/what-if')[0].params).toMatchObject({ equity: 20, debt: 0 });
    expect(screen.getByRole('link', { name: /Planners/ })).toBeInTheDocument();
  });

  it('works out a loan prepayment from a loan in Net Worth, with the rate added by hand', async () => {
    const s = new FakeServer().on('GET /family-members', MEMBERS)
      .on('GET /planners/loans', [{ id: 4, name: 'Home loan', memberName: 'Asha', category: 'Home loans', outstanding: 3000000, emi: 26035 }])
      .on('POST /planners/loan', LOAN);
    const { user } = renderApp('/planners/loans', { user: ADMIN, server: s });
    await user.click(await screen.findByLabelText('Your loans'));
    await user.click(await screen.findByRole('option', { name: 'Home loan (Asha)' }));
    expect(screen.getByLabelText('Still owed')).toHaveValue(3000000);
    expect(screen.getByRole('button', { name: 'Work it out' })).toBeDisabled();          // the rate is needed
    await user.type(screen.getByLabelText('Interest rate a year'), '8.5');
    await user.type(screen.getByLabelText('Prepayment'), '500000');
    await user.click(screen.getByRole('button', { name: 'Work it out' }));
    expect(await screen.findByText('₹15,43,340.08')).toBeInTheDocument();
    expect(screen.getByText('6 yr 6 mo')).toBeInTheDocument();
    expect(screen.getByText(/prepaying comes out ahead/)).toBeInTheDocument();
    expect(s.calls('POST', '/planners/loan')[0].body).toEqual({ outstanding: 3000000, annualRatePct: 8.5, emi: 26035, prepayment: 500000, investReturnPct: 10 });
  });

  it('starts retirement from what is saved and compares retiring earlier', async () => {
    const s = new FakeServer().on('GET /family-members', MEMBERS).on('GET /planners/retirement/start', { corpus: 2000000 }).on('POST /planners/retirement', RETIRE);
    const { user } = renderApp('/planners/retirement', { user: ADMIN, server: s });
    await waitFor(() => expect(screen.getByLabelText('Saved so far')).toHaveValue(2000000));
    await user.click(screen.getByRole('button', { name: 'Work it out' }));
    expect((await screen.findAllByText('₹799.69')).length).toBeGreaterThan(0);
    expect(screen.getByText('24.4 years')).toBeInTheDocument();
    const t = within(screen.getByRole('table', { name: 'Retiring earlier or later' }));
    expect(t.getByText('3 years earlier')).toBeInTheDocument();
    expect(t.queryByText('3 years later')).not.toBeInTheDocument();                      // not sent by the server
    expect(s.calls('POST', '/planners/retirement')[0].body).toMatchObject({ currentAge: 35, retireAge: 60, corpus: 2000000 });
  });
});
