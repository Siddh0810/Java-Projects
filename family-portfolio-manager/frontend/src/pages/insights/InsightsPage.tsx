import { Box, Tab, Tabs } from '@mui/material';
import { useState } from 'react';
import { Navigate, useNavigate, useParams } from 'react-router-dom';
import { api } from '../../api/client';
import type { FamilyMember } from '../../api/types';
import { MemberScope } from '../../components/MemberScope';
import { PageHeader } from '../../components/PageHeader';
import { useApi } from '../../utils/useApi';
import { AllocationTab } from './AllocationTab';
import { CostsTab } from './CostsTab';
import { ExposureTab } from './ExposureTab';
import { GoalsTab } from './GoalsTab';
import { RiskTab } from './RiskTab';
import { TaxTab } from './TaxTab';

const TABS = [
  { key: 'exposure', label: 'Exposure & overlap', scoped: true },
  { key: 'tax', label: 'Tax harvesting', scoped: true },
  { key: 'allocation', label: 'Allocation', scoped: true },
  { key: 'costs', label: 'Fund costs', scoped: true },
  { key: 'goals', label: 'Goals', scoped: false },
  { key: 'risk', label: 'Risk & returns', scoped: true },
] as const;

/** Analysis of what the family owns: look-through, tax, allocation, costs, goals and risk. Information only, never advice or trades. */
export default function InsightsPage() {
  const { tab = 'exposure' } = useParams();
  const navigate = useNavigate();
  const [scope, setScope] = useState<number[]>([]);
  const members = useApi(() => api.get<FamilyMember[]>('/family-members').then((r) => r.data), []);
  const current = TABS.find((t) => t.key === tab);
  if (!current) return <Navigate to="/insights" replace />;

  return (
    <>
      <PageHeader title="Insights" subtitle="A closer look at what you own. Information to help you decide, not investment or tax advice."
                  actions={current.scoped && members.data && <MemberScope members={members.data} value={scope} onChange={setScope} />} />
      <Box sx={{ borderBottom: 1, borderColor: 'divider', mb: 2 }}>
        <Tabs value={current.key} onChange={(_, v) => navigate(`/insights/${v}`)} variant="scrollable" scrollButtons="auto" allowScrollButtonsMobile>
          {TABS.map((t) => <Tab key={t.key} value={t.key} label={t.label} />)}
        </Tabs>
      </Box>
      {current.key === 'exposure' && <ExposureTab scope={scope} />}
      {current.key === 'tax' && <TaxTab scope={scope} />}
      {current.key === 'allocation' && <AllocationTab scope={scope} />}
      {current.key === 'costs' && <CostsTab scope={scope} />}
      {current.key === 'goals' && <GoalsTab />}
      {current.key === 'risk' && <RiskTab scope={scope} />}
    </>
  );
}
