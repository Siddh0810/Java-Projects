import { screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import type { Account, Instrument } from '../../api/types';
import { ADMIN, MEMBERS, page, READER, TXN } from '../fixtures';
import { renderApp } from '../render';
import { FakeServer } from '../server';

const ACCOUNTS: Account[] = [{ id: 100, name: 'Broker', accountType: 'DEMAT', baseCurrency: 'INR', holdingMode: 'SINGLE', costBasisMethod: 'FIFO',
  owners: [{ familyMemberId: 10, role: 'PRIMARY' }] } as Account];
const STOCK: Instrument = { id: 1000, assetType: 'STOCK', name: 'Sample Industries', symbol: 'SAMPLEIND', exchange: 'NSE', currency: 'INR', active: true };

function server() {
  return new FakeServer().on('GET /family-members', MEMBERS).on('GET /accounts', ACCOUNTS).on('GET /transactions', page([TXN]))
    .on('GET /instruments', page([STOCK])).on('GET /instruments/1000', STOCK);
}

describe('adding a transaction', () => {
  it('validates the entry and posts it once with an idempotency key', async () => {
    const s = server().on('POST /transactions', { status: 201, body: { transaction: TXN, idempotentReplay: false } });
    const { user } = renderApp('/transactions?new=1', { user: ADMIN, server: s });
    const dialog = within(await screen.findByRole('dialog'));
    expect(dialog.getByText('Add transaction')).toBeInTheDocument();

    await user.click(dialog.getByRole('button', { name: /save|record/i }));
    expect(await dialog.findByText('Select an account')).toBeInTheDocument();
    expect(s.calls('POST', '/transactions')).toHaveLength(0);

    await user.click(dialog.getByRole('combobox', { name: 'Account' }));
    await user.click(await screen.findByRole('option', { name: 'Broker' }));
    await user.type(dialog.getByRole('combobox', { name: /Investment/ }), 'Sample');
    await user.click(await screen.findByRole('option', { name: /Sample Industries/ }));
    await user.type(dialog.getByLabelText('Quantity'), '10');
    await user.type(dialog.getByLabelText('Price per unit'), '1234.50');
    await user.click(dialog.getByRole('button', { name: /save|record/i }));

    await waitFor(() => expect(s.calls('POST', '/transactions')).toHaveLength(1));
    const req = s.calls('POST', '/transactions')[0];
    expect(req.body).toMatchObject({ familyMemberId: 10, accountId: 100, instrumentId: 1000, type: 'BUY', quantity: '10', price: '1234.50' });
    expect(req.headers['idempotency-key']).toMatch(/^[0-9a-f-]{36}$/);
    expect(await screen.findByText(/Transaction recorded and holdings updated/)).toBeInTheDocument();
  });

  it('shows the server reason when the ledger rejects an entry', async () => {
    const s = server().on('POST /transactions', { status: 422, body: { status: 422, code: 'INSUFFICIENT_QUANTITY', message: 'Cannot sell 50: only 10 held on 01 Dec 2026' } });
    const { user } = renderApp('/transactions?new=1', { user: ADMIN, server: s });
    const dialog = within(await screen.findByRole('dialog'));
    await user.click(dialog.getByRole('combobox', { name: 'Account' }));
    await user.click(await screen.findByRole('option', { name: 'Broker' }));
    await user.type(dialog.getByRole('combobox', { name: /Investment/ }), 'Sample');
    await user.click(await screen.findByRole('option', { name: /Sample Industries/ }));
    await user.click(dialog.getByRole('combobox', { name: 'Transaction type' }));
    await user.click(await screen.findByRole('option', { name: 'Sell' }));
    await user.type(dialog.getByLabelText('Quantity'), '50');
    await user.type(dialog.getByLabelText('Price per unit'), '1300');
    await user.click(dialog.getByRole('button', { name: /save|record/i }));
    expect(await dialog.findByText('Cannot sell 50: only 10 held on 01 Dec 2026')).toBeInTheDocument();
    expect(screen.getByRole('dialog')).toBeInTheDocument();                                      // nothing lost; the user can fix it
  });
});

describe('what each role can see', () => {
  it('hides changes from read-only users', async () => {
    renderApp('/transactions', { user: READER, server: server() });
    expect(await screen.findByText('Sample Industries')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Add Investment' })).not.toBeInTheDocument();
    expect(screen.queryByText('Users & Access')).not.toBeInTheDocument();
  });

  it('keeps non-administrators out of admin pages', async () => {
    const s = server().on('GET /portfolio/summary', { status: 403, body: { status: 403, code: 'FORBIDDEN', message: 'no' } });
    renderApp('/admin/users', { user: READER, server: s });
    await waitFor(() => expect(screen.queryByRole('heading', { name: /Users/ })).not.toBeInTheDocument());
    expect(s.requests.some((r) => r.path.startsWith('/admin/'))).toBe(false);
  });

  it('shows the admin section to administrators', async () => {
    renderApp('/transactions', { user: ADMIN, server: server() });
    expect(await screen.findByText('Users & Access')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Add Investment' })).toBeInTheDocument();
  });
});
