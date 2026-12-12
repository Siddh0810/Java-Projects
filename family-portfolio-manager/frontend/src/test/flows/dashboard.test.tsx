import { screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { ADMIN, DAY, HISTORY, holding, MEMBERS, page, RETURNS, summary, TXN } from '../fixtures';
import { renderApp } from '../render';
import { FakeServer } from '../server';

function server() {
  return new FakeServer().on('GET /family-members', MEMBERS).on('GET /portfolio/summary', summary())
    .on('GET /portfolio/holdings', [holding(), holding({ holdingId: 2, instrumentName: 'Sample Motors', unrealizedPnlBase: -3500, unrealizedPnlPct: -7, portfolioWeightPct: 10 })])
    .on('GET /analytics/returns', RETURNS).on('GET /portfolio/day-change', DAY).on('GET /transactions', page([TXN]))
    .on('GET /portfolio/history', HISTORY);
}

/** The value shown under a statistic card's label. */
function stat(label: string) {
  const card = screen.getByText(label).closest('.MuiCard-root') as HTMLElement;
  return within(card);
}

describe('dashboard', () => {
  it('shows the family totals from the ledger', async () => {
    renderApp('/', { user: ADMIN, server: server() });
    expect(await screen.findByRole('heading', { name: 'Dashboard' })).toBeInTheDocument();
    expect(stat('Invested (cost basis)').getByText('₹2,00,000.00')).toBeInTheDocument();
    expect(stat('Current market value').getByText('₹2,36,500.00')).toBeInTheDocument();
    expect(stat('Total P&L').getByText(/₹41,550\.00/)).toBeInTheDocument();
    expect(await screen.findByText(/14\.20%/)).toBeInTheDocument();                       // XIRR
    expect(await screen.findByText(/₹2,500\.00 \(\+1\.07%\)/)).toBeInTheDocument();     // day change
  });

  it('marks gains and losses with a symbol as well as colour', async () => {
    renderApp('/', { user: ADMIN, server: server() });
    const top = await screen.findByText('Top performers');
    const card = within(top.closest('.MuiCard-root') as HTMLElement);
    expect(await card.findByLabelText('gain')).toBeInTheDocument();
    expect(card.getByLabelText('loss')).toBeInTheDocument();
    expect(card.getByText(/-₹3,500\.00 \(-7\.00%\)/)).toBeInTheDocument();
  });

  it('never shows a missing price as zero', async () => {
    const s = server().on('GET /portfolio/summary', summary({ valuationComplete: false, openHoldings: 1, pricedHoldings: 0, unpricedHoldings: 1, marketValueBase: 0, unrealizedPnlBase: 0 }));
    renderApp('/', { user: ADMIN, server: s });
    expect(await screen.findByText(/1 of 1 holdings have no price yet/)).toBeInTheDocument();
    expect(stat('Current market value').getByText('—')).toBeInTheDocument();
    expect(stat('Current market value').queryByText('₹0.00')).not.toBeInTheDocument();
  });

  it('lists recent transactions and concentration notes', async () => {
    renderApp('/', { user: ADMIN, server: server() });
    expect(await screen.findByText('Buy · Sample Industries')).toBeInTheDocument();
    expect(screen.getByText(/Sample Industries is \+52\.85% of the priced portfolio/)).toBeInTheDocument();
    expect(screen.getByText(/not a recommendation/)).toBeInTheDocument();
  });

  it('reloads every figure for the chosen family member', async () => {
    const s = server();
    const { user } = renderApp('/', { user: ADMIN, server: s });
    await screen.findByRole('heading', { name: 'Dashboard' });
    await user.click(screen.getByRole('combobox', { name: 'View' }));
    await user.click(await screen.findByRole('option', { name: /Asha/ }));
    await waitFor(() => {
      const last = s.calls('GET', '/portfolio/summary').at(-1)!;
      expect(last.params.memberIds).toEqual([10]);
    });
    for (const path of ['/portfolio/holdings', '/analytics/returns', '/portfolio/day-change', '/transactions']) {
      expect(s.calls('GET', path).at(-1)!.params.memberIds).toEqual([10]);
    }
  });

  it('offers a retry when the server fails, and recovers', async () => {
    let fail = true;
    const s = server().on('GET /portfolio/summary', () => fail ? { status: 500, body: { status: 500, code: 'INTERNAL_ERROR', message: 'An unexpected error occurred' } } : summary());
    const { user } = renderApp('/', { user: ADMIN, server: s });
    expect(await screen.findByText('An unexpected error occurred')).toBeInTheDocument();
    fail = false;
    await user.click(screen.getByRole('button', { name: 'Retry' }));
    expect(await screen.findByText('₹2,36,500.00')).toBeInTheDocument();
  });

  it('welcomes a family with no members yet', async () => {
    renderApp('/', { user: ADMIN, server: server().on('GET /family-members', []) });
    expect(await screen.findByText('Welcome to Family Wealth Manager')).toBeInTheDocument();
  });
});
