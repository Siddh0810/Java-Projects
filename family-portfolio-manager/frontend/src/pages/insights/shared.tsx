import { Box, Card, CardContent, Typography } from '@mui/material';
import type { ReactNode } from 'react';

/** Query options for a member scope: an empty scope means everyone this user can see. */
export function scoped(scope: number[], extra: Record<string, unknown> = {}) {
  return { params: { memberIds: scope.length ? scope : undefined, ...extra }, paramsSerializer: { indexes: null } };
}

export function Notes({ notes }: { notes?: string[] }) {
  if (!notes?.length) return null;
  return (
    <Box component="ul" sx={{ mt: 2, mb: 0, pl: 2.5, color: 'text.secondary' }}>
      {notes.map((n) => <Typography component="li" variant="caption" display="list-item" key={n}>{n}</Typography>)}
    </Box>
  );
}

export function Section({ title, subtitle, action, children }: { title: string; subtitle?: string; action?: ReactNode; children: ReactNode }) {
  return (
    <Card sx={{ mb: 2 }}>
      <CardContent>
        <Box sx={{ display: 'flex', alignItems: 'flex-start', justifyContent: 'space-between', gap: 1, flexWrap: 'wrap', mb: 1 }}>
          <Box>
            <Typography variant="h6" component="h2">{title}</Typography>
            {subtitle && <Typography variant="body2" color="text.secondary">{subtitle}</Typography>}
          </Box>
          {action}
        </Box>
        {children}
      </CardContent>
    </Card>
  );
}

export function Stat({ label, value, hint }: { label: string; value: ReactNode; hint?: string }) {
  return (
    <Card variant="outlined" sx={{ flex: '1 1 180px' }}>
      <CardContent sx={{ py: 1.5, '&:last-child': { pb: 1.5 } }}>
        <Typography variant="caption" color="text.secondary">{label}</Typography>
        <Typography variant="h6" component="p" sx={{ fontVariantNumeric: 'tabular-nums' }}>{value}</Typography>
        {hint && <Typography variant="caption" color="text.secondary">{hint}</Typography>}
      </CardContent>
    </Card>
  );
}

/** A percentage without a forced plus sign (weights, shares). Missing stays a dash, never 0. */
export function pct(v?: number | null, digits = 2) {
  return v === null || v === undefined ? '—' : `${Number(v).toFixed(digits)}%`;
}
