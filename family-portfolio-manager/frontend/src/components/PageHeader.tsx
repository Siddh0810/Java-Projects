import { Box, Stack, Typography } from '@mui/material';
import { ReactNode } from 'react';

export function PageHeader({ title, subtitle, actions }: { title: string; subtitle?: string; actions?: ReactNode }) {
  return (
    <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between" alignItems={{ md: 'center' }} spacing={2} sx={{ mb: 3 }}>
      {/* minWidth 0 + overflowWrap: long subtitles (e.g. file names without spaces) wrap instead of widening the page */}
      <Box sx={{ minWidth: 0 }}>
        <Typography variant="h4" component="h1">{title}</Typography>
        {subtitle && <Typography color="text.secondary" sx={{ overflowWrap: 'anywhere' }}>{subtitle}</Typography>}
      </Box>
      {actions && (
        <Stack direction="row" spacing={1} useFlexGap
               sx={{ flexWrap: 'wrap', rowGap: 1, flexShrink: 0, '& .MuiButton-root': { whiteSpace: 'nowrap' },
                     '& .MuiStack-root': { flexWrap: 'wrap', rowGap: 1 } }}>
          {actions}
        </Stack>
      )}
    </Stack>
  );
}
