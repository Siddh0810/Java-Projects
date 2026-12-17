import { screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import type { TopupOverview } from '../../api/types';
import { ADMIN, page } from '../fixtures';
import { renderApp } from '../render';
import { FakeServer } from '../server';

const INDICES: TopupOverview['indices'] = [{ code: 'NIFTY_50', label: 'Nifty 50' }, { code: 'SENSEX', label: 'BSE Sensex' }, { code: 'NIFTY_BANK', label: 'Nifty Bank' }];
const now = new Date().toISOString();

function overview(over: Partial<TopupOverview> = {}): TopupOverview {
  return {
    pricesConfigured: true, today: now.slice(0, 10), indices: INDICES, notes: ['This is information to help you decide, not investment advice.'],
    signals: [
      { ruleId: 1, fundId: 10, fundName: 'Nifty 50 Index Fund', referenceKind: 'INDEX', indexCode: 'NIFTY_50', referenceLabel: 'Nifty 50', dropPct: 1.5,
        active: true, changePct: -1.8, quotedAt: now, status: 'OK', meetsRule: true },
      { ruleId: 2, fundId: 11, fundName: 'Nifty Next 50 Index Fund', referenceKind: 'ETF', etfId: 20, referenceLabel: 'Nifty Next 50 ETF (JUNIORBEES)',
        dropPct: 1, active: true, changePct: -0.6, quotedAt: now, status: 'OK', meetsRule: false },
    ],
    ...over,
  };
}

describe('Lumpsum Check', () => {
  it('lists followed funds most negative first and marks the one that meets the rule', async () => {
    renderApp('/lumpsum', { user: ADMIN, server: new FakeServer().on('GET /topup', overview()) });
    const first = (await screen.findByText('Nifty 50 Index Fund')).closest('tr')!;
    expect(within(first).getByText('−1.80%')).toBeInTheDocument();
    expect(within(first).getByText('Meets your rule')).toBeInTheDocument();
    const second = screen.getByText('Nifty Next 50 Index Fund').closest('tr')!;
    expect(within(second).getByText('Not yet')).toBeInTheDocument();
    expect(screen.getByText(/not investment advice/i, { selector: 'div' })).toBeInTheDocument();
  });

  it('says plainly when live prices are not set up and never shows a number', async () => {
    const o = overview({ pricesConfigured: false, problem: 'Live prices need EODHD_API_KEY.',
      signals: [{ ...overview().signals[0], changePct: undefined, quotedAt: undefined, status: 'NOT_CONFIGURED', meetsRule: false, note: 'No live prices are set up on this app.' }] });
    renderApp('/lumpsum', { user: ADMIN, server: new FakeServer().on('GET /topup', o) });
    expect(await screen.findByText(/Live prices need EODHD_API_KEY/)).toBeInTheDocument();
    const row = screen.getByText('Nifty 50 Index Fund').closest('tr')!;
    expect(within(row).getByText('—')).toBeInTheDocument();
    expect(within(row).getByText('Live prices not set up')).toBeInTheDocument();
  });

  it('follows a new fund with an index and a drop', async () => {
    const fund = { id: 30, assetType: 'MUTUAL_FUND', name: 'Sensex Index Fund', schemeCode: '900003', currency: 'INR', active: true };
    const stock = { id: 31, assetType: 'STOCK', name: 'Some Stock', symbol: 'SOME', exchange: 'NSE', currency: 'INR', active: true };
    const s = new FakeServer().on('GET /topup', overview({ signals: [] })).on('GET /instruments', page([fund, stock]))
      .on('POST /topup/rules', { status: 201, body: {} });
    const { user } = renderApp('/lumpsum', { user: ADMIN, server: s });
    await user.click((await screen.findAllByRole('button', { name: 'Follow a fund' }))[0]);
    const dialog = within(await screen.findByRole('dialog'));
    await user.click(dialog.getByRole('combobox', { name: 'Index fund or ETF' }));
    expect(screen.queryByRole('option', { name: /Some Stock/ })).not.toBeInTheDocument();      // shares are not offered
    await user.click(await screen.findByRole('option', { name: /Sensex Index Fund/ }));
    await user.click(dialog.getByRole('combobox', { name: 'Index' }));
    await user.click(await screen.findByRole('option', { name: 'BSE Sensex' }));
    const drop = dialog.getByLabelText(/down at least/);
    await user.clear(drop);
    await user.type(drop, '25');
    expect(dialog.getByRole('button', { name: 'Save' })).toBeDisabled();
    await user.clear(drop);
    await user.type(drop, '2');
    await user.click(dialog.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(s.calls('POST', '/topup/rules')).toHaveLength(1));
    expect(s.calls('POST', '/topup/rules')[0].body).toMatchObject({ instrumentId: 30, referenceKind: 'INDEX', indexCode: 'SENSEX', dropPct: '2' });
  });
});
