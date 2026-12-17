import { Stack } from '@mui/material';
import { PageHeader } from '../../components/PageHeader';
import { ReadinessCard } from '../../components/ReadinessCard';

/** Whether this installation is safe to share: HTTPS, keys, email, backups, sign-up. */
export default function HealthPage() {
  return (
    <>
      <PageHeader title="Server Health" subtitle="Checks for running this app for several families" />
      <Stack sx={{ maxWidth: 900 }}><ReadinessCard /></Stack>
    </>
  );
}
