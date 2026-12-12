import { Alert, Button, Card, Chip, IconButton, Menu, MenuItem, Stack, Table, TableBody, TableCell, TableContainer, TableHead,
  TablePagination, TableRow, TextField, Tooltip, Typography } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import MoreIcon from '@mui/icons-material/MoreVert';
import DownloadIcon from '@mui/icons-material/FileDownloadOutlined';
import SwapIcon from '@mui/icons-material/SwapHorizOutlined';
import MergeIcon from '@mui/icons-material/CallMergeOutlined';
import { useEffect, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { api, download, errorMessage } from '../api/client';
import { Account, ASSET_TYPES, FamilyMember, Page, Transaction } from '../api/types';
import { useAuth } from '../auth/AuthContext';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { MemberScope } from '../components/MemberScope';
import { Money } from '../components/Money';
import { PageHeader } from '../components/PageHeader';
import { EmptyState, ErrorState, Loading } from '../components/States';
import { formatDate, formatQty, humanize } from '../utils/format';
import { useApi } from '../utils/useApi';
import { typesFor } from './transactionForm';
import { CorporateActionDialog, HistoryDialog, TransactionDialog, TransferDialog } from './TransactionDialogs';

export default function TransactionsPage() {
  const { canWrite } = useAuth();
  const [params, setParams] = useSearchParams();
  const members = useApi(() => api.get<FamilyMember[]>('/family-members').then((r) => r.data), []);
  const accounts = useApi(() => api.get<Account[]>('/accounts').then((r) => r.data), []);
  const [scope, setScope] = useState<number[]>([]);
  const [assetType, setAssetType] = useState('');
  const [type, setType] = useState('');
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [q, setQ] = useState('');
  const [status, setStatus] = useState('ACTIVE');
  const [page, setPage] = useState(0);
  const filter = {
    memberIds: scope.length ? scope : undefined, assetType: assetType || undefined, types: type || undefined,
    from: from || undefined, to: to || undefined, q: q || undefined, status,
  };
  const list = useApi(
    () => api.get<Page<Transaction>>('/transactions', { params: { ...filter, page, size: 25 }, paramsSerializer: { indexes: null } }).then((r) => r.data),
    [JSON.stringify(filter), page],
  );

  const [form, setForm] = useState<{ edit?: Transaction } | null>(null);
  const [special, setSpecial] = useState<'transfer' | 'merger' | 'demerger' | null>(null);
  const [reversing, setReversing] = useState<Transaction | null>(null);
  const [historyOf, setHistoryOf] = useState<Transaction | null>(null);
  const [menu, setMenu] = useState<{ el: HTMLElement; t: Transaction } | null>(null);
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);

  // "Add Investment" in the top bar navigates here with ?new=1
  useEffect(() => {
    if (params.get('new')) {
      setForm({});
      params.delete('new');
      setParams(params, { replace: true });
    }
  }, [params, setParams]);

  const memberName = (id: number) => members.data?.find((m) => m.id === id)?.fullName ?? `#${id}`;
  const accountName = (id: number) => accounts.data?.find((a) => a.id === id)?.name ?? `#${id}`;
  const done = (text: string) => { setMsg({ ok: true, text }); list.reload(); };
  const editable = members.data?.filter((m) => m.canEdit) ?? [];
  const allTypes = [...new Set([...typesFor('STOCK'), ...typesFor('MUTUAL_FUND'), ...typesFor(null), 'MERGER', 'DEMERGER'])];

  return (
    <>
      <PageHeader title="Transactions" subtitle="The ledger is the source of truth for every holding and P&L figure"
        actions={<>
          <Button startIcon={<DownloadIcon />}
                  onClick={() => download('/transactions/export', filter, 'transactions.csv').catch((e) => setMsg({ ok: false, text: errorMessage(e) }))}>
            Export CSV
          </Button>
          {canWrite && <Button startIcon={<SwapIcon />} onClick={() => setSpecial('transfer')}>Transfer</Button>}
          {canWrite && <Button startIcon={<MergeIcon />} onClick={() => setSpecial('merger')}>Merger/Demerger</Button>}
          {canWrite && <Button variant="contained" startIcon={<AddIcon />} onClick={() => setForm({})}>Add transaction</Button>}
        </>} />
      {msg && <Alert severity={msg.ok ? 'success' : 'error'} sx={{ mb: 2 }} onClose={() => setMsg(null)}>{msg.text}</Alert>}

      <Stack direction="row" spacing={2} sx={{ mb: 2, flexWrap: 'wrap', rowGap: 2 }}>
        {members.data && <MemberScope members={members.data} value={scope} onChange={(v) => { setScope(v); setPage(0); }} />}
        <TextField size="small" select label="Asset type" value={assetType} onChange={(e) => { setAssetType(e.target.value); setPage(0); }} sx={{ minWidth: 150 }}>
          <MenuItem value="">All</MenuItem>
          {ASSET_TYPES.map((t) => <MenuItem key={t} value={t}>{humanize(t)}</MenuItem>)}
        </TextField>
        <TextField size="small" select label="Type" value={type} onChange={(e) => { setType(e.target.value); setPage(0); }} sx={{ minWidth: 170 }}>
          <MenuItem value="">All</MenuItem>
          {allTypes.map((t) => <MenuItem key={t} value={t}>{humanize(t)}</MenuItem>)}
        </TextField>
        <TextField size="small" type="date" label="From" InputLabelProps={{ shrink: true }} value={from} onChange={(e) => { setFrom(e.target.value); setPage(0); }} />
        <TextField size="small" type="date" label="To" InputLabelProps={{ shrink: true }} value={to} onChange={(e) => { setTo(e.target.value); setPage(0); }} />
        <TextField size="small" label="Search" value={q} onChange={(e) => { setQ(e.target.value); setPage(0); }} />
        <TextField size="small" select label="Status" value={status} onChange={(e) => { setStatus(e.target.value); setPage(0); }} sx={{ minWidth: 130 }}>
          {['ACTIVE', 'SUPERSEDED', 'REVERSED'].map((s) => <MenuItem key={s} value={s}>{humanize(s)}</MenuItem>)}
        </TextField>
      </Stack>

      <Card>
        {list.loading ? <Loading /> : list.error ? <ErrorState message={list.error} onRetry={list.reload} /> : !list.data?.content.length ? (
          <EmptyState title="No transactions" hint={canWrite ? 'Record a purchase to create your first holding.' : undefined}
                      action={canWrite && <Button variant="contained" onClick={() => setForm({})}>Add transaction</Button>} />
        ) : (<>
          <TableContainer>
            <Table size="small">
              <TableHead>
                <TableRow>
                  <TableCell>Date</TableCell><TableCell>Member</TableCell><TableCell>Account</TableCell><TableCell>Investment</TableCell>
                  <TableCell>Type</TableCell><TableCell align="right">Qty / Units</TableCell><TableCell align="right">Price / NAV</TableCell>
                  <TableCell align="right">Charges + tax</TableCell><TableCell align="right">Net amount</TableCell><TableCell />
                </TableRow>
              </TableHead>
              <TableBody>
                {list.data.content.map((t) => (
                  <TableRow key={t.id} hover>
                    <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(t.tradeDate)}</TableCell>
                    <TableCell>{memberName(t.familyMemberId)}</TableCell>
                    <TableCell>{accountName(t.accountId)}</TableCell>
                    <TableCell>
                      {t.instrumentName ?? <em>Cash</em>}
                      {t.instrumentSymbol && <Typography variant="caption" color="text.secondary"> {t.instrumentSymbol}</Typography>}
                    </TableCell>
                    <TableCell>
                      <Chip size="small" label={humanize(t.type) + (t.leg ? ` ${t.leg.toLowerCase()}` : '')} />
                      {t.source !== 'MANUAL' && <Chip size="small" variant="outlined" sx={{ ml: 0.5 }} label={humanize(t.source)} />}
                      {t.supersedesId && (
                        <Tooltip title={`Corrects #${t.supersedesId}`}>
                          <Chip size="small" color="warning" variant="outlined" sx={{ ml: 0.5 }} label="corrected" />
                        </Tooltip>
                      )}
                    </TableCell>
                    <TableCell align="right">{t.ratioFrom && !t.quantity ? `${t.ratioFrom}:${t.ratioTo}` : formatQty(t.quantity)}</TableCell>
                    <TableCell align="right">{t.price ? <Money value={t.price} currency={t.currency} /> : '—'}</TableCell>
                    <TableCell align="right">{t.charges + t.taxes ? <Money value={t.charges + t.taxes} currency={t.currency} /> : '—'}</TableCell>
                    <TableCell align="right"><Money value={t.netAmount} currency={t.currency} /></TableCell>
                    <TableCell>
                      <IconButton size="small" aria-label="Transaction actions" onClick={(e) => setMenu({ el: e.currentTarget, t })}>
                        <MoreIcon fontSize="small" />
                      </IconButton>
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </TableContainer>
          <TablePagination component="div" count={list.data.totalElements} page={page} rowsPerPage={25} rowsPerPageOptions={[25]}
                           onPageChange={(_, p) => setPage(p)} />
        </>)}
      </Card>

      <Menu anchorEl={menu?.el} open={!!menu} onClose={() => setMenu(null)}>
        <MenuItem onClick={() => { setHistoryOf(menu!.t); setMenu(null); }}>Details & history</MenuItem>
        {canWrite && menu?.t.status === 'ACTIVE' && !menu.t.leg && (
          <MenuItem onClick={() => { setForm({ edit: menu!.t }); setMenu(null); }}>Correct…</MenuItem>
        )}
        {canWrite && menu?.t.status === 'ACTIVE' && (
          <MenuItem sx={{ color: 'error.main' }} onClick={() => { setReversing(menu!.t); setMenu(null); }}>Reverse (delete)…</MenuItem>
        )}
      </Menu>

      {form && members.data && accounts.data && (
        <TransactionDialog edit={form.edit} members={editable} accounts={accounts.data}
                           onClose={() => setForm(null)} onSaved={(text) => { setForm(null); done(text); }} />
      )}
      {special === 'transfer' && accounts.data && (
        <TransferDialog members={editable} accounts={accounts.data} onClose={() => setSpecial(null)}
                        onSaved={() => { setSpecial(null); done('Transfer recorded. Cost basis and acquisition dates carried over.'); }} />
      )}
      {(special === 'merger' || special === 'demerger') && accounts.data && (
        <CorporateActionDialog kind={special} setKind={setSpecial} members={editable} accounts={accounts.data}
                               onClose={() => setSpecial(null)} onSaved={() => { setSpecial(null); done('Corporate action recorded.'); }} />
      )}
      <ConfirmDialog open={!!reversing} danger requireReason title="Reverse transaction?" confirmLabel="Reverse"
        message={`The transaction stays in the audit trail but stops affecting holdings.${reversing?.leg ? ' Both legs of the linked movement will be reversed.' : ''} Holdings are recalculated; reversal is refused if it would make a later sale invalid.`}
        onCancel={() => setReversing(null)}
        onConfirm={async (reason) => {
          try {
            await api.delete(`/transactions/${reversing!.id}`, { data: { reason } });
            done('Transaction reversed and holdings recalculated.');
          } catch (e) { setMsg({ ok: false, text: errorMessage(e) }); }
          setReversing(null);
        }} />
      {historyOf && <HistoryDialog t={historyOf} onClose={() => setHistoryOf(null)} />}
    </>
  );
}
