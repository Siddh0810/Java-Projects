import { screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import type { UserView } from '../../api/types';
import { ADMIN, MEMBERS, MEMBER_USER, page, summary } from '../fixtures';
import { renderApp } from '../render';
import { FakeServer } from '../server';

const OWNER: UserView = { ...ADMIN, roles: ['ADMIN', 'PLATFORM_ADMIN'] };

function dashboard(s: FakeServer) {
  return s.on('GET /family-members', MEMBERS).on('GET /portfolio/summary', summary()).on('GET /portfolio/holdings', [])
    .on('GET /analytics/returns', { status: 404 }).on('GET /portfolio/day-change', { status: 404 }).on('GET /transactions', page([]))
    .on('GET /portfolio/history', { status: 404 });
}

describe('several families on one app', () => {
  it('shows the family name and only the menus the role allows', async () => {
    renderApp('/', { user: ADMIN, server: dashboard(new FakeServer()).on('GET /household', { id: 1, name: 'Mehta family', createdAt: '2026-01-01T00:00:00Z', members: 2, users: 1 }) });
    expect(await screen.findByText('Mehta family')).toBeInTheDocument();
    expect(screen.getAllByText('Users & Access').length).toBeGreaterThan(0);
    expect(screen.queryByText('Families & Invites')).not.toBeInTheDocument();
    expect(screen.queryByText('Market Data')).not.toBeInTheDocument();
  });

  it('gives the platform administrator the platform menu', async () => {
    renderApp('/', { user: OWNER, server: dashboard(new FakeServer()) });
    expect((await screen.findAllByText('Families & Invites')).length).toBeGreaterThan(0);
    expect(screen.getAllByText('Market Data').length).toBeGreaterThan(0);
  });

  it('keeps family administrators out of platform pages', async () => {
    renderApp('/platform/families', { user: ADMIN, server: dashboard(new FakeServer()) });
    expect(await screen.findByRole('heading', { name: 'Dashboard' })).toBeInTheDocument();
  });

  it('lists families without finances, switches sign-up and creates an invite link', async () => {
    let mode = 'INVITE_ONLY';
    const server = new FakeServer()
      .on('GET /platform/households', [{ id: 1, name: 'Shah family', createdAt: '2026-01-01T00:00:00Z', members: 3, users: 2, lastSignIn: '2026-12-11T09:00:00Z' }])
      .on('GET /platform/invites', [])
      .on('GET /platform/signup', () => ({ mode, fromEnvironment: false }))
      .on('PUT /platform/signup', (r: { body: unknown }) => { mode = (r.body as { mode: string }).mode; return { mode, fromEnvironment: false }; })
      .on('POST /platform/invites', { status: 201, body: { token: 'raw', link: 'https://family.example/join/raw',
        invite: { id: 9, createdAt: '2026-12-12T00:00:00Z', expiresAt: '2026-12-19T00:00:00Z', status: 'OPEN' } } });
    const { user } = renderApp('/platform/families', { user: OWNER, server });
    const table = (await screen.findByText('Shah family')).closest('table')!;
    expect(within(table).getByText('3')).toBeInTheDocument();
    expect(within(table).queryByText(/₹/)).not.toBeInTheDocument();

    await user.click(screen.getByRole('checkbox', { name: /Invite only/ }));
    await waitFor(() => expect(server.calls('PUT', '/platform/signup')[0].body).toEqual({ mode: 'OPEN' }));
    expect(await screen.findByText(/Anyone with the address can sign up/)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Create invite link' }));
    await user.type(screen.getByLabelText(/Note/), 'For the Mehtas');
    await user.click(screen.getByRole('button', { name: 'Create link' }));
    expect(await screen.findByDisplayValue('https://family.example/join/raw')).toBeInTheDocument();
    expect(server.calls('POST', '/platform/invites')[0].body).toMatchObject({ note: 'For the Mehtas', validDays: 7 });
  });

  it('asks for the family name and password before deleting the family space', async () => {
    const server = new FakeServer().on('GET /household', { id: 1, name: 'Mehta family', createdAt: '2026-01-01T00:00:00Z', members: 2, users: 1 })
      .on('POST /household/delete', { status: 204 }).on('POST /auth/logout', { status: 204 });
    const { user } = renderApp('/settings', { user: ADMIN, server });
    await user.click(await screen.findByRole('button', { name: /Delete family space/ }));
    const dialog = await screen.findByRole('dialog');
    const confirm = within(dialog).getByRole('button', { name: 'Delete everything' });
    expect(confirm).toBeDisabled();
    await user.type(within(dialog).getByLabelText(/Type the family name/), 'Mehta famil');
    await user.type(within(dialog).getByLabelText('Your password'), 'Mehta-Pass-123');
    expect(confirm).toBeDisabled();
    await user.type(within(dialog).getByLabelText(/Type the family name/), 'y');
    expect(confirm).toBeEnabled();
    await user.click(confirm);
    await waitFor(() => expect(server.calls('POST', '/household/delete')).toHaveLength(1));
    expect(server.calls('POST', '/household/delete')[0].body).toEqual({ confirmName: 'Mehta family', password: 'Mehta-Pass-123' });
    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
  });

  it('shows family members the family name but no export or delete', async () => {
    renderApp('/settings', { user: MEMBER_USER });
    expect(await screen.findByRole('heading', { name: 'Your family' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Delete family space/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Download all family data/ })).not.toBeInTheDocument();
  });
});

describe('users of a family that runs the app', () => {
  it('does not let a second family administrator manage the platform administrator', async () => {
    const owner: UserView = { id: 1, email: 'owner@example.test', fullName: 'Owner', roles: ['ADMIN', 'PLATFORM_ADMIN'], enabled: true };
    const second: UserView = { id: 2, email: 'admin2@example.test', fullName: 'Second', roles: ['ADMIN'], enabled: true };
    const server = new FakeServer().on('GET /admin/users', [owner, second]).on('GET /family-members', MEMBERS);
    renderApp('/admin/users', { user: second, server });
    const ownerRow = (await screen.findByText('owner@example.test')).closest('tr')!;
    expect(within(ownerRow).getByText('Runs the app')).toBeInTheDocument();
    expect(within(ownerRow).queryByRole('button', { name: 'Manage' })).not.toBeInTheDocument();
    expect(within(screen.getByText('admin2@example.test').closest('tr')!).getByRole('button', { name: 'Manage' })).toBeInTheDocument();
  });
});

describe('manual prices for a family administrator', () => {
  it('shows prices but not exchange rates, and explains the rule', async () => {
    renderApp('/admin/prices', { user: ADMIN });
    expect(await screen.findByRole('heading', { name: 'Manual Prices' })).toBeInTheDocument();
    expect(screen.getByText(/no other family holds or watches/)).toBeInTheDocument();
    expect(screen.queryByText('Exchange rate to INR')).not.toBeInTheDocument();
  });

  it('shows exchange rates to the platform administrator', async () => {
    renderApp('/admin/prices', { user: OWNER });
    expect(await screen.findByText('Exchange rate to INR')).toBeInTheDocument();
  });
});

describe('private instruments', () => {
  const shared = { id: 1, assetType: 'STOCK', name: 'Infosys Ltd', symbol: 'INFY', exchange: 'NSE', currency: 'INR', active: true, privateToFamily: false };
  const mine = { id: 2, assetType: 'STOCK', name: 'Mehta Private Ltd', currency: 'INR', active: true, privateToFamily: true };

  it('marks private instruments and lets a family administrator edit only those', async () => {
    const server = new FakeServer().on('GET /instruments', page([shared, mine]));
    renderApp('/instruments', { user: ADMIN, server });
    const privRow = (await screen.findByText('Mehta Private Ltd')).closest('tr')!;
    expect(within(privRow).getByText('Private')).toBeInTheDocument();
    expect(within(privRow).getByRole('button', { name: 'Edit' })).toBeInTheDocument();
    expect(within(screen.getByText('Infosys Ltd').closest('tr')!).queryByRole('button', { name: 'Edit' })).not.toBeInTheDocument();
  });

  it('lets the platform administrator edit shared instruments', async () => {
    const server = new FakeServer().on('GET /instruments', page([shared]));
    renderApp('/instruments', { user: OWNER, server });
    expect(within((await screen.findByText('Infosys Ltd')).closest('tr')!).getByRole('button', { name: 'Edit' })).toBeInTheDocument();
  });
});
