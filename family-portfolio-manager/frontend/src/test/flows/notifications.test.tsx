import { screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import type { AppNotification } from '../../api/types';
import { ADMIN, MEMBERS } from '../fixtures';
import { renderApp } from '../render';
import { FakeServer } from '../server';

const N: AppNotification[] = [
  { id: 7, type: 'UPCOMING_SIP', title: 'SIP of ₹5,000 in Sample Fund due tomorrow', link: '/sips', createdAt: new Date().toISOString(), emailed: false },
  { id: 6, type: 'STOCK_MOVEMENT', title: 'Sample Industries fell 7.00% to ₹1,162.50', link: '/holdings/all', createdAt: new Date().toISOString(),
    readAt: new Date().toISOString(), emailed: false },
];

describe('notification bell', () => {
  it('shows the unread count and opens a notification', async () => {
    let unread = 1;
    const s = new FakeServer().on('GET /family-members', MEMBERS).on('GET /admin/readiness', { overall: 'OK', checkedAt: '', checks: [] })
      .on('GET /sips', { monthlyCommitment: 0, activePlans: 0, pausedPlans: 0, missedLast12Months: 0, dueSoon: [], attention: [], plans: [], suggestions: [], notes: [] })
      .on('POST /notifications/:id/read', () => { unread = 0; return { status: 204, body: '' }; })
      .on('GET /notifications', () => ({ unread, items: unread ? N : N.map((n) => ({ ...n, readAt: n.readAt ?? new Date().toISOString() })) }));
    const { user } = renderApp('/settings', { user: ADMIN, server: s });
    const bell = await screen.findByRole('button', { name: 'Notifications, 1 unread' });
    await user.click(bell);
    const pop = within(await screen.findByRole('presentation'));
    await user.click(pop.getByText('SIP of ₹5,000 in Sample Fund due tomorrow'));
    await waitFor(() => expect(s.calls('POST', '/notifications/7/read')).toHaveLength(1));
    expect(await screen.findByRole('heading', { name: 'SIP Manager' })).toBeInTheDocument();
    expect(await screen.findByRole('button', { name: 'Notifications, 0 unread' })).toBeInTheDocument();
  });

  it('lists notifications with filters on the Notifications page', async () => {
    const s = new FakeServer().on('POST /notifications/read-all', { marked: 1 });
    s.on('GET /notifications', (r: { params: Record<string, unknown> }) => ({ unread: 1, items: r.params.type ? N.filter((n) => n.type === r.params.type) : N }));
    const { user } = renderApp('/notifications', { user: ADMIN, server: s });
    expect(await screen.findByText('Sample Industries fell 7.00% to ₹1,162.50')).toBeInTheDocument();
    await user.click(screen.getByRole('combobox', { name: 'Show' }));
    await user.click(await screen.findByRole('option', { name: 'SIP due' }));
    await waitFor(() => expect(screen.queryByText('Sample Industries fell 7.00% to ₹1,162.50')).not.toBeInTheDocument());
    expect(screen.getByText('SIP of ₹5,000 in Sample Fund due tomorrow')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Mark all read' }));
    expect(s.calls('POST', '/notifications/read-all')).toHaveLength(1);
  });
});
