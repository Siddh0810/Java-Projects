import { Badge, Box, Button, Divider, IconButton, List, ListItemButton, ListItemIcon, ListItemText, Popover, Stack, Tooltip, Typography } from '@mui/material';
import NotificationsIcon from '@mui/icons-material/NotificationsOutlined';
import { useCallback, useEffect, useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { api } from '../api/client';
import type { AppNotification, Inbox } from '../api/types';
import { NOTIFICATION_META, when } from './notificationMeta';

const POLL_MS = 60_000;

/** Bell with the unread count; the latest notifications in a popover. */
export function NotificationBell() {
  const [inbox, setInbox] = useState<Inbox | null>(null);
  const [anchor, setAnchor] = useState<HTMLElement | null>(null);
  const navigate = useNavigate();
  const location = useLocation();
  const load = useCallback(() => {
    api.get<Inbox>('/notifications', { params: { limit: 8 } }).then((r) => setInbox(r.data)).catch(() => { /* the badge simply stays as it was */ });
  }, []);
  useEffect(() => {
    load();
    const t = setInterval(load, POLL_MS);
    return () => clearInterval(t);
  }, [load, location.pathname]);

  const open = async (n: AppNotification) => {
    setAnchor(null);
    if (!n.readAt) await api.post(`/notifications/${n.id}/read`).catch(() => undefined);
    load();
    navigate(n.link ?? '/notifications');
  };
  const unread = inbox?.unread ?? 0;

  return (
    <>
      <Tooltip title={unread ? `${unread} unread notification(s)` : 'Notifications'}>
        <IconButton aria-label={`Notifications, ${unread} unread`} onClick={(e) => { setAnchor(e.currentTarget); load(); }}>
          <Badge badgeContent={unread} color="error" max={99}><NotificationsIcon /></Badge>
        </IconButton>
      </Tooltip>
      <Popover open={!!anchor} anchorEl={anchor} onClose={() => setAnchor(null)} anchorOrigin={{ vertical: 'bottom', horizontal: 'right' }}
               transformOrigin={{ vertical: 'top', horizontal: 'right' }} slotProps={{ paper: { sx: { width: 380, maxWidth: 'calc(100vw - 32px)' } } }}>
        <Stack direction="row" alignItems="center" justifyContent="space-between" sx={{ px: 2, py: 1.5 }}>
          <Typography fontWeight={600}>Notifications</Typography>
          {unread > 0 && <Button size="small" onClick={async () => { await api.post('/notifications/read-all').catch(() => undefined); load(); }}>Mark all read</Button>}
        </Stack>
        <Divider />
        {!inbox?.items.length ? (
          <Box sx={{ p: 3, textAlign: 'center' }}><Typography variant="body2" color="text.secondary">Nothing yet</Typography></Box>
        ) : (
          <List dense disablePadding sx={{ maxHeight: 420, overflow: 'auto' }}>
            {inbox.items.map((n) => {
              const meta = NOTIFICATION_META[n.type];
              return (
                <ListItemButton key={n.id} onClick={() => open(n)} sx={{ alignItems: 'flex-start', bgcolor: n.readAt ? undefined : 'action.hover' }}>
                  <ListItemIcon sx={{ minWidth: 36, mt: 0.5, color: `${meta?.color ?? 'primary'}.main` }}>{meta?.icon}</ListItemIcon>
                  <ListItemText primary={n.title} secondary={`${meta?.label ?? n.type} · ${when(n.createdAt)}`}
                                primaryTypographyProps={{ variant: 'body2', fontWeight: n.readAt ? 400 : 600 }} />
                </ListItemButton>);
            })}
          </List>)}
        <Divider />
        <Box sx={{ p: 1, textAlign: 'center' }}><Button size="small" onClick={() => { setAnchor(null); navigate('/notifications'); }}>See all and settings</Button></Box>
      </Popover>
    </>
  );
}
