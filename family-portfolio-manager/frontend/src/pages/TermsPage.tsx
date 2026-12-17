import { Box, Card, CardContent, Link, Stack, Typography } from '@mui/material';
import { Link as RouterLink } from 'react-router-dom';

/** Plain-language terms and privacy notice shown before a family creates its space. */
export default function TermsPage() {
  const section = (title: string, ...lines: string[]) => (
    <Box>
      <Typography variant="h6" gutterBottom>{title}</Typography>
      {lines.map((l) => <Typography key={l} paragraph>{l}</Typography>)}
    </Box>
  );
  return (
    <Box sx={{ minHeight: '100vh', display: 'grid', placeItems: 'center', p: 2, bgcolor: 'background.default' }}>
      <Card sx={{ width: '100%', maxWidth: 760 }}>
        <CardContent sx={{ p: { xs: 3, sm: 4 } }}>
          <Typography variant="overline" color="primary" sx={{ fontWeight: 800 }}>Family Wealth Manager</Typography>
          <Typography variant="h4" component="h1" sx={{ mb: 3 }}>Terms and privacy</Typography>
          <Stack spacing={2}>
            {section('Your family space is private',
              'Each family gets its own space. People in other families who use this app cannot see your members, accounts, transactions, holdings, documents or any other record, and you cannot see theirs.',
              'Inside your space, the family administrator decides who can see or change which family member\'s records.')}
            {section('Who runs the app',
              'This installation is run by a person (the platform administrator) who looks after the server, prices and backups. The app does not show them your finances. Anyone who controls the server or its database could still read the data stored there, so only join an installation run by someone you trust.')}
            {section('What is stored',
              'The details you enter or import: family members, accounts, transactions, holdings, SIPs, net worth, watchlists, notes and uploaded documents (stored encrypted). Your password is stored only as a secure hash.',
              'Never enter broker or bank passwords, trading PINs or one-time codes: the app does not ask for them and does not store them. It never places trades.')}
            {section('Not financial advice',
              'Figures are calculated from what you record and from public prices, which can be late or missing; the app marks such prices clearly. Check important numbers against your official statements. Nothing here is investment, tax or legal advice.')}
            {section('Your data, your choice',
              'The family administrator can download all of the family\'s data at any time (Settings → Your family) and can delete the family space permanently. Deleting removes every record and document of the family from the app; backups made earlier expire on the server\'s normal schedule.')}
          </Stack>
          <Link component={RouterLink} to="/login" sx={{ display: 'inline-block', mt: 2 }}>Back to sign in</Link>
        </CardContent>
      </Card>
    </Box>
  );
}
