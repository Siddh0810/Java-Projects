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

describe('registration form', () => {
  it('enforces the password rules and matching confirmation', async () => {
    const server = new FakeServer().on('GET /auth/registration-status', { registrationOpen: true, bootstrapRequired: true });
    const { user } = renderApp('/register', { server });
    expect(await screen.findByText(/will become the family administrator/)).toBeInTheDocument();
    await user.type(screen.getByLabelText('Full name'), 'Asha');
    await user.type(screen.getByLabelText('Email'), 'asha@example.test');
    await user.type(screen.getByLabelText('Password'), 'short');
    await user.click(screen.getByRole('button', { name: /create account/i }));
    expect(await screen.findByText('At least 10 characters')).toBeInTheDocument();
    await user.clear(screen.getByLabelText('Password'));
    await user.type(screen.getByLabelText('Password'), 'alllowercase1');
    await user.click(screen.getByRole('button', { name: /create account/i }));
    expect(await screen.findByText('Include an upper-case letter')).toBeInTheDocument();
    await user.clear(screen.getByLabelText('Password'));
    await user.type(screen.getByLabelText('Password'), 'Valid-Pass-123');
    await user.type(screen.getByLabelText('Confirm password'), 'Valid-Pass-124');
    await user.click(screen.getByRole('button', { name: /create account/i }));
    expect(await screen.findByText('Passwords do not match')).toBeInTheDocument();
    expect(server.calls('POST', '/auth/register')).toHaveLength(0);
  });

  it('tells people when self-registration is closed', async () => {
    const server = new FakeServer().on('GET /auth/registration-status', { registrationOpen: false, bootstrapRequired: false });
    renderApp('/register', { server });
    expect(await screen.findByText(/Self-registration is disabled/)).toBeInTheDocument();
  });
});
