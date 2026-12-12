import { Button, Dialog, DialogActions, DialogContent, DialogContentText, DialogTitle, TextField } from '@mui/material';
import { useState } from 'react';

export function ConfirmDialog({ open, title, message, confirmLabel = 'Confirm', requireReason, danger, onCancel, onConfirm }: {
  open: boolean; title: string; message: string; confirmLabel?: string; requireReason?: boolean; danger?: boolean;
  onCancel: () => void; onConfirm: (reason: string) => void | Promise<void>;
}) {
  const [reason, setReason] = useState('');
  const [busy, setBusy] = useState(false);
  return (
    <Dialog open={open} onClose={onCancel} maxWidth="xs" fullWidth>
      <DialogTitle>{title}</DialogTitle>
      <DialogContent>
        <DialogContentText>{message}</DialogContentText>
        {requireReason && (
          <TextField autoFocus fullWidth margin="normal" label="Reason (kept in the audit trail)" value={reason}
                     onChange={(e) => setReason(e.target.value)} inputProps={{ maxLength: 500 }} />
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onCancel}>Cancel</Button>
        <Button variant="contained" color={danger ? 'error' : 'primary'} disabled={busy || (requireReason && !reason.trim())}
                onClick={async () => { setBusy(true); try { await onConfirm(reason.trim()); setReason(''); } finally { setBusy(false); } }}>
          {confirmLabel}
        </Button>
      </DialogActions>
    </Dialog>
  );
}
