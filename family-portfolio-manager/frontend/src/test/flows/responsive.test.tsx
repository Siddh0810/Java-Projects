import { screen, within } from '@testing-library/react';
import { afterEach, describe, expect, it } from 'vitest';
import { setViewport } from '../browser';
import { ADMIN, DAY, HISTORY, MEMBERS, page, RETURNS, summary } from '../fixtures';
import { renderApp } from '../render';
import { FakeServer } from '../server';

function server() {
  return new FakeServer().on('GET /family-members', MEMBERS).on('GET /portfolio/summary', summary()).on('GET /portfolio/holdings', [])
    .on('GET /analytics/returns', RETURNS).on('GET /portfolio/day-change', DAY).on('GET /transactions', page([])).on('GET /portfolio/history', HISTORY);
}

describe('responsive layout', () => {
  afterEach(() => setViewport(1024));

  it('keeps the navigation open on a desktop screen', async () => {
    setViewport(1400);
    renderApp('/', { user: ADMIN, server: server() });
    await screen.findByRole('heading', { name: 'Dashboard' });
    expect(screen.queryByRole('button', { name: 'Open navigation' })).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Transactions/ })).toBeVisible();
  });

  it('folds the navigation behind a menu button on a phone, and closes it after choosing a page', async () => {
    setViewport(375);
    const s = server().on('GET /accounts', []);
    const { user } = renderApp('/', { user: ADMIN, server: s });
    await screen.findByRole('heading', { name: 'Dashboard' });
    expect(screen.queryByRole('link', { name: /Transactions/ })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Open navigation' }));
    const nav = await screen.findByRole('presentation');
    await user.click(within(nav).getByRole('link', { name: /Transactions/ }));
    expect(await screen.findByRole('heading', { name: 'Transactions' })).toBeInTheDocument();
    expect(screen.queryByRole('presentation')).not.toBeInTheDocument();
  });

  it('keeps the main actions reachable on a phone', async () => {
    setViewport(375);
    renderApp('/', { user: ADMIN, server: server() });
    await screen.findByRole('heading', { name: 'Dashboard' });
    expect(screen.getByRole('button', { name: 'Add Investment' })).toBeVisible();
    expect(screen.queryByText('Add Investment')).not.toBeInTheDocument();                  // icon only: the label would wrap and crowd the bar
    expect(screen.getByRole('button', { name: /Notifications/ })).toBeVisible();
    expect(screen.getByRole('button', { name: 'Account menu' })).toBeVisible();
  });
});
