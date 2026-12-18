import { CssBaseline, PaletteMode, ThemeProvider } from '@mui/material';
import { createContext, useContext, useMemo, useState } from 'react';
import { Navigate, Route, Routes, useLocation } from 'react-router-dom';
import { useAuth } from './auth/AuthContext';
import { Layout } from './components/Layout';
import { Loading } from './components/States';
import { buildTheme } from './theme';
import { LoginPage, RegisterPage, ForgotPasswordPage, ResetPasswordPage, JoinPage } from './pages/AuthPages';
import TermsPage from './pages/TermsPage';
import FamiliesPage from './pages/platform/FamiliesPage';
import HealthPage from './pages/platform/HealthPage';
import DashboardPage from './pages/DashboardPage';
import FamilyPage from './pages/FamilyPage';
import AccountsPage from './pages/AccountsPage';
import InstrumentsPage from './pages/InstrumentsPage';
import TransactionsPage from './pages/TransactionsPage';
import HoldingsPage from './pages/HoldingsPage';
import SettingsPage from './pages/SettingsPage';
import AnalyticsPage from './pages/AnalyticsPage';
import DividendsPage from './pages/DividendsPage';
import ReportsPage from './pages/ReportsPage';
import SipPage from './pages/SipPage';
import LumpsumPage from './pages/LumpsumPage';
import InsightsPage from './pages/insights/InsightsPage';
import EmergencyPage from './pages/EmergencyPage';
import PlannersPage from './pages/PlannersPage';
import HelpPage from './pages/HelpPage';
import { TwoFactorGate } from './components/TwoFactor';
import { TourProvider } from './components/Tour';
import NetWorthPage from './pages/NetWorthPage';
import WatchlistPage from './pages/WatchlistPage';
import NotificationsPage from './pages/NotificationsPage';
import DocumentsPage from './pages/DocumentsPage';
import ImportsPage from './pages/imports/ImportsPage';
import ImportJobPage from './pages/imports/ImportJobPage';
import UsersPage from './pages/admin/UsersPage';
import ManualPricesPage from './pages/admin/ManualPricesPage';
import MarketDataPage from './pages/admin/MarketDataPage';
import ReconciliationPage from './pages/admin/ReconciliationPage';

const ColorModeCtx = createContext<{ mode: PaletteMode; toggle: () => void }>({ mode: 'light', toggle: () => {} });
export const useColorMode = () => useContext(ColorModeCtx);

function readMode(): PaletteMode {
  try {
    const saved = localStorage.getItem('fw-theme');
    if (saved === 'light' || saved === 'dark') return saved;
  } catch { /* storage unavailable */ }
  return window.matchMedia?.('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
}

function RequireAuth({ children, admin, platform }: { children: JSX.Element; admin?: boolean; platform?: boolean }) {
  const { user, loading, isAdmin, isPlatformAdmin, needsTwoFactorSetup } = useAuth();
  const location = useLocation();
  if (loading) return <Loading />;
  if (!user) return <Navigate to="/login" state={{ from: location }} replace />;
  if (needsTwoFactorSetup) return <TwoFactorGate />;
  if (admin && !isAdmin) return <Navigate to="/" replace />;
  if (platform && !isPlatformAdmin) return <Navigate to="/" replace />;
  return children;
}

export default function App() {
  const [mode, setMode] = useState<PaletteMode>(readMode);
  const theme = useMemo(() => buildTheme(mode), [mode]);
  const ctx = useMemo(() => ({
    mode,
    toggle: () => setMode((m) => {
      const next = m === 'light' ? 'dark' : 'light';
      try { localStorage.setItem('fw-theme', next); } catch { /* ignore */ }
      return next;
    }),
  }), [mode]);

  return (
    <ColorModeCtx.Provider value={ctx}>
      <ThemeProvider theme={theme}>
        <CssBaseline />
        <Routes>
          <Route path="/login" element={<LoginPage />} />
          <Route path="/register" element={<RegisterPage />} />
          <Route path="/join/:token" element={<JoinPage />} />
          <Route path="/terms" element={<TermsPage />} />
          <Route path="/forgot-password" element={<ForgotPasswordPage />} />
          <Route path="/reset-password" element={<ResetPasswordPage />} />
          <Route element={<RequireAuth><TourProvider><Layout /></TourProvider></RequireAuth>}>
            <Route index element={<DashboardPage />} />
            <Route path="family" element={<FamilyPage />} />
            <Route path="accounts" element={<AccountsPage />} />
            <Route path="instruments" element={<InstrumentsPage />} />
            <Route path="transactions" element={<TransactionsPage />} />
            <Route path="holdings/:kind" element={<HoldingsPage />} />
            <Route path="imports" element={<ImportsPage />} />
            <Route path="imports/:id" element={<ImportJobPage />} />
            <Route path="analytics" element={<AnalyticsPage />} />
            <Route path="dividends" element={<DividendsPage />} />
            <Route path="reports" element={<ReportsPage />} />
            <Route path="sips" element={<SipPage />} />
            <Route path="lumpsum" element={<LumpsumPage />} />
            <Route path="insights/:tab?" element={<InsightsPage />} />
            <Route path="planners/:tab?" element={<PlannersPage />} />
            <Route path="help" element={<HelpPage />} />
            <Route path="net-worth" element={<NetWorthPage />} />
            <Route path="watchlist" element={<WatchlistPage />} />
            <Route path="notifications" element={<NotificationsPage />} />
            <Route path="documents" element={<DocumentsPage />} />
            <Route path="settings" element={<SettingsPage />} />
            <Route path="admin/users" element={<RequireAuth admin><UsersPage /></RequireAuth>} />
            <Route path="emergency" element={<RequireAuth admin><EmergencyPage /></RequireAuth>} />
            <Route path="admin/market-data" element={<RequireAuth platform><MarketDataPage /></RequireAuth>} />
            <Route path="admin/prices" element={<RequireAuth admin><ManualPricesPage /></RequireAuth>} />
            <Route path="platform/families" element={<RequireAuth platform><FamiliesPage /></RequireAuth>} />
            <Route path="platform/health" element={<RequireAuth platform><HealthPage /></RequireAuth>} />
            <Route path="admin/reconciliation" element={<RequireAuth admin><ReconciliationPage /></RequireAuth>} />
          </Route>
          <Route path="*" element={<Navigate to="/" replace />} />
        </Routes>
      </ThemeProvider>
    </ColorModeCtx.Provider>
  );
}
