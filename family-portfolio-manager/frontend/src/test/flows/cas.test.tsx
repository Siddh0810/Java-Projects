import { screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { ADMIN, MEMBERS, page } from '../fixtures';
import { renderApp } from '../render';
import { FakeServer } from '../server';

const asha = MEMBERS[0];
const readBlob = (b: Blob) => new Promise<string>((ok) => { const r = new FileReader(); r.onload = () => ok(String(r.result)); r.readAsText(b); });
const ACCOUNTS = [{ id: 50, name: 'MF folios', accountType: 'MUTUAL_FUND_FOLIO', baseCurrency: 'INR', holdingMode: 'X', costBasisMethod: 'FIFO',
  owners: [{ familyMemberId: asha.id, role: 'PRIMARY' }] }];

describe('CAS import', () => {
  it('uploads a CAS PDF with its password, for one person and account', async () => {
    const s = new FakeServer().on('GET /imports', page([])).on('GET /imports/mappings', []).on('GET /family-members', MEMBERS)
      .on('GET /accounts', ACCOUNTS)
      .on('POST /imports', { id: 7, preset: 'CAS_PDF', status: 'READY', kind: 'TRANSACTIONS', sourceCode: 'CAS_CAMS_KFINTECH', totalRecords: 10, notices: [] })
      .on('GET /imports/7', { id: 7, preset: 'CAS_PDF', status: 'READY', kind: 'TRANSACTIONS', notices: [], statusCounts: {}, fields: [], headers: [] })
      .on('GET /imports/7/records', page([]));
    const { user } = renderApp('/imports', { user: ADMIN, server: s });
    await user.click(await screen.findByRole('button', { name: 'Upload file' }));
    const dialog = within(await screen.findByRole('dialog'));
    await user.click(dialog.getByText('Mutual fund CAS (PDF)'));
    expect(dialog.getByLabelText('File to import')).toHaveAttribute('accept', '.pdf,application/pdf');
    await user.upload(dialog.getByLabelText('File to import'), new File(['%PDF-1.7'], 'cas.pdf', { type: 'application/pdf' }));
    await user.type(dialog.getByLabelText('PDF password'), 'ABCDE1234F');
    const go = dialog.getByRole('button', { name: 'Upload and preview' });
    expect(go).toBeDisabled();                                         // whose statement and which account first
    await user.click(dialog.getByLabelText('Default family member'));
    await user.click(await screen.findByRole('option', { name: asha.fullName }));
    await user.click(dialog.getByLabelText('Default account'));
    await user.click(await screen.findByRole('option', { name: 'MF folios' }));
    expect(go).toBeEnabled();
    await user.click(go);
    await waitFor(() => expect(s.calls('POST', '/imports')).toHaveLength(1));
    const form = s.calls('POST', '/imports')[0].body as FormData;
    const settings = JSON.parse(await readBlob(form.get('settings') as Blob));
    expect(settings).toMatchObject({ preset: 'CAS_PDF', defaultMemberId: asha.id, defaultAccountId: 50, pdfPassword: 'ABCDE1234F' });
    expect((form.get('file') as File).name).toBe('cas.pdf');
  });

  it('does not send a password for other kinds of file', async () => {
    const s = new FakeServer().on('GET /imports', page([])).on('GET /imports/mappings', []).on('GET /family-members', MEMBERS)
      .on('GET /accounts', ACCOUNTS).on('POST /imports', { status: 422, body: { status: 422, code: 'X', message: 'stop here' } });
    const { user } = renderApp('/imports', { user: ADMIN, server: s });
    await user.click(await screen.findByRole('button', { name: 'Upload file' }));
    const dialog = within(await screen.findByRole('dialog'));
    expect(dialog.queryByLabelText('PDF password')).not.toBeInTheDocument();
    await user.upload(dialog.getByLabelText('File to import'), new File(['type,trade_date\n'], 't.csv', { type: 'text/csv' }));
    await user.click(dialog.getByRole('button', { name: 'Upload and preview' }));
    await waitFor(() => expect(s.calls('POST', '/imports')).toHaveLength(1));
    const settings = JSON.parse(await readBlob((s.calls('POST', '/imports')[0].body as FormData).get('settings') as Blob));
    expect(settings.pdfPassword).toBeUndefined();
  });
});
