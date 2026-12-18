import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { TOUR_STEPS } from '../../components/Tour';
import { ADMIN, DAY, HISTORY, MEMBER_USER, MEMBERS, page, RETURNS, summary } from '../fixtures';
import { renderApp } from '../render';
import { FakeServer } from '../server';

function dashboard(s = new FakeServer()) {
  return s.on('GET /family-members', MEMBERS).on('GET /portfolio/summary', summary()).on('GET /portfolio/holdings', [])
    .on('GET /analytics/returns', RETURNS).on('GET /portfolio/day-change', DAY).on('GET /transactions', page([])).on('GET /portfolio/history', HISTORY)
    .on('PUT /auth/me/tour', (r: { body: { completed: boolean } }) => ({ ...ADMIN, tourCompleted: r.body.completed }));
}
const ADMIN_STEPS = TOUR_STEPS.length, MEMBER_STEPS = TOUR_STEPS.filter((s) => !s.adminOnly).length;

/** Finishing the tour is saved with fetch keepalive (it must survive leaving the page), so it is watched here. */
let saves: { url: string; body: unknown }[] = [];
beforeEach(() => {
  saves = [];
  const mem = new Map<string, string>();
  vi.stubGlobal('localStorage', { getItem: (k: string) => mem.get(k) ?? null, setItem: (k: string, v: string) => { mem.set(k, v); },
    removeItem: (k: string) => { mem.delete(k); }, clear: () => mem.clear(), key: () => null, length: 0 });
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    saves.push({ url, body: init?.body ? JSON.parse(String(init.body)) : undefined });
    return new Response(JSON.stringify({ ...ADMIN, tourCompleted: true }), { status: 200, headers: { 'Content-Type': 'application/json' } });
  }));
});
afterEach(() => vi.unstubAllGlobals());

describe('first-time tour', () => {
  it('starts for a new person, moves with Next and Back, and is remembered when skipped', async () => {
    const s = dashboard();
    const { user } = renderApp('/', { user: { ...ADMIN, tourCompleted: false }, server: s });
    const card = within(await screen.findByRole('dialog', { name: 'Welcome to Family Wealth' }));
    expect(card.getByText(`1 / ${ADMIN_STEPS}`)).toBeInTheDocument();
    expect(card.getByRole('button', { name: 'Back' })).toBeDisabled();
    await user.click(card.getByRole('button', { name: 'Next' }));
    const next = within(await screen.findByRole('dialog', { name: 'Dashboard' }));
    expect(next.getByText(/family's total value/)).toBeInTheDocument();
    await user.click(next.getByRole('button', { name: 'Back' }));
    await user.click(within(await screen.findByRole('dialog', { name: 'Welcome to Family Wealth' })).getByRole('button', { name: 'Skip tour' }));
    await waitFor(() => expect(screen.queryByRole('dialog', { name: /Welcome/ })).not.toBeInTheDocument());
    expect(saves).toEqual([{ url: '/api/v1/auth/me/tour', body: { completed: true } }]);
  });

  it('works from the keyboard: arrows move, Esc skips', async () => {
    const s = dashboard();
    renderApp('/', { user: { ...ADMIN, tourCompleted: false }, server: s });
    await screen.findByRole('dialog', { name: 'Welcome to Family Wealth' });
    fireEvent.keyDown(window, { key: 'ArrowRight' });
    fireEvent.keyDown(window, { key: 'ArrowRight' });
    expect(await screen.findByRole('dialog', { name: 'Family Members' })).toBeInTheDocument();
    fireEvent.keyDown(window, { key: 'ArrowLeft' });
    expect(await screen.findByRole('dialog', { name: 'Dashboard' })).toBeInTheDocument();
    fireEvent.keyDown(window, { key: 'Escape' });
    await waitFor(() => expect(screen.queryByRole('dialog', { name: 'Dashboard' })).not.toBeInTheDocument());
    expect(saves).toHaveLength(1);
  });

  it('shows family members only the parts they can use', async () => {
    renderApp('/', { user: { ...MEMBER_USER, tourCompleted: false }, server: dashboard() });
    const card = within(await screen.findByRole('dialog', { name: 'Welcome to Family Wealth' }));
    expect(card.getByText(`1 / ${MEMBER_STEPS}`)).toBeInTheDocument();
    expect(MEMBER_STEPS).toBeLessThan(ADMIN_STEPS);
  });

  it('does not come back after a reload right after skipping, and tells the server then', async () => {
    renderApp('/', { user: { ...ADMIN, tourCompleted: false }, server: dashboard() });
    localStorage.setItem(`fw-tour-done-${ADMIN.id}`, '1');            // skipped here, but the save never landed
    await screen.findByRole('button', { name: 'Account menu' });
    await waitFor(() => expect(saves).toHaveLength(1));
    expect(screen.queryByRole('dialog', { name: 'Welcome to Family Wealth' })).not.toBeInTheDocument();
  });

  it('does not show again once done, but can be started from the account menu', async () => {
    const { user } = renderApp('/', { user: { ...ADMIN, tourCompleted: true }, server: dashboard() });
    await screen.findByRole('button', { name: 'Account menu' });
    expect(screen.queryByRole('dialog', { name: 'Welcome to Family Wealth' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Account menu' }));
    await user.click(await screen.findByRole('menuitem', { name: 'Take the tour' }));
    expect(await screen.findByRole('dialog', { name: 'Welcome to Family Wealth' })).toBeInTheDocument();
  });

  it('ends on Help, with the video chapters and how the parts connect', async () => {
    const s = dashboard();
    renderApp('/', { user: { ...ADMIN, tourCompleted: false }, server: s });
    await screen.findByRole('dialog', { name: 'Welcome to Family Wealth' });
    for (let i = 1; i < ADMIN_STEPS; i++) fireEvent.keyDown(window, { key: 'ArrowRight' });
    const last = within(await screen.findByRole('dialog', { name: "You're ready" }));
    fireEvent.click(last.getByRole('button', { name: 'Open Help' }));
    expect(await screen.findByRole('heading', { name: 'Help' })).toBeInTheDocument();
    const chapters = within(screen.getByRole('list', { name: 'Chapters' }));
    expect(chapters.getAllByRole('button')).toHaveLength(14);
    expect(chapters.getByText('Import: broker reports and CAS').closest('[role="button"]')).toHaveTextContent('0:50');
    expect(screen.getByText(/Members own accounts; transactions in those accounts/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Emergency file/ })).toBeInTheDocument();          // admin sees admin parts
    await waitFor(() => expect(saves).toHaveLength(1));
  });
});
