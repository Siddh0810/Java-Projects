import { screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import type { MonthlySummary, NotificationSettings } from '../../api/types';
import { ADMIN } from '../fixtures';
import { renderApp } from '../render';
import { FakeServer } from '../server';

const SUMMARY: MonthlySummary = {
  month: 'November 2026', asOf: '2026-12-18', netWorth: 2500000, netWorthChange: 40000, sipsPaid: 2, sipsMissed: 1, goalsOnTrack: 1, goalsBehind: 0,
  maturing: [{ name: 'Asha FD', memberName: 'Asha', maturityDate: '2027-01-07', value: 214000 }], mixOff: [],
  text: 'Net worth ₹25,00,000 (+₹40,000 in a month).\nSIPs in November 2026: 2 paid, 1 missed (QA Index Fund (Asha)).\nMaturing in the next 60 days: Asha FD on 7 Jan.',
};
const SETTINGS: NotificationSettings = {
  channels: [{ channel: 'IN_APP', available: true, detail: '' }, { channel: 'EMAIL', available: false, detail: 'SMTP is not set up' }],
  preferences: [
    { type: 'MONTHLY_SUMMARY', label: 'Monthly family summary', description: 'On the 1st.', inApp: true, email: true },
    { type: 'TAX_HARVEST', label: 'Tax-free allowance unused', description: 'Feb-Mar.', inApp: true, email: false, threshold: 25000, thresholdUnit: '₹', defaultThreshold: 25000 },
  ],
};

describe('Monthly summary and Insights alerts', () => {
  it('previews the monthly summary as it would be sent', async () => {
    const s = new FakeServer().on('GET /notifications', { unread: 0, items: [] }).on('GET /insights/monthly-summary', SUMMARY);
    const { user } = renderApp('/notifications', { user: ADMIN, server: s });
    await user.click(await screen.findByRole('button', { name: 'Preview monthly summary' }));
    const dialog = within(await screen.findByRole('dialog'));
    expect(await dialog.findByText(/1 missed \(QA Index Fund \(Asha\)\)/)).toBeInTheDocument();
    expect(dialog.getByRole('heading', { name: 'Monthly summary: November 2026' })).toBeInTheDocument();
  });

  it('takes a rupee threshold for the tax reminder', async () => {
    const s = new FakeServer().on('GET /notifications/settings', SETTINGS).on('PUT /notifications/settings', SETTINGS);
    const { user } = renderApp('/notifications?tab=settings', { user: ADMIN, server: s });
    const row = (await screen.findByText('Tax-free allowance unused')).closest('tr')!;
    const box = within(row).getByRole('spinbutton');
    expect(box).toHaveAttribute('max', '125000');
    await user.clear(box);
    await user.type(box, '60000');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(s.calls('PUT', '/notifications/settings')).toHaveLength(1));
    expect(s.calls('PUT', '/notifications/settings')[0].body).toContainEqual({ type: 'TAX_HARVEST', inApp: true, email: false, threshold: 60000 });
  });
});
