import { screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import type { EmergencyView } from '../../pages/EmergencyPage';
import { ADMIN, MEMBER_USER } from '../fixtures';
import { renderApp } from '../render';
import { FakeServer } from '../server';

const VIEW: EmergencyView = {
  readinessPct: 40, infoAvailable: true,
  checks: [{ level: 'WARN', text: 'Ravi FD (Ravi) has no nominee.' }, { level: 'INFO', text: 'Say where the will is kept (or that there is none yet).' }],
  accounts: [{ kind: 'ACCOUNT', id: 1, name: 'Asha demat', detail: 'Demat · QA Broker', owners: 'Asha', status: 'OK',
    nominees: [{ name: 'Ravi', relationship: 'Spouse', sharePct: 60 }, { name: 'Riya', relationship: 'Daughter', sharePct: 40 }] }],
  assets: [{ kind: 'NET_WORTH', id: 5, name: 'Ravi FD', detail: 'Fixed Deposit', owners: 'Ravi', status: 'MISSING', nominees: [] },
    { kind: 'NET_WORTH', id: 6, name: 'Flat', detail: 'Real Estate', owners: 'Ravi', status: 'NOT_NEEDED', nominees: [] }],
  contacts: [{ id: 3, name: 'QA CA Firm', role: 'CA', phone: '+91 90000 00000' }],
  info: { documentsLocation: 'Blue file in the study' },
};

describe('Emergency file', () => {
  it('shows readiness, what is missing, nominees, contacts and where things are', async () => {
    renderApp('/emergency', { user: ADMIN, server: new FakeServer().on('GET /emergency', VIEW) });
    expect(await screen.findByText('40%')).toBeInTheDocument();
    expect(within(screen.getByRole('list', { name: 'To do' })).getByText(/Ravi FD \(Ravi\) has no nominee/)).toBeInTheDocument();
    const table = within(screen.getByRole('table', { name: 'Nominees' }));
    expect(table.getByText('Asha demat').closest('tr')).toHaveTextContent('Ravi (Spouse) 60%, Riya (Daughter) 40%');
    expect(table.getByText('Ravi FD').closest('tr')).toHaveTextContent('No nominee');
    expect(table.getByText('Flat').closest('tr')).toHaveTextContent('Not needed');
    expect(screen.getByText('QA CA Firm')).toBeInTheDocument();
    expect(screen.getByText('Blue file in the study')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Emergency file/ })).toBeInTheDocument();
  });

  it('only saves nominees whose shares add up to 100%', async () => {
    const s = new FakeServer().on('GET /emergency', VIEW).on('PUT /emergency/nominees', { status: 204, body: '' });
    const { user } = renderApp('/emergency', { user: ADMIN, server: s });
    await user.click(await screen.findByRole('button', { name: 'Nominees for Ravi FD' }));
    const dialog = within(await screen.findByRole('dialog'));
    await user.type(dialog.getByLabelText('Nominee 1'), 'Asha');
    await user.type(dialog.getByLabelText('Relationship'), 'Spouse');
    await user.clear(dialog.getByLabelText('Share of nominee 1'));
    await user.type(dialog.getByLabelText('Share of nominee 1'), '70');
    expect(dialog.getByRole('status')).toHaveTextContent('must be 100%');
    expect(dialog.getByRole('button', { name: 'Save' })).toBeDisabled();
    await user.click(dialog.getByRole('button', { name: 'Add nominee' }));
    await user.type(dialog.getByLabelText('Nominee 2'), 'Riya');
    await user.type(dialog.getByLabelText('Share of nominee 2'), '30');
    await user.click(dialog.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(s.calls('PUT', '/emergency/nominees')).toHaveLength(1));
    expect(s.calls('PUT', '/emergency/nominees')[0].body).toEqual({ subjectKind: 'NET_WORTH', subjectId: 5, nominees: [
      { name: 'Asha', relationship: 'Spouse', sharePct: 70 }, { name: 'Riya', sharePct: 30 }] });
  });

  it('adds a contact and edits the encrypted notes', async () => {
    const s = new FakeServer().on('GET /emergency', VIEW).on('POST /emergency/contacts', { status: 201, body: { id: 9 } })
      .on('PUT /emergency/info', { status: 204, body: '' });
    const { user } = renderApp('/emergency', { user: ADMIN, server: s });
    await user.click(await screen.findByRole('button', { name: 'Add' }));
    let dialog = within(await screen.findByRole('dialog'));
    expect(dialog.getByRole('button', { name: 'Save' })).toBeDisabled();
    await user.type(dialog.getByLabelText(/^Name/), 'QA Lawyer');
    await user.type(dialog.getByLabelText(/^Role/), 'Lawyer');
    await user.click(dialog.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(s.calls('POST', '/emergency/contacts')).toHaveLength(1));
    expect(s.calls('POST', '/emergency/contacts')[0].body).toEqual({ name: 'QA Lawyer', role: 'Lawyer' });
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    await user.click(screen.getByRole('button', { name: 'Edit' }));
    dialog = within(await screen.findByRole('dialog'));
    expect(dialog.getByText(/Never write passwords, PINs or OTPs here/)).toBeInTheDocument();
    await user.type(dialog.getByLabelText('Where the will is'), 'With the family lawyer');
    await user.click(dialog.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(s.calls('PUT', '/emergency/info')).toHaveLength(1));
    expect(s.calls('PUT', '/emergency/info')[0].body).toMatchObject({ willLocation: 'With the family lawyer', documentsLocation: 'Blue file in the study' });
  });

  it('is for family administrators only', async () => {
    renderApp('/emergency', { user: MEMBER_USER, server: new FakeServer().on('GET /emergency', VIEW).on('GET /family-members', []) });
    await waitFor(() => expect(screen.queryByText('Readiness')).not.toBeInTheDocument());
    expect(screen.queryByRole('link', { name: /Emergency file/ })).not.toBeInTheDocument();
  });
});
