import { act, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { resetSessionState } from '../../auth/session';
import { ADMIN, MEMBERS } from '../fixtures';
import { renderApp } from '../render';
import { FakeServer } from '../server';

const MIN = 60 * 1000;

function server() {
  return new FakeServer().on('GET /family-members', MEMBERS).on('POST /auth/logout', { status: 204 });
}

describe('automatic sign-out', () => {
  beforeEach(() => {
    vi.useFakeTimers({ shouldAdvanceTime: true, toFake: ['setInterval', 'clearInterval', 'setTimeout', 'clearTimeout', 'Date'] });
    resetSessionState(Date.now());
  });
  afterEach(() => vi.useRealTimers());

  it('warns two minutes before and signs out after 30 minutes without activity', async () => {
    const s = server();
    renderApp('/family', { user: ADMIN, server: s });
    expect(await screen.findByRole('heading', { name: 'Family Members' })).toBeInTheDocument();

    await act(async () => { vi.advanceTimersByTime(27 * MIN); });
    expect(screen.queryByText('Still there?')).not.toBeInTheDocument();
    await act(async () => { vi.advanceTimersByTime(1.5 * MIN); });
    expect(await screen.findByText('Still there?')).toBeInTheDocument();

    await act(async () => { vi.advanceTimersByTime(2 * MIN); });
    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
    expect(screen.getByText(/signed out after a period of inactivity/)).toBeInTheDocument();
    expect(s.calls('POST', '/auth/logout')).toHaveLength(1);
  });

  it('keeps the user signed in while they are active', async () => {
    renderApp('/family', { user: ADMIN, server: server() });
    expect(await screen.findByRole('heading', { name: 'Family Members' })).toBeInTheDocument();
    for (let i = 0; i < 6; i++) {
      await act(async () => { vi.advanceTimersByTime(10 * MIN); window.dispatchEvent(new Event('keydown')); });
    }
    expect(screen.getByRole('heading', { name: 'Family Members' })).toBeInTheDocument();   // an hour later, still in
  });

  it('"Stay signed in" resets the clock', async () => {
    renderApp('/family', { user: ADMIN, server: server() });
    expect(await screen.findByRole('heading', { name: 'Family Members' })).toBeInTheDocument();
    await act(async () => { vi.advanceTimersByTime(29 * MIN); });
    const stay = await screen.findByRole('button', { name: 'Stay signed in' });
    await act(async () => { stay.click(); });
    await act(async () => { vi.advanceTimersByTime(20 * MIN); });
    expect(screen.queryByText('Still there?')).not.toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Family Members' })).toBeInTheDocument();
  });

  it('signs out when another tab signs out', async () => {
    renderApp('/family', { user: ADMIN, server: server() });
    expect(await screen.findByRole('heading', { name: 'Family Members' })).toBeInTheDocument();
    await act(async () => { window.dispatchEvent(new StorageEvent('storage', { key: 'fw-logout', newValue: String(Date.now()) })); });
    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
  });

  it('explains when the server ended the sign-in', async () => {
    const s = server()
      .on('GET /family-members', { status: 401, body: { status: 401, code: 'UNAUTHENTICATED', message: 'Authentication required' } });
    let restored = false;
    s.on('POST /auth/refresh', () => {
      if (!restored) { restored = true; return { accessToken: 't', tokenType: 'Bearer', expiresIn: 900, user: ADMIN }; }
      return { status: 401, body: { status: 401, code: 'SESSION_EXPIRED', message: 'Your sign-in has expired. Please sign in again.' } };
    });
    renderApp('/family', { user: ADMIN, server: s });
    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
    expect(screen.getByText(/Your sign-in has expired/)).toBeInTheDocument();
  });
});
