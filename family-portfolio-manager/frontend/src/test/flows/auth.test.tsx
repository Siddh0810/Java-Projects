import { screen, waitFor } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { ADMIN, DAY, HISTORY, MEMBERS, page, RETURNS, summary } from '../fixtures';
import { renderApp } from '../render';
import { FakeServer } from '../server';

function dashboardRoutes(s: FakeServer) {
  return s.on('GET /family-members', MEMBERS).on('GET /portfolio/summary', summary()).on('GET /portfolio/holdings', [])
    .on('GET /analytics/returns', RETURNS).on('GET /portfolio/day-change', DAY).on('GET /transactions', page([]))
    .on('GET /portfolio/history', HISTORY);
}

describe('signing in', () => {
  it('sends a signed-out visitor to the login page', async () => {
    renderApp('/transactions');
    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
  });

  it('validates the form before calling the server', async () => {
    const { user, server } = renderApp('/login');
    await user.click(await screen.findByRole('button', { name: 'Sign in' }));
    expect(await screen.findByText('Enter a valid email')).toBeInTheDocument();
    expect(screen.getByText('Required')).toBeInTheDocument();
    await user.type(screen.getByLabelText('Email'), 'not-an-email');
    await user.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByText('Enter a valid email')).toBeInTheDocument();
    expect(server.calls('POST', '/auth/login')).toHaveLength(0);
  });

  it('shows the server message when the password is wrong', async () => {
    const server = new FakeServer().on('POST /auth/login', { status: 401, body: { status: 401, code: 'BAD_CREDENTIALS', message: 'Invalid email or password' } });
    const { user } = renderApp('/login', { server });
    await user.type(await screen.findByLabelText('Email'), 'admin@example.test');
    await user.type(screen.getByLabelText('Password'), 'wrong');
    await user.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByText('Invalid email or password')).toBeInTheDocument();
  });

  it('signs in, opens the dashboard and sends the token with every request', async () => {
    const server = dashboardRoutes(new FakeServer())
      .on('POST /auth/login', { accessToken: 'token-abc', tokenType: 'Bearer', expiresIn: 900, user: ADMIN });
    const { user } = renderApp('/login', { server });
    await user.type(await screen.findByLabelText('Email'), 'admin@example.test');
    await user.type(screen.getByLabelText('Password'), 'Admin-Pass-123');
    await user.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByRole('heading', { name: 'Dashboard' })).toBeInTheDocument();
    expect(server.calls('POST', '/auth/login')[0].body).toEqual({ email: 'admin@example.test', password: 'Admin-Pass-123' });
    await waitFor(() => expect(server.calls('GET', '/portfolio/summary').length).toBeGreaterThan(0));
    expect(server.calls('GET', '/portfolio/summary').every((r) => r.auth === 'Bearer token-abc')).toBe(true);
  });

  it('renews an expired access token once and retries the request', async () => {
    let first = true;
    const server = dashboardRoutes(new FakeServer()).on('GET /portfolio/summary', () => {
      if (first) { first = false; return { status: 401, body: { status: 401, code: 'UNAUTHENTICATED', message: 'expired' } }; }
      return summary();
    });
    renderApp('/', { user: ADMIN, server });
    expect(await screen.findByText('₹2,36,500.00')).toBeInTheDocument();
    expect(server.calls('POST', '/auth/refresh').length).toBeGreaterThanOrEqual(2);       // restore session + renew
  });
});

