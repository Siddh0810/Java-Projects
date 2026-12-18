import { screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { ADMIN, DAY, HISTORY, MEMBERS, page, RETURNS, summary } from '../fixtures';
import { renderApp } from '../render';
import { FakeServer } from '../server';

function dashboardRoutes(s: FakeServer) {
  return s.on('GET /family-members', MEMBERS).on('GET /portfolio/summary', summary()).on('GET /portfolio/holdings', [])
    .on('GET /analytics/returns', RETURNS).on('GET /portfolio/day-change', DAY).on('GET /transactions', page([]))
    .on('GET /portfolio/history', HISTORY);
}
const TOKENS = { accessToken: 'token-2fa', tokenType: 'Bearer', expiresIn: 900, user: { ...ADMIN, twoFactorEnabled: true } };

async function enterPassword(user: ReturnType<typeof renderApp>['user']) {
  await user.type(await screen.findByLabelText('Email'), 'admin@example.test');
  await user.type(screen.getByLabelText('Password'), 'Admin-Pass-123');
  await user.click(screen.getByRole('button', { name: 'Sign in' }));
}

describe('two-step sign-in', () => {
  it('asks for the code after the password and only then opens the app', async () => {
    const server = dashboardRoutes(new FakeServer())
      .on('POST /auth/login', { twoFactorRequired: true, challenge: 'ticket-1', expiresIn: 300 })
      .on('POST /auth/login/verify', (r: { body: { code: string } }) => r.body.code === '123456' ? TOKENS
        : { status: 401, body: { status: 401, code: 'TWO_FACTOR_CODE', message: 'That code is not right.' } });
    const { user } = renderApp('/login', { server });
    await enterPassword(user);
    expect(await screen.findByRole('heading', { name: 'Enter your code' })).toBeInTheDocument();
    const box = screen.getByLabelText('6-digit code');
    await user.type(box, '12a34');                                   // letters are ignored
    expect(box).toHaveValue('1234');
    expect(screen.getByRole('button', { name: 'Verify' })).toBeDisabled();
    await user.type(box, '99');
    await user.click(screen.getByRole('button', { name: 'Verify' }));
    expect(await screen.findByText('That code is not right.')).toBeInTheDocument();
    await user.clear(box);
    await user.type(box, '123456');
    await user.click(screen.getByRole('button', { name: 'Verify' }));
    await waitFor(() => expect(screen.queryByRole('heading', { name: 'Enter your code' })).not.toBeInTheDocument());
    expect(server.calls('POST', '/auth/login/verify').map((c) => c.body)).toEqual([
      { challenge: 'ticket-1', code: '123499' }, { challenge: 'ticket-1', code: '123456' }]);
  });

  it('takes a recovery code instead, and starts again when the ticket has expired', async () => {
    const server = dashboardRoutes(new FakeServer())
      .on('POST /auth/login', { twoFactorRequired: true, challenge: 'ticket-2', expiresIn: 300 })
      .on('POST /auth/login/verify', { status: 401, body: { status: 401, code: 'TWO_FACTOR_EXPIRED', message: 'This sign-in has expired. Please enter your password again.' } });
    const { user } = renderApp('/login', { server });
    await enterPassword(user);
    await user.click(await screen.findByRole('button', { name: /Use a recovery code/ }));
    await user.type(screen.getByLabelText('Recovery code'), 'abcd-efgh-jkmn');
    await user.click(screen.getByRole('button', { name: 'Verify' }));
    expect(server.calls('POST', '/auth/login/verify')[0].body).toEqual({ challenge: 'ticket-2', code: 'ABCD-EFGH-JKMN' });
    expect(await screen.findByText(/has expired/)).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Sign in' })).toBeInTheDocument();       // back to the password
  });

  it('sets it up from Settings: password, key, first code, recovery codes', async () => {
    const codes = Array.from({ length: 10 }, (_, i) => `AAAA-BBBB-CC${String(i).padStart(2, '2')}`);
    const server = new FakeServer()
      .on('GET /auth/2fa', { enabled: false, recoveryCodesLeft: 0, requiredByFamily: false, available: true })
      .on('GET /household/security', { requireTwoFactor: false })
      .on('POST /auth/2fa/setup', { secret: 'JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP', otpauthUri: 'otpauth://totp/x', account: 'admin@example.test', issuer: 'Family Wealth' })
      .on('POST /auth/2fa/enable', { codes });
    const { user } = renderApp('/settings', { user: ADMIN, server });
    await user.click(await screen.findByRole('button', { name: 'Set up two-step sign-in' }));
    const dialog = within(await screen.findByRole('dialog'));
    await user.type(dialog.getByLabelText('Your password'), 'Admin-Pass-123');
    await user.click(dialog.getByRole('button', { name: 'Continue' }));
    expect(await dialog.findByLabelText('Setup key')).toHaveTextContent('JBSW Y3DP EHPK 3PXP JBSW Y3DP EHPK 3PXP');
    expect(dialog.getByRole('link', { name: 'Open in authenticator app' })).toHaveAttribute('href', 'otpauth://totp/x');
    await user.type(dialog.getByLabelText('6-digit code from the app'), '654321');
    await user.click(dialog.getByRole('button', { name: 'Switch on' }));
    const list = within(await dialog.findByRole('list', { name: 'Recovery codes' }));
    expect(list.getAllByRole('listitem')).toHaveLength(10);
    expect(server.calls('POST', '/auth/2fa/setup')[0].body).toEqual({ password: 'Admin-Pass-123' });
    expect(server.calls('POST', '/auth/2fa/enable')[0].body).toEqual({ code: '654321' });
  });

  it('when the family requires it, shows only the setup screen until it is on', async () => {
    const server = new FakeServer().on('GET /auth/2fa', { enabled: false, recoveryCodesLeft: 0, requiredByFamily: true, available: true });
    server.fallback('POST /auth/refresh', { ...TOKENS, user: { ...ADMIN, twoFactorEnabled: false, twoFactorRequired: true } });
    renderApp('/', { user: { ...ADMIN, twoFactorEnabled: false, twoFactorRequired: true }, server });
    expect(await screen.findByRole('heading', { name: 'Set up two-step sign-in' })).toBeInTheDocument();
    expect(screen.getByText(/Your family has asked everyone/)).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: /Dashboard/ })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Sign out' })).toBeInTheDocument();
  });

  it('switches to the setup screen when the server says it became required', async () => {
    let required = false;
    const server = dashboardRoutes(new FakeServer())
      .on('GET /portfolio/summary', () => required
        ? { status: 403, body: { status: 403, code: 'TWO_FACTOR_SETUP_REQUIRED', message: 'Your family requires two-step sign-in.' } } : summary())
      .on('GET /auth/me', () => ({ ...ADMIN, twoFactorEnabled: false, twoFactorRequired: true }));
    required = true;
    renderApp('/', { user: ADMIN, server });
    expect(await screen.findByRole('heading', { name: 'Set up two-step sign-in' })).toBeInTheDocument();
  });

  it('lets an administrator reset someone who lost their phone', async () => {
    const ravi = { id: 9, email: 'ravi@example.test', fullName: 'Ravi', roles: ['FAMILY_MEMBER'], enabled: true, twoFactorEnabled: true };
    const server = new FakeServer().on('GET /admin/users', [{ ...ADMIN, twoFactorEnabled: true }, ravi]).on('GET /family-members', MEMBERS)
      .on('POST /admin/users/:id/two-factor/reset', { status: 204, body: '' });
    const { user } = renderApp('/admin/users', { user: ADMIN, server });
    const row = (await screen.findByText('ravi@example.test')).closest('tr')!;
    expect(within(row).getByText('On')).toBeInTheDocument();
    const adminRow = screen.getByText('admin@example.test').closest('tr')!;
    expect(within(adminRow).queryByRole('button', { name: 'Reset' })).not.toBeInTheDocument();      // not for yourself
    await user.click(within(row).getByRole('button', { name: 'Reset' }));
    await user.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Reset' }));
    await waitFor(() => expect(server.calls('POST', '/admin/users/9/two-factor/reset')).toHaveLength(1));
    expect(await screen.findByText('Two-step sign-in reset for Ravi.')).toBeInTheDocument();
  });
});
