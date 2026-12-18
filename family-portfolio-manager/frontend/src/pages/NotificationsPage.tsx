import { Alert, Box, Button, Card, CardContent, CardHeader, Chip, Dialog, DialogActions, DialogContent, DialogTitle, InputAdornment, List, ListItem, ListItemIcon, ListItemText, MenuItem, Stack, Switch,
  Tab, Table, TableBody, TableCell, TableContainer, TableHead, TableRow, Tabs, TextField, Tooltip, Typography } from '@mui/material';
import MailIcon from '@mui/icons-material/MailOutline';
import { useEffect, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { api, errorMessage } from '../api/client';
import type { AppNotification, Inbox, MonthlySummary, NotificationPreference, NotificationSettings, NotificationType } from '../api/types';
import { NOTIFICATION_META, when } from '../components/notificationMeta';
import { PageHeader } from '../components/PageHeader';
import { EmptyState, ErrorState, Loading } from '../components/States';
import { useApi } from '../utils/useApi';

const CHANNEL_LABEL = { IN_APP: 'In the app', EMAIL: 'Email', WHATSAPP: 'WhatsApp' } as const;

export default function NotificationsPage() {
  const [params, setParams] = useSearchParams();
  const tab = params.get('tab') === 'settings' ? 'settings' : 'inbox';
  const [preview, setPreview] = useState(false);
  return (
    <>
      <PageHeader title="Notifications" subtitle="Alerts, reminders and summaries about your family's investments"
                  actions={<Button onClick={() => setPreview(true)}>Preview monthly summary</Button>} />
      {preview && <MonthlyPreview onClose={() => setPreview(false)} />}
      <Tabs value={tab} onChange={(_, v) => setParams(v === 'inbox' ? {} : { tab: v })} sx={{ mb: 2 }}>
        <Tab value="inbox" label="Inbox" /><Tab value="settings" label="Settings" />
      </Tabs>
      {tab === 'inbox' ? <InboxTab /> : <SettingsTab />}
    </>
  );
}

function InboxTab() {
  const navigate = useNavigate();
  const [type, setType] = useState<NotificationType | ''>('');
  const inbox = useApi(() => api.get<Inbox>('/notifications', { params: { limit: 200, type: type || undefined } }).then((r) => r.data), [type]);
  const [error, setError] = useState<string | null>(null);
  const act = async (fn: () => Promise<unknown>) => {
    setError(null);
    try { await fn(); inbox.reload(); } catch (e) { setError(errorMessage(e)); }
  };
  const open = (n: AppNotification) => act(async () => {
    if (!n.readAt) await api.post(`/notifications/${n.id}/read`);
    if (n.link) navigate(n.link);
  });

  if (inbox.loading && !inbox.data) return <Loading />;
  if (inbox.error || !inbox.data) return <ErrorState message={inbox.error ?? 'Unavailable'} onRetry={inbox.reload} />;
  return (
    <Card>
      <CardHeader title={`${inbox.data.unread} unread`}
                  action={<Stack direction="row" spacing={1} alignItems="center">
                    <TextField select size="small" label="Show" value={type} onChange={(e) => setType(e.target.value as NotificationType | '')} sx={{ minWidth: 200 }}
                               SelectProps={{ displayEmpty: true }} InputLabelProps={{ shrink: true }}>
                      <MenuItem value="">Everything</MenuItem>
                      {(Object.keys(NOTIFICATION_META) as NotificationType[]).map((t) => <MenuItem key={t} value={t}>{NOTIFICATION_META[t].label}</MenuItem>)}
                    </TextField>
                    <Button disabled={!inbox.data.unread} onClick={() => act(() => api.post('/notifications/read-all'))}>Mark all read</Button>
                  </Stack>} />
      {error && <Alert severity="error" sx={{ mx: 2 }}>{error}</Alert>}
      {!inbox.data.items.length ? <EmptyState title="No notifications" hint="Alerts and reminders appear here. Choose what you get under Settings." /> : (
        <List disablePadding>
          {inbox.data.items.map((n) => {
            const meta = NOTIFICATION_META[n.type];
            return (
              <ListItem key={n.id} divider alignItems="flex-start" sx={{ bgcolor: n.readAt ? undefined : 'action.hover' }}
                        secondaryAction={<Stack direction="row" spacing={1}>
                          {n.link && <Button size="small" onClick={() => open(n)}>Open</Button>}
                          {!n.readAt && <Button size="small" onClick={() => act(() => api.post(`/notifications/${n.id}/read`))}>Mark read</Button>}
                        </Stack>}>
                <ListItemIcon sx={{ minWidth: 40, mt: 0.5, color: `${meta?.color ?? 'primary'}.main` }}>{meta?.icon}</ListItemIcon>
                <ListItemText sx={{ pr: 22 }}
                  primary={<Stack direction="row" spacing={1} alignItems="center" flexWrap="wrap">
                    <Typography variant="body2" fontWeight={n.readAt ? 400 : 600}>{n.title}</Typography>
                    {!n.readAt && <Chip size="small" color="primary" label="New" />}
                  </Stack>}
                  secondary={<>
                    {n.body && <Typography component="span" variant="body2" color="text.secondary" display="block" sx={{ whiteSpace: 'pre-line', mt: 0.5 }}>{n.body}</Typography>}
                    <Typography component="span" variant="caption" color="text.secondary">
                      {meta?.label ?? n.type} · {when(n.createdAt)}
                      {n.emailed && <Tooltip title="Also sent by email"><MailIcon sx={{ fontSize: 14, ml: 0.5, verticalAlign: 'middle' }} /></Tooltip>}
                    </Typography>
                  </>} />
              </ListItem>);
          })}
        </List>)}
    </Card>
  );
}

function SettingsTab() {
  const s = useApi(() => api.get<NotificationSettings>('/notifications/settings').then((r) => r.data), []);
  const [rows, setRows] = useState<NotificationPreference[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [saved, setSaved] = useState(false);
  const [busy, setBusy] = useState(false);
  useEffect(() => { if (s.data) setRows(s.data.preferences); }, [s.data]);

  if (s.loading && !s.data) return <Loading />;
  if (s.error || !s.data) return <ErrorState message={s.error ?? 'Unavailable'} onRetry={s.reload} />;
  const email = s.data.channels.find((c) => c.channel === 'EMAIL');
  const set = (type: NotificationType, patch: Partial<NotificationPreference>) => {
    setSaved(false);
    setRows((r) => r.map((x) => (x.type === type ? { ...x, ...patch } : x)));
  };
  const dirty = JSON.stringify(rows) !== JSON.stringify(s.data.preferences);
  const save = async () => {
    setBusy(true); setError(null); setSaved(false);
    try {
      await api.put('/notifications/settings', rows.map((r) => ({ type: r.type, inApp: r.inApp, email: r.email, threshold: r.thresholdUnit ? r.threshold : undefined })));
      s.reload(); setSaved(true);
    } catch (e) { setError(errorMessage(e)); } finally { setBusy(false); }
  };

  return (
    <Stack spacing={2}>
      <Card>
        <CardHeader title="Channels" subheader="Where notifications can be delivered" />
        <CardContent sx={{ pt: 0 }}>
          <Stack spacing={1}>{s.data.channels.map((c) => (
            <Stack key={c.channel} direction="row" spacing={1} alignItems="center">
              <Chip size="small" color={c.available ? 'success' : 'default'} variant={c.available ? 'filled' : 'outlined'} label={c.available ? 'Available' : 'Not set up'} />
              <Typography variant="body2" fontWeight={600} sx={{ minWidth: 90 }}>{CHANNEL_LABEL[c.channel]}</Typography>
              <Typography variant="body2" color="text.secondary">{c.detail}</Typography>
            </Stack>))}
          </Stack>
        </CardContent>
      </Card>
      <Card>
        <CardHeader title="What to tell you" subheader="You only hear about family members you are allowed to see. Each notification is sent once."
                    action={<Button variant="contained" disabled={!dirty || busy} onClick={save}>Save</Button>} />
        {error && <Alert severity="error" sx={{ mx: 2, mb: 1 }}>{error}</Alert>}
        {saved && !dirty && <Alert severity="success" sx={{ mx: 2, mb: 1 }}>Saved</Alert>}
        <TableContainer><Table size="small">
          <TableHead><TableRow><TableCell>Notification</TableCell><TableCell align="center">In the app</TableCell>
            <TableCell align="center">Email</TableCell><TableCell>When</TableCell></TableRow></TableHead>
          <TableBody>{rows.map((r) => (
            <TableRow key={r.type}>
              <TableCell>
                <Stack direction="row" spacing={1} alignItems="center">
                  <Box sx={{ color: `${NOTIFICATION_META[r.type]?.color ?? 'primary'}.main`, display: 'flex' }}>{NOTIFICATION_META[r.type]?.icon}</Box>
                  <Box><Typography variant="body2" fontWeight={600}>{r.label}</Typography>
                    <Typography variant="caption" color="text.secondary">{r.description}</Typography></Box>
                </Stack>
              </TableCell>
              <TableCell align="center"><Switch checked={r.inApp} onChange={(e) => set(r.type, { inApp: e.target.checked })} inputProps={{ 'aria-label': `${r.label} in the app` }} /></TableCell>
              <TableCell align="center">
                <Tooltip title={email?.available ? '' : email?.detail ?? ''}>
                  <span><Switch checked={r.email} disabled={!email?.available && !r.email} onChange={(e) => set(r.type, { email: e.target.checked })}
                                inputProps={{ 'aria-label': `${r.label} by email` }} /></span>
                </Tooltip>
              </TableCell>
              <TableCell>{r.thresholdUnit ? (
                <TextField size="small" type="number" value={r.threshold ?? ''} sx={{ width: 140 }}
                           onChange={(e) => set(r.type, { threshold: e.target.value === '' ? undefined : Number(e.target.value) })}
                           inputProps={{ min: r.thresholdUnit === 'days' ? 1 : r.thresholdUnit === '₹' ? 1000 : 0.1,
                             max: r.thresholdUnit === 'days' ? 30 : r.thresholdUnit === '₹' ? 125000 : 100,
                             step: r.thresholdUnit === 'days' ? 1 : r.thresholdUnit === '₹' ? 1000 : 0.5 }}
                           InputProps={{ endAdornment: <InputAdornment position="end">{r.thresholdUnit}</InputAdornment> }}
                           helperText={`Default ${r.defaultThreshold} ${r.thresholdUnit}`} />
              ) : <Typography variant="caption" color="text.secondary">—</Typography>}</TableCell>
            </TableRow>))}
          </TableBody>
        </Table></TableContainer>
      </Card>
      <Typography variant="caption" color="text.secondary">
        • Daily summary, big portfolio moves and missing prices are checked each weekday at 6 pm; SIP reminders each morning at 8; price-related
        notifications as soon as new prices arrive. • Notifications never trade: nothing is ever bought or sold for you.
      </Typography>
    </Stack>
  );
}

/** The summary that is sent on the 1st, as it would read today. */
function MonthlyPreview({ onClose }: { onClose: () => void }) {
  const s = useApi(() => api.get<MonthlySummary>('/insights/monthly-summary').then((r) => r.data), []);
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Monthly summary{s.data ? `: ${s.data.month}` : ''}</DialogTitle>
      <DialogContent>
        {s.loading ? <Loading /> : s.error ? <ErrorState message={s.error} onRetry={s.reload} /> : (
          <>
            <Typography sx={{ whiteSpace: 'pre-wrap' }}>{s.data?.text}</Typography>
            <Typography variant="caption" color="text.secondary" display="block" sx={{ mt: 2 }}>
              Sent on the 1st of each month in the app, and by email if email is on for it below and the server can send mail.
            </Typography>
          </>
        )}
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  );
}
