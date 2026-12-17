import { screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import type { AllocationView, CostView, ExposureView, GoalsOverview, OverlapView, RiskView, TaxView } from '../../api/types';
import { ADMIN, MEMBERS, READER, holding, page } from '../fixtures';
import { renderApp } from '../render';
import { FakeServer } from '../server';

const FUND_A = { id: 1, instrumentId: 3, fundName: 'Sample Flexi Cap Fund', asOf: '2026-11-30', fileName: 'a.csv', lines: 3, totalWeight: 100, uploadedAt: '2026-12-01T00:00:00Z', stale: false };
const FUND_B = { ...FUND_A, id: 2, instrumentId: 4, fundName: 'Sample Index Fund', asOf: '2026-09-30', stale: true };

const EXPOSURE: ExposureView = {
  asOf: '2026-12-16', coveragePct: 92.5, notes: ['Fund portfolios are published monthly.'],
  result: {
    lookedThroughValue: 236000, totalValue: 255000,
    exposures: [
      { key: 'INE009A01021', name: 'Infosys Ltd', isin: 'INE009A01021', sector: 'IT - Software', value: 196000, pctOfLookedThrough: 83.05,
        sources: [{ via: 'Direct', value: 150000 }, { via: 'Sample Flexi Cap Fund', value: 16000 }, { via: 'Sample Index Fund', value: 30000 }] },
      { key: 'INE040A01034', name: 'HDFC Bank Ltd', isin: 'INE040A01034', sector: 'Banks', value: 40000, pctOfLookedThrough: 16.95, sources: [{ via: 'Direct', value: 16000 }, { via: 'Sample Flexi Cap Fund', value: 24000 }] },
    ],
    sectors: [{ sector: 'IT - Software', value: 196000, pct: 83.05 }, { sector: 'Banks', value: 40000, pct: 16.95 }],
    notLookedThrough: [{ instrumentId: 5, name: 'Sample Short Duration Fund', value: 25000, reason: 'no portfolio uploaded' }],
  },
};
const OVERLAP: OverlapView = {
  funds: [FUND_A, FUND_B], notes: [],
  pairs: [{ fundA: 3, nameA: 'Sample Flexi Cap Fund', fundB: 4, nameB: 'Sample Index Fund',
    overlap: { overlapPct: 62, commonHoldings: 1, top: [{ name: 'Infosys Ltd', weightA: 20, weightB: 50 }] } }],
};

function lookthrough(s = new FakeServer()) {
  return s.on('GET /family-members', MEMBERS).on('GET /insights/lookthrough/exposure', EXPOSURE).on('GET /insights/lookthrough/overlap', OVERLAP);
}

describe('Insights', () => {
  it('is in the menu and opens on exposure; an unknown tab goes back to the start', async () => {
    renderApp('/insights/nonsense', { user: ADMIN, server: lookthrough() });
    expect(await screen.findByRole('tab', { name: 'Exposure & overlap', selected: true })).toBeInTheDocument();
    expect(screen.getAllByRole('link', { name: /Insights/ }).length).toBeGreaterThan(0);
  });

  describe('Exposure & overlap', () => {
    it('shows what you really own, the sectors, the funds not looked through and the overlap', async () => {
      renderApp('/insights/exposure', { user: ADMIN, server: lookthrough() });
      const table = within(await screen.findByRole('table', { name: 'Largest exposures' }));
      const infy = table.getByText('Infosys Ltd').closest('tr')!;
      expect(within(infy).getByText('₹1,96,000.00')).toBeInTheDocument();
      expect(within(infy).getByText('through 3 holdings')).toBeInTheDocument();
      expect(within(screen.getByRole('table', { name: 'Sectors' })).getByText('83.05%')).toBeInTheDocument();
      expect(screen.getByText(/Not looked through: Sample Short Duration Fund \(no portfolio uploaded\)/)).toBeInTheDocument();
      expect(screen.getByText('62.0%')).toBeInTheDocument();
      expect(screen.getByText('Old')).toBeInTheDocument();              // fund B's portfolio is from September
    });

    it('uploads a fund portfolio with the chosen fund and date', async () => {
      const fund = { id: 3, assetType: 'MUTUAL_FUND', name: 'Sample Flexi Cap Fund', schemeCode: '800001', currency: 'INR', active: true };
      const stock = { id: 9, assetType: 'STOCK', name: 'Some Stock', symbol: 'SOME', exchange: 'NSE', currency: 'INR', active: true };
      const s = lookthrough().on('GET /instruments', page([fund, stock]))
        .on('POST /insights/lookthrough/disclosures', { status: 201, body: { disclosure: FUND_A, warnings: ['3 lines have no ISIN.'] } });
      const { user } = renderApp('/insights/exposure', { user: ADMIN, server: s });
      await user.click(await screen.findByRole('button', { name: 'Add fund portfolio' }));
      const dialog = within(await screen.findByRole('dialog'));
      await user.click(dialog.getByRole('combobox', { name: 'Fund' }));
      expect(screen.queryByRole('option', { name: /Some Stock/ })).not.toBeInTheDocument();
      await user.click(await screen.findByRole('option', { name: /Sample Flexi Cap Fund/ }));
      await user.upload(dialog.getByLabelText('Portfolio file'), new File(['name,weight\nInfosys,20\n'], 'portfolio.csv', { type: 'text/csv' }));
      await user.click(dialog.getByRole('button', { name: 'Upload' }));
      expect(await screen.findByText('3 lines have no ISIN.')).toBeInTheDocument();
      const form = s.calls('POST', '/insights/lookthrough/disclosures')[0].body as FormData;
      expect(form.get('instrumentId')).toBe('3');
      expect((form.get('file') as File).name).toBe('portfolio.csv');
      expect(form.get('asOf')).toMatch(/^\d{4}-\d{2}-\d{2}$/);
      expect(form.get('sheet')).toBeNull();                              // a CSV has no sheets
    });

    it('asks which sheet when an Excel file holds several schemes', async () => {
      const fund = { id: 3, assetType: 'MUTUAL_FUND', name: 'Sample Flexi Cap Fund', schemeCode: '800001', currency: 'INR', active: true };
      const s = lookthrough().on('GET /instruments', page([fund]))
        .on('POST /insights/lookthrough/disclosures/sheets', ['Index', 'Flexi Cap', 'Small Cap'])
        .on('POST /insights/lookthrough/disclosures', { status: 201, body: { disclosure: FUND_A, warnings: [] } });
      const { user } = renderApp('/insights/exposure', { user: ADMIN, server: s });
      await user.click(await screen.findByRole('button', { name: 'Add fund portfolio' }));
      const dialog = within(await screen.findByRole('dialog'));
      await user.click(dialog.getByRole('combobox', { name: 'Fund' }));
      await user.click(await screen.findByRole('option', { name: /Sample Flexi Cap Fund/ }));
      await user.upload(dialog.getByLabelText('Portfolio file'), new File(['x'], 'all-schemes.xlsx'));
      await user.click(await dialog.findByRole('combobox', { name: 'Sheet' }));
      await user.click(await screen.findByRole('option', { name: 'Flexi Cap' }));
      await user.click(dialog.getByRole('button', { name: 'Upload' }));
      await waitFor(() => expect(s.calls('POST', '/insights/lookthrough/disclosures')).toHaveLength(1));
      expect((s.calls('POST', '/insights/lookthrough/disclosures')[0].body as FormData).get('sheet')).toBe('Flexi Cap');
    });

    it('shows the reason when a file cannot be read and keeps the dialog open', async () => {
      const fund = { id: 3, assetType: 'MUTUAL_FUND', name: 'Sample Flexi Cap Fund', schemeCode: '800001', currency: 'INR', active: true };
      const s = lookthrough().on('GET /instruments', page([fund])).on('POST /insights/lookthrough/disclosures',
        { status: 422, body: { status: 422, code: 'DISCLOSURE_COLUMNS', message: 'Could not find the name and % of net assets columns.' } });
      const { user } = renderApp('/insights/exposure', { user: ADMIN, server: s });
      await user.click(await screen.findByRole('button', { name: 'Add fund portfolio' }));
      const dialog = within(await screen.findByRole('dialog'));
      await user.click(dialog.getByRole('combobox', { name: 'Fund' }));
      await user.click(await screen.findByRole('option', { name: /Sample Flexi Cap Fund/ }));
      await user.upload(dialog.getByLabelText('Portfolio file'), new File(['a,b\n'], 'bad.csv'));
      await user.click(dialog.getByRole('button', { name: 'Upload' }));
      expect(await dialog.findByText(/Could not find the name and % of net assets columns/)).toBeInTheDocument();
    });

    it('removes a portfolio after confirming', async () => {
      const s = lookthrough().on('DELETE /insights/lookthrough/disclosures/:id', { status: 204, body: '' });
      const { user } = renderApp('/insights/exposure', { user: ADMIN, server: s });
      await user.click(await screen.findByRole('button', { name: 'Remove portfolio of Sample Index Fund' }));
      await user.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Remove' }));
      await waitFor(() => expect(s.calls('DELETE', '/insights/lookthrough/disclosures/2')).toHaveLength(1));
    });

    it('read-only users can look but get no upload or remove buttons', async () => {
      renderApp('/insights/exposure', { user: READER, server: lookthrough() });
      await screen.findByRole('table', { name: 'Largest exposures' });
      expect(screen.queryByRole('button', { name: 'Add fund portfolio' })).not.toBeInTheDocument();
      expect(screen.queryByRole('button', { name: /Remove portfolio/ })).not.toBeInTheDocument();
    });

    it('asks for the chosen members only', async () => {
      const s = lookthrough();
      const { user } = renderApp('/insights/exposure', { user: ADMIN, server: s });
      await screen.findByRole('table', { name: 'Largest exposures' });
      await user.click(screen.getByRole('combobox', { name: 'View' }));
      await user.click(await screen.findByRole('option', { name: new RegExp(MEMBERS[0].fullName) }));
      await waitFor(() => expect(s.calls('GET', '/insights/lookthrough/exposure').some((r) => String(r.params.memberIds) === String([MEMBERS[0].id]))).toBe(true));
    });
  });

  describe('Tax harvesting', () => {
    const TAX: TaxView = {
      financialYear: 'FY 2026-27', asOf: '2026-12-16', notes: ['This is not tax advice.'],
      members: [{ memberId: 10, memberName: 'Asha', result: {
        realizedEquityLtcg: 20000, realizedEquityStcg: 0, realizedOtherGains: 0, exemption: 125000, exemptionLeft: 105000,
        suggestions: [{ holdingId: 1, name: 'Infosys Ltd', units: 100, saleValue: 150000, gain: 50000, lots: 1 },
          { holdingId: 2, name: 'Sample Flexi Cap Fund', units: 1000, saleValue: 80000, gain: 30000, lots: 1, note: 'Units bought before 1 Feb 2018 are not included.' }],
        harvestedGain: 80000, taxAvoidedUpTo: 10000, longTermGainAvailable: 80000,
        losses: [{ holdingId: 3, name: 'Sample Small Cap Fund', loss: -12000, firstLotTerm: 'SHORT_TERM' }], lossesAvailable: -12000, flags: [] } }],
    };

    it('shows the allowance left, what could be booked and losses, per person', async () => {
      renderApp('/insights/tax', { user: ADMIN, server: new FakeServer().on('GET /family-members', MEMBERS).on('GET /insights/tax', TAX) });
      expect(await screen.findByText('₹1,05,000.00')).toBeInTheDocument();
      const rows = within(screen.getByRole('table', { name: 'Suggestions for Asha' }));
      expect(rows.getByText('Infosys Ltd').closest('tr')).toHaveTextContent('₹50,000.00');
      expect(rows.getByText(/before 1 Feb 2018/)).toBeInTheDocument();
      expect(screen.getByText('₹10,000.00')).toBeInTheDocument();
      expect(screen.getByText(/financial year \(FY 2026-27\)/)).toBeInTheDocument();
      expect(within(screen.getByRole('table', { name: 'Losses for Asha' })).getByText('Short term')).toBeInTheDocument();
      expect(screen.getByText('This is not tax advice.')).toBeInTheDocument();
    });

    it('says so when the allowance is used up', async () => {
      const used = { ...TAX, members: [{ ...TAX.members[0], result: { ...TAX.members[0].result, exemptionLeft: 0, suggestions: [], losses: [] } }] };
      renderApp('/insights/tax', { user: ADMIN, server: new FakeServer().on('GET /family-members', MEMBERS).on('GET /insights/tax', used) });
      expect(await screen.findByText('The allowance for this year is already used.')).toBeInTheDocument();
    });
  });

  describe('Allocation', () => {
    const ALLOC: AllocationView = {
      targets: [{ assetClass: 'EQUITY', targetPct: 70, bandPct: 5 }, { assetClass: 'DEBT', targetPct: 30, bandPct: 5 }],
      contents: { EQUITY: ['Infosys Ltd'], DEBT: ['Sample Short Duration Fund'] }, notes: [],
      plan: { total: 331000, newMoney: 0, rebalanceNeeded: true, rows: [
        { assetClass: 'EQUITY', value: 306000, pct: 92.45, targetPct: 70, bandPct: 5, driftPct: 22.45, status: 'OVER', toTarget: -74300 },
        { assetClass: 'DEBT', value: 25000, pct: 7.55, targetPct: 30, bandPct: 5, driftPct: -22.45, status: 'UNDER', toTarget: 74300 },
      ] },
    };

    it('shows the mix against the target and how to split new money', async () => {
      const s = new FakeServer().on('GET /family-members', MEMBERS).on('GET /insights/allocation', (r: { params: Record<string, unknown> }) => r.params.newMoney
        ? { ...ALLOC, plan: { ...ALLOC.plan, newMoney: 50000, rows: ALLOC.plan.rows.map((x) => ({ ...x, fromNewMoney: x.assetClass === 'DEBT' ? 50000 : 0 })) } } : ALLOC);
      const { user } = renderApp('/insights/allocation', { user: ADMIN, server: s });
      const table = within(await screen.findByRole('table', { name: 'Asset mix' }));
      expect(table.getByText('Debt').closest('tr')).toHaveTextContent('Below target');
      expect(table.getByText('Equity').closest('tr')).toHaveTextContent('reduce ₹74,300.00');
      expect(screen.getByText('Some asset types are outside your band.')).toBeInTheDocument();
      await user.type(screen.getByLabelText('Money to invest now'), '50000');
      expect(await screen.findByRole('columnheader', { name: 'Put new money' })).toBeInTheDocument();
      expect(table.getByText('Debt').closest('tr')).toHaveTextContent('₹50,000.00');
    });

    it('says there is nothing yet rather than showing an empty table', async () => {
      const empty = { ...ALLOC, targets: [], contents: {}, plan: { total: 0, newMoney: 0, rebalanceNeeded: false, rows: [] } };
      renderApp('/insights/allocation', { user: ADMIN, server: new FakeServer().on('GET /family-members', MEMBERS).on('GET /insights/allocation', empty) });
      expect(await screen.findByText('Nothing to show yet')).toBeInTheDocument();
      expect(screen.queryByRole('table', { name: 'Asset mix' })).not.toBeInTheDocument();
    });

    it('only saves a target mix that adds up to 100%', async () => {
      const s = new FakeServer().on('GET /family-members', MEMBERS).on('GET /insights/allocation', { ...ALLOC, targets: [] })
        .on('PUT /insights/allocation/targets', { ...ALLOC });
      const { user } = renderApp('/insights/allocation', { user: ADMIN, server: s });
      await user.click(await screen.findByRole('button', { name: 'Set target mix' }));
      const dialog = within(await screen.findByRole('dialog'));
      await user.type(dialog.getByLabelText('Equity target'), '60');
      await user.type(dialog.getByLabelText('Debt target'), '30');
      expect(dialog.getByRole('status')).toHaveTextContent('must add up to 100%');
      expect(dialog.getByRole('button', { name: 'Save' })).toBeDisabled();
      await user.type(dialog.getByLabelText('Gold target'), '10');
      await user.click(dialog.getByRole('button', { name: 'Save' }));
      await waitFor(() => expect(s.calls('PUT', '/insights/allocation/targets')).toHaveLength(1));
      expect(s.calls('PUT', '/insights/allocation/targets')[0].body).toEqual({ targets: [
        { assetClass: 'EQUITY', targetPct: 60, bandPct: 5 }, { assetClass: 'DEBT', targetPct: 30, bandPct: 5 }, { assetClass: 'GOLD', targetPct: 10, bandPct: 5 }] });
    });
  });

  describe('Fund costs', () => {
    const COSTS: CostView = {
      totalValue: 165000, totalAnnualCost: 1440, weightedTerPct: 1.8, regularValue: 80000, extraOverYears: 21500, years: 10, assumedReturnPct: 12, missingTer: 2,
      notes: ['2 fund(s) have no expense ratio yet: enter it from the fact sheet.'], funds: [
        { instrumentId: 3, name: 'Sample Flexi Cap Fund - Regular', plan: 'REGULAR', value: 80000, expenseRatioPct: 1.8, directExpenseRatioPct: 0.8, annualCost: 1440, extraPerYear: 800, extraOverYears: 21500 },
        { instrumentId: 4, name: 'Sample Index Fund Direct', plan: 'DIRECT', value: 60000 },
      ],
    };

    it('shows fees and the extra cost of regular plans, and never invents a missing expense ratio', async () => {
      renderApp('/insights/costs', { user: ADMIN, server: new FakeServer().on('GET /family-members', MEMBERS).on('GET /insights/costs', COSTS) });
      const table = within(await screen.findByRole('table', { name: 'Fund costs' }));
      expect(table.getByText('Sample Flexi Cap Fund - Regular').closest('tr')).toHaveTextContent('₹21,500.00');
      const direct = table.getByText('Sample Index Fund Direct').closest('tr')!;
      expect(within(direct).getAllByText('—').length).toBeGreaterThanOrEqual(3);
      expect(screen.getAllByText(/no expense ratio yet/)).toHaveLength(1);                 // said once, not twice
    });

    it('saves an expense ratio for a fund', async () => {
      const s = new FakeServer().on('GET /family-members', MEMBERS).on('GET /insights/costs', COSTS).on('PUT /insights/costs/:id', { status: 204, body: '' });
      const { user } = renderApp('/insights/costs', { user: ADMIN, server: s });
      await user.click(await screen.findByRole('button', { name: 'Expense ratio of Sample Index Fund Direct' }));
      const dialog = within(await screen.findByRole('dialog'));
      expect(dialog.queryByLabelText("Direct plan's expense ratio")).not.toBeInTheDocument();    // already a direct plan
      await user.type(dialog.getByLabelText("This plan's expense ratio"), '9');
      expect(dialog.getByRole('button', { name: 'Save' })).toBeDisabled();                     // above 5%
      await user.clear(dialog.getByLabelText("This plan's expense ratio"));
      await user.type(dialog.getByLabelText("This plan's expense ratio"), '0.2');
      await user.click(dialog.getByRole('button', { name: 'Save' }));
      await waitFor(() => expect(s.calls('PUT', '/insights/costs/4')).toHaveLength(1));
      expect(s.calls('PUT', '/insights/costs/4')[0].body).toEqual({ expenseRatioPct: 0.2 });
    });
  });

  describe('Goals', () => {
    const GOALS: GoalsOverview = {
      notes: ['Targets are in today\'s money.'],
      goals: [{ id: 7, name: "Riya's education", targetAmount: 2500000, targetDate: '2035-12-16', inflationPct: 6, expectedReturnPct: 10,
        links: [{ kind: 'HOLDING', refId: 101, label: 'Infosys Ltd (Asha, Broker)', sharePct: 50, value: 75000 }],
        projection: { months: 108, targetFuture: 4223698.6, corpus: 75000, projected: 176860.3, shortfall: 4046838.3, extraMonthlySip: 19830.12,
          lumpsumToday: 1716000.5, fundedPct: 4.19, status: 'BEHIND' } }],
    };

    function goals(s = new FakeServer()) {
      return s.on('GET /family-members', MEMBERS).on('GET /insights/goals', GOALS);
    }

    it('shows each goal with what is set aside and the extra SIP needed', async () => {
      renderApp('/insights/goals', { user: ADMIN, server: goals() });
      const card = within(await screen.findByRole('article', { name: "Riya's education" }));
      expect(card.getByText('Behind')).toBeInTheDocument();
      expect(card.getByText('₹19,830.12')).toBeInTheDocument();
      expect(card.getByText(/Infosys Ltd \(Asha, Broker\) \(50%\): ₹75,000.00/)).toBeInTheDocument();
      expect(screen.queryByRole('combobox', { name: 'View' })).not.toBeInTheDocument();     // goals are for the whole family
    });

    it('adds a goal, refusing a date in the past', async () => {
      const s = goals().on('POST /insights/goals', { status: 201, body: { id: 8 } });
      const { user } = renderApp('/insights/goals', { user: ADMIN, server: s });
      await user.click(await screen.findByRole('button', { name: 'Add goal' }));
      const dialog = within(await screen.findByRole('dialog'));
      await user.type(dialog.getByLabelText(/^Goal/), 'New car');
      await user.type(dialog.getByLabelText(/Amount in today's money/), '800000');
      await user.type(dialog.getByLabelText(/Needed by/), '2020-01-01');
      expect(dialog.getByText('Must be in the future')).toBeInTheDocument();
      expect(dialog.getByRole('button', { name: 'Save' })).toBeDisabled();
      await user.clear(dialog.getByLabelText(/Needed by/));
      await user.type(dialog.getByLabelText(/Needed by/), '2030-06-30');
      await user.click(dialog.getByRole('button', { name: 'Save' }));
      await waitFor(() => expect(s.calls('POST', '/insights/goals')).toHaveLength(1));
      expect(s.calls('POST', '/insights/goals')[0].body).toEqual({ name: 'New car', targetAmount: 800000, targetDate: '2030-06-30', inflationPct: 6, expectedReturnPct: 10 });
    });

    it('links holdings, SIPs and other assets with a share', async () => {
      const s = goals()
        .on('GET /portfolio/holdings', [holding({ holdingId: 101, instrumentName: 'Infosys Ltd', quantity: 100, marketValueBase: 150000 }),
          holding({ holdingId: 102, instrumentName: 'Sample Flexi Cap Fund', quantity: 1000, marketValueBase: 80000 })])
        .on('GET /net-worth', { items: [{ id: 55, kind: 'ASSET', state: 'VALUED', name: 'Bank FD', memberName: 'Asha', categoryLabel: 'Fixed deposit', familyShare: 200000 }] })
        .on('GET /sips', { plans: [{ id: 66, status: 'ACTIVE', instrumentName: 'Sample Index Fund', memberName: 'Asha', monthlyEquivalent: 5000 }] })
        .on('PUT /insights/goals/:id/links', { status: 204, body: '' });
      const { user } = renderApp('/insights/goals', { user: ADMIN, server: s });
      await user.click(await screen.findByRole('button', { name: 'Link investments' }));
      const dialog = within(await screen.findByRole('dialog'));
      expect(await dialog.findByRole('checkbox', { name: 'Infosys Ltd' })).toBeChecked();
      await user.click(dialog.getByRole('checkbox', { name: 'Sample Index Fund SIP' }));
      await user.click(dialog.getByRole('checkbox', { name: 'Bank FD' }));
      const share = dialog.getByLabelText('Share of Bank FD');
      await user.clear(share);
      await user.type(share, '40');
      await user.click(dialog.getByRole('button', { name: 'Save' }));
      await waitFor(() => expect(s.calls('PUT', '/insights/goals/7/links')).toHaveLength(1));
      expect(s.calls('PUT', '/insights/goals/7/links')[0].body).toEqual({ links: [
        { kind: 'HOLDING', refId: 101, sharePct: 50 }, { kind: 'SIP', refId: 66, sharePct: 100 }, { kind: 'NET_WORTH', refId: 55, sharePct: 40 }] });
    });

    it('drops links to things sold since when saving, and says so', async () => {
      const sold: GoalsOverview = { ...GOALS, goals: [{ ...GOALS.goals[0], links: [
        { kind: 'HOLDING', refId: 101, label: 'Infosys Ltd (Asha, Broker)', sharePct: 50, value: 75000 },
        { kind: 'HOLDING', refId: 999, label: 'Old Co', sharePct: 100, note: 'Sold: not counted' }] }] };
      const s = new FakeServer().on('GET /family-members', MEMBERS).on('GET /insights/goals', sold)
        .on('GET /portfolio/holdings', [holding({ holdingId: 101, instrumentName: 'Infosys Ltd', quantity: 100, marketValueBase: 150000 })])
        .on('GET /net-worth', { items: [] }).on('GET /sips', { plans: [] })
        .on('PUT /insights/goals/:id/links', { status: 204, body: '' });
      const { user } = renderApp('/insights/goals', { user: ADMIN, server: s });
      expect(await screen.findByText(/Old Co: Sold: not counted/)).toBeInTheDocument();
      await user.click(screen.getByRole('button', { name: 'Link investments' }));
      const dialog = within(await screen.findByRole('dialog'));
      expect(dialog.getByText(/dropped when you save/)).toBeInTheDocument();
      await dialog.findByRole('checkbox', { name: 'Infosys Ltd' });
      await user.click(dialog.getByRole('button', { name: 'Save' }));
      await waitFor(() => expect(s.calls('PUT', '/insights/goals/7/links')).toHaveLength(1));
      expect(s.calls('PUT', '/insights/goals/7/links')[0].body).toEqual({ links: [{ kind: 'HOLDING', refId: 101, sharePct: 50 }] });
    });

    it('read-only users see goals but cannot change them', async () => {
      renderApp('/insights/goals', { user: READER, server: goals() });
      await screen.findByRole('article', { name: "Riya's education" });
      expect(screen.queryByRole('button', { name: 'Add goal' })).not.toBeInTheDocument();
      expect(screen.queryByRole('button', { name: 'Link investments' })).not.toBeInTheDocument();
    });
  });

  describe('Risk & returns', () => {
    const RISK: RiskView = {
      benchmarkName: 'Nifty 50', benchmark: { points: 250, return1yPct: 11.2, volatility1yPct: 13.1, reliable: true },
      weightedReturn1yPct: 18.4, weightedCoveragePct: 64, notes: ['Past returns do not predict future ones.'],
      holdings: [
        { instrumentId: 1, name: 'Infosys Ltd', value: 150000, weightPct: 64, excess1yPct: 7.2,
          metrics: { points: 54, return1yPct: 18.4, volatility1yPct: 21.3, maxDrawdown1yPct: -9.5, beta1y: 0.9, reliable: true } },
        { instrumentId: 2, name: 'New Fund', value: 60000, weightPct: 26, metrics: { points: 20, reliable: true, note: 'Less than a year of prices.' } },
        { instrumentId: 4, name: 'Only Today', value: 1000, weightPct: 0, metrics: { points: 1, reliable: false, note: 'Not enough price history yet.' } },
        { instrumentId: 3, name: 'Split Stock', value: 24000, weightPct: 10, metrics: { points: 200, reliable: false, note: 'The prices jump by more than 35%.' } },
      ],
    };

    it('shows returns and risk per holding next to the benchmark, and says why figures are missing', async () => {
      renderApp('/insights/risk', { user: ADMIN, server: new FakeServer().on('GET /family-members', MEMBERS).on('GET /insights/risk', RISK) });
      const table = within(await screen.findByRole('table', { name: 'Risk by holding' }));
      const infy = table.getByText('Infosys Ltd').closest('tr')!;
      expect(infy).toHaveTextContent('▲ +18.40%');
      expect(infy).toHaveTextContent('▼ -9.50%');
      expect(within(table.getByText('New Fund').closest('tr')!).getByText('not enough history')).toBeInTheDocument();
      expect(within(table.getByText('Only Today').closest('tr')!).getByText('not enough history')).toBeInTheDocument();
      expect(within(table.getByText('Split Stock').closest('tr')!).getByText('check prices')).toBeInTheDocument();
      expect(screen.getByText(/looks like a split or bonus that is not recorded/)).toBeInTheDocument();
      expect(screen.getByText('Nifty 50, last 1 year')).toBeInTheDocument();
    });
  });
});