describe('creating a family space', () => {
  it('enforces the password rules, matching confirmation and terms', async () => {
    const server = new FakeServer().on('GET /auth/registration-status', { registrationOpen: true, bootstrapRequired: true, inviteRequired: false });
    const { user } = renderApp('/register', { server });
    expect(await screen.findByText(/This is the first account/)).toBeInTheDocument();
    await user.type(screen.getByLabelText('Your name'), 'Asha');
    await user.type(screen.getByLabelText('Email'), 'asha@example.test');
    await user.type(screen.getByLabelText('Password'), 'short');
    await user.click(screen.getByRole('button', { name: /create family space/i }));
    expect(await screen.findByText('At least 10 characters')).toBeInTheDocument();
    await user.clear(screen.getByLabelText('Password'));
    await user.type(screen.getByLabelText('Password'), 'alllowercase1');
    await user.click(screen.getByRole('button', { name: /create family space/i }));
    expect(await screen.findByText('Include an upper-case letter')).toBeInTheDocument();
    await user.clear(screen.getByLabelText('Password'));
    await user.type(screen.getByLabelText('Password'), 'Valid-Pass-123');
    await user.type(screen.getByLabelText('Confirm password'), 'Valid-Pass-124');
    await user.click(screen.getByRole('button', { name: /create family space/i }));
    expect(await screen.findByText('Passwords do not match')).toBeInTheDocument();
    expect(screen.getByText('Please accept the terms and privacy notice')).toBeInTheDocument();
    expect(server.calls('POST', '/auth/register')).toHaveLength(0);
  });

  it('creates the family space with its name once the terms are accepted', async () => {
    const server = new FakeServer().on('GET /auth/registration-status', { registrationOpen: true, bootstrapRequired: false, inviteRequired: false })
      .on('POST /auth/register', { status: 201, body: { id: 5 } });
    const { user } = renderApp('/register', { server });
    await user.type(await screen.findByLabelText('Family name'), 'Sharma family');
    await user.type(screen.getByLabelText('Your name'), 'Asha');
    await user.type(screen.getByLabelText('Email'), 'asha@example.test');
    await user.type(screen.getByLabelText('Password'), 'Valid-Pass-123');
    await user.type(screen.getByLabelText('Confirm password'), 'Valid-Pass-123');
    await user.click(screen.getByRole('checkbox'));
    await user.click(screen.getByRole('button', { name: /create family space/i }));
    expect(await screen.findByText(/Your family space is ready/)).toBeInTheDocument();
    expect(server.calls('POST', '/auth/register')[0].body).toMatchObject({ householdName: 'Sharma family', fullName: 'Asha', acceptTerms: true });
  });

  it('tells people when sign-up needs an invite', async () => {
    const server = new FakeServer().on('GET /auth/registration-status', { registrationOpen: false, bootstrapRequired: false, inviteRequired: true });
    renderApp('/register', { server });
    expect(await screen.findByText(/Sign-up needs an invite link/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /create family space/i })).toBeDisabled();
  });

  it('sends the invite token from a join link', async () => {
    const server = new FakeServer().on('POST /auth/invite-check', { valid: true, expiresAt: '2026-12-19T00:00:00Z' })
      .on('POST /auth/register', { status: 201, body: { id: 6 } });
    const { user } = renderApp('/join/tok-123', { server });
    expect(await screen.findByText(/You have been invited/)).toBeInTheDocument();
    expect(server.calls('POST', '/auth/invite-check')[0].body).toEqual({ token: 'tok-123' });
    await user.type(screen.getByLabelText('Your name'), 'Ravi');
    await user.type(screen.getByLabelText('Email'), 'ravi@example.test');
    await user.type(screen.getByLabelText('Password'), 'Valid-Pass-123');
    await user.type(screen.getByLabelText('Confirm password'), 'Valid-Pass-123');
    await user.click(screen.getByRole('checkbox'));
    await user.click(screen.getByRole('button', { name: /create family space/i }));
    await waitFor(() => expect(server.calls('POST', '/auth/register')).toHaveLength(1));
    expect(server.calls('POST', '/auth/register')[0].body).toMatchObject({ inviteToken: 'tok-123' });
  });

  it('explains when an invite link no longer works', async () => {
    const server = new FakeServer().on('POST /auth/invite-check', { valid: false });
    renderApp('/join/old', { server });
    expect(await screen.findByText(/This invite link is not valid any more/)).toBeInTheDocument();
    expect(screen.queryByLabelText('Your name')).not.toBeInTheDocument();
  });

  it('shows the terms page without signing in', async () => {
    renderApp('/terms');
    expect(await screen.findByRole('heading', { name: 'Terms and privacy' })).toBeInTheDocument();
    expect(screen.getByText(/Anyone who controls the server/)).toBeInTheDocument();
  });
});
