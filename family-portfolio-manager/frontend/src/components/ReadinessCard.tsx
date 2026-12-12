import { Alert, Button, Card, CardContent, CardHeader, Chip, Stack, Typography } from '@mui/material';
import { api } from '../api/client';
import { useApi } from '../utils/useApi';

type Level = 'OK' | 'INFO' | 'WARN' | 'FAIL';
interface Readiness { overall: Level; checkedAt: string; checks: { area: string; level: Level; message: string }[] }
const COLOR: Record<Level, 'success' | 'info' | 'warning' | 'error'> = { OK: 'success', INFO: 'info', WARN: 'warning', FAIL: 'error' };
const LABEL: Record<Level, string> = { OK: 'OK', INFO: 'Note', WARN: 'Check', FAIL: 'Fix' };

/** Production readiness for administrators: what is set up, missing or risky. Read-only. */
export function ReadinessCard() {
  const r = useApi(() => api.get<Readiness>('/admin/readiness').then((x) => x.data), []);
  return (
    <Card>
      <CardHeader title="System readiness" subheader="Settings and state that matter for a real deployment (administrators only)"
                  action={<Button size="small" onClick={r.reload} disabled={r.loading}>Check again</Button>} />
      <CardContent sx={{ pt: 0 }}>
        {r.error && <Alert severity="error">{r.error}</Alert>}
        {r.data && (
          <Stack spacing={1.25}>
            <Alert severity={COLOR[r.data.overall]} sx={{ mb: 0.5 }}>
              {r.data.overall === 'OK' ? 'Ready: nothing needs attention.' : r.data.overall === 'FAIL'
                ? 'Some settings must be fixed before this is used by others.' : 'Working, with some settings to review for a public deployment.'}
            </Alert>
            {[...r.data.checks].sort((a, b) => ['FAIL', 'WARN', 'INFO', 'OK'].indexOf(a.level) - ['FAIL', 'WARN', 'INFO', 'OK'].indexOf(b.level)).map((c) => (
              <Stack key={c.area} direction="row" spacing={1.5} alignItems="flex-start">
                <Chip size="small" color={COLOR[c.level]} variant={c.level === 'OK' ? 'outlined' : 'filled'} label={LABEL[c.level]} sx={{ minWidth: 56 }} />
                <Typography variant="body2"><strong>{c.area}.</strong> {c.message}</Typography>
              </Stack>))}
          </Stack>)}
      </CardContent>
    </Card>
  );
}
