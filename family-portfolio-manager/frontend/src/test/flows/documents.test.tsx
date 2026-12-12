import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { ADMIN, MEMBERS, page } from '../fixtures';
import { renderApp } from '../render';
import { FakeServer } from '../server';

function server(available = true) {
  return new FakeServer().on('GET /family-members', MEMBERS).on('GET /accounts', []).on('GET /instruments', page([]))
    .on('GET /documents', page([]))
    .on('GET /documents/status', available ? { available: true, maxFileBytes: 1024, allowedTypes: ['PDF', 'XLSX', 'XLS', 'CSV'] }
      : { available: false, problem: 'Document storage is not set up: DOCUMENT_ENCRYPTION_KEY is missing.', maxFileBytes: 1024, allowedTypes: [] });
}

const file = (name: string, size: number) => new File([new Uint8Array(size)], name);
/** Drops files on the input the way a drag-and-drop or a permissive file dialog would (ignoring "accept"). */
const anyFile = userEvent.setup({ applyAccept: false });
const readText = (b: Blob) => new Promise<string>((ok) => { const r = new FileReader(); r.onload = () => ok(String(r.result)); r.readAsText(b); });

describe('document upload', () => {
  it('rejects wrong types and oversized files before uploading', async () => {
    const s = server();
    const { user } = renderApp('/documents', { user: ADMIN, server: s });
    await user.click(await screen.findByRole('button', { name: 'Upload' }));
    const dialog = within(await screen.findByRole('dialog'));
    const input = document.querySelector('[role=dialog] input[type=file]') as HTMLInputElement;
    await anyFile.upload(input, file('setup.exe', 10));
    expect(await dialog.findByText(/Only PDF, Excel/)).toBeInTheDocument();
    await anyFile.upload(input, file('big.pdf', 4096));
    expect(await dialog.findByText(/The file is 4 KB; the limit is 1 KB/)).toBeInTheDocument();
    expect(dialog.getByRole('button', { name: 'Upload' })).toBeDisabled();
    expect(s.calls('POST', '/documents')).toHaveLength(0);
  });

  it('uploads the file with its details as a multipart request', async () => {
    const s = server().on('POST /documents', { status: 201, body: {} });
    const { user } = renderApp('/documents', { user: ADMIN, server: s });
    await user.click(await screen.findByRole('button', { name: 'Upload' }));
    const dialog = within(await screen.findByRole('dialog'));
    await user.upload(document.querySelector('[role=dialog] input[type=file]') as HTMLInputElement, file('statement.pdf', 100));
    await user.click(dialog.getByRole('combobox', { name: 'Family member' }));
    await user.click(await screen.findByRole('option', { name: 'Ravi' }));
    await user.type(dialog.getByLabelText('Title'), 'Bank statement Nov');
    await user.click(dialog.getByRole('button', { name: 'Upload' }));
    await waitFor(() => expect(s.calls('POST', '/documents')).toHaveLength(1));
    const form = s.calls('POST', '/documents')[0].body as FormData;
    expect((form.get('file') as File).name).toBe('statement.pdf');
    expect(JSON.parse(await readText(form.get('meta') as Blob))).toMatchObject({ familyMemberId: 11, category: 'ACCOUNT_STATEMENT', title: 'Bank statement Nov' });
  });

  it('explains what is missing when document storage is not set up', async () => {
    renderApp('/documents', { user: ADMIN, server: server(false) });
    expect(await screen.findByText(/DOCUMENT_ENCRYPTION_KEY is missing/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Upload' })).toBeDisabled();
  });
});
