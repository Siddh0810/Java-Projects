import { Alert, Box, Button, CircularProgress, Typography } from '@mui/material';
import { ReactNode } from 'react';

export function Loading() {
  return <Box sx={{ display: 'flex', justifyContent: 'center', p: 6 }} role="status" aria-label="Loading"><CircularProgress /></Box>;
}

export function ErrorState({ message, onRetry }: { message: string; onRetry?: () => void }) {
  return <Alert severity="error" action={onRetry && <Button color="inherit" onClick={onRetry}>Retry</Button>}>{message}</Alert>;
}

export function EmptyState({ title, hint, action }: { title: string; hint?: string; action?: ReactNode }) {
  return (
    <Box sx={{ textAlign: 'center', py: 6, px: 2 }}>
      <Typography variant="h6">{title}</Typography>
      {hint && <Typography color="text.secondary" sx={{ mt: 1, mb: 2 }}>{hint}</Typography>}
      {action}
    </Box>
  );
}
