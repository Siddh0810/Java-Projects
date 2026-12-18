import { AppBar, Box, Chip, Divider, Drawer, IconButton, List, ListItemButton, ListItemIcon, ListItemText, Menu, MenuItem,
  Toolbar, Tooltip, Typography, useMediaQuery, useTheme, Button } from '@mui/material';
import MenuIcon from '@mui/icons-material/Menu';
import DashboardIcon from '@mui/icons-material/SpaceDashboardOutlined';
import PeopleIcon from '@mui/icons-material/PeopleAltOutlined';
import ShowChartIcon from '@mui/icons-material/ShowChart';
import PieChartIcon from '@mui/icons-material/DonutLargeOutlined';
import EventRepeatIcon from '@mui/icons-material/EventRepeatOutlined';
import ReceiptIcon from '@mui/icons-material/ReceiptLongOutlined';
import PaymentsIcon from '@mui/icons-material/PaymentsOutlined';
import VisibilityIcon from '@mui/icons-material/VisibilityOutlined';
import InsightsIcon from '@mui/icons-material/InsightsOutlined';
import AccountBalanceIcon from '@mui/icons-material/AccountBalanceOutlined';
import DescriptionIcon from '@mui/icons-material/DescriptionOutlined';
import FolderIcon from '@mui/icons-material/FolderOutlined';
import NotificationsIcon from '@mui/icons-material/NotificationsOutlined';
import SettingsIcon from '@mui/icons-material/SettingsOutlined';
import WalletIcon from '@mui/icons-material/AccountBalanceWalletOutlined';
import CategoryIcon from '@mui/icons-material/CategoryOutlined';
import AdminIcon from '@mui/icons-material/AdminPanelSettingsOutlined';
import RuleIcon from '@mui/icons-material/RuleOutlined';
import UploadIcon from '@mui/icons-material/UploadFileOutlined';
import MarketIcon from '@mui/icons-material/CandlestickChartOutlined';
import PriceIcon from '@mui/icons-material/PriceChangeOutlined';
import AddIcon from '@mui/icons-material/Add';
import DarkModeIcon from '@mui/icons-material/DarkModeOutlined';
import LightModeIcon from '@mui/icons-material/LightModeOutlined';
import AccountCircle from '@mui/icons-material/AccountCircleOutlined';
import HomeIcon from '@mui/icons-material/HomeOutlined';
import SavingsIcon from '@mui/icons-material/SavingsOutlined';
import FamiliesIcon from '@mui/icons-material/Diversity3Outlined';
import HealthIcon from '@mui/icons-material/MonitorHeartOutlined';
import LightbulbIcon from '@mui/icons-material/LightbulbOutlined';
import EmergencyIcon from '@mui/icons-material/HealthAndSafetyOutlined';
import PlannerIcon from '@mui/icons-material/CalculateOutlined';
import { ReactNode, useState } from 'react';
import { Link as RouterLink, Outlet, useLocation, useNavigate } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { useColorMode } from '../App';
import { NotificationBell } from './NotificationBell';
import { SessionGuard } from './SessionGuard';
import { useTour } from './Tour';

const DRAWER = 248;

interface NavItem { label: string; to: string; icon: ReactNode; phase?: number }

// Items with a phase number are not built yet; they are shown disabled so nobody mistakes them for working features.
const NAV: NavItem[] = [
  { label: 'Dashboard', to: '/', icon: <DashboardIcon /> },
  { label: 'Family Members', to: '/family', icon: <PeopleIcon /> },
  { label: 'Accounts', to: '/accounts', icon: <WalletIcon /> },
  { label: 'Stocks', to: '/holdings/stocks', icon: <ShowChartIcon /> },
  { label: 'Mutual Funds', to: '/holdings/mutual-funds', icon: <PieChartIcon /> },
  { label: 'All Holdings', to: '/holdings/all', icon: <CategoryIcon /> },
  { label: 'Transactions', to: '/transactions', icon: <ReceiptIcon /> },
  { label: 'Import', to: '/imports', icon: <UploadIcon /> },
  { label: 'Instruments', to: '/instruments', icon: <CategoryIcon /> },
  { label: 'SIP Manager', to: '/sips', icon: <EventRepeatIcon /> },
  { label: 'Lumpsum Check', to: '/lumpsum', icon: <SavingsIcon /> },
  { label: 'Dividends', to: '/dividends', icon: <PaymentsIcon /> },
  { label: 'Watchlist', to: '/watchlist', icon: <VisibilityIcon /> },
  { label: 'Analytics', to: '/analytics', icon: <InsightsIcon /> },
  { label: 'Insights', to: '/insights', icon: <LightbulbIcon /> },
  { label: 'Planners', to: '/planners', icon: <PlannerIcon /> },
  { label: 'Net Worth', to: '/net-worth', icon: <AccountBalanceIcon /> },
  { label: 'Reports', to: '/reports', icon: <DescriptionIcon /> },
  { label: 'Documents', to: '/documents', icon: <FolderIcon /> },
  { label: 'Notifications', to: '/notifications', icon: <NotificationsIcon /> },
  { label: 'Settings', to: '/settings', icon: <SettingsIcon /> },
];
/** Running one family: its people, access and checks. */
const FAMILY_ADMIN_NAV: NavItem[] = [
  { label: 'Users & Access', to: '/admin/users', icon: <AdminIcon /> },
  { label: 'Emergency file', to: '/emergency', icon: <EmergencyIcon /> },
  { label: 'Reconciliation', to: '/admin/reconciliation', icon: <RuleIcon /> },
  { label: 'Manual Prices', to: '/admin/prices', icon: <PriceIcon /> },
];
/** Running the installation for every family: shared prices, invites and health. No family's finances. */
const PLATFORM_NAV: NavItem[] = [
  { label: 'Families & Invites', to: '/platform/families', icon: <FamiliesIcon /> },
  { label: 'Market Data', to: '/admin/market-data', icon: <MarketIcon /> },
  { label: 'Manual Prices', to: '/admin/prices', icon: <PriceIcon /> },
  { label: 'Server Health', to: '/platform/health', icon: <HealthIcon /> },
];

export function Layout() {
  const theme = useTheme();
  const desktop = useMediaQuery(theme.breakpoints.up('md'));
  const compact = useMediaQuery(theme.breakpoints.down('sm'));
  const [open, setOpen] = useState(false);
  const [menu, setMenu] = useState<HTMLElement | null>(null);
  const { user, isAdmin, isPlatformAdmin, canWrite, household, logout } = useAuth();
  const { mode, toggle } = useColorMode();
  const tour = useTour();
  const location = useLocation();
  const navigate = useNavigate();

  const renderItem = (item: NavItem) => {
    const selected = item.to === '/' ? location.pathname === '/' : location.pathname.startsWith(item.to);
    return (
      <ListItemButton key={item.to} component={RouterLink} to={item.to} selected={selected} disabled={!!item.phase} data-tour={item.to}
                      onClick={() => setOpen(false)} sx={{ borderRadius: 2, mx: 1, my: 0.25 }}>
        <ListItemIcon sx={{ minWidth: 36 }}>{item.icon}</ListItemIcon>
        <ListItemText primary={item.label} primaryTypographyProps={{ fontSize: 14 }} />
        {item.phase && <Chip size="small" label={`Phase ${item.phase}`} sx={{ fontSize: 10, height: 18 }} />}
      </ListItemButton>
    );
  };

  const drawer = (
    <Box sx={{ overflowY: 'auto' }}>
      <Toolbar>
        <Typography variant="h6" color="primary" sx={{ fontWeight: 800 }}>Family Wealth</Typography>
      </Toolbar>
      <List dense>{NAV.map(renderItem)}</List>
      {isAdmin && (<><Divider sx={{ mx: 2 }} /><List dense subheader={<Typography variant="overline" sx={{ px: 3 }}>Family admin</Typography>}>{FAMILY_ADMIN_NAV.filter((i) => !isPlatformAdmin || i.to !== '/admin/prices').map(renderItem)}</List></>)}
      {isPlatformAdmin && (<><Divider sx={{ mx: 2 }} /><List dense subheader={<Typography variant="overline" sx={{ px: 3 }}>Platform</Typography>}>{PLATFORM_NAV.map(renderItem)}</List></>)}
    </Box>
  );

  return (
    <Box sx={{ display: 'flex', minHeight: '100vh' }}>
      <AppBar position="fixed" color="inherit" elevation={0} sx={{ borderBottom: 1, borderColor: 'divider', zIndex: (t) => t.zIndex.drawer + 1 }}>
        <Toolbar sx={{ gap: 1 }}>
          {!desktop && <IconButton edge="start" aria-label="Open navigation" onClick={() => setOpen(true)}><MenuIcon /></IconButton>}
          {household && (
            <Tooltip title="Your family space: only its members' data is shown here">
              <Chip icon={<HomeIcon />} label={household.name} variant="outlined" sx={{ maxWidth: { xs: 140, sm: 260 } }} />
            </Tooltip>
          )}
          <Box sx={{ flexGrow: 1 }} />
          {canWrite && (
            desktop || !compact
              ? <Button variant="contained" startIcon={<AddIcon />} onClick={() => navigate('/transactions?new=1')}>Add Investment</Button>
              : <Tooltip title="Add Investment">
                  <IconButton color="primary" aria-label="Add Investment" onClick={() => navigate('/transactions?new=1')}
                              sx={{ bgcolor: 'primary.main', color: 'primary.contrastText', '&:hover': { bgcolor: 'primary.dark' } }}><AddIcon /></IconButton>
                </Tooltip>
          )}
          <NotificationBell />
          <Tooltip title={mode === 'light' ? 'Dark mode' : 'Light mode'}>
            <IconButton onClick={toggle} aria-label="Toggle colour theme">{mode === 'light' ? <DarkModeIcon /> : <LightModeIcon />}</IconButton>
          </Tooltip>
          <IconButton aria-label="Account menu" onClick={(e) => setMenu(e.currentTarget)}><AccountCircle /></IconButton>
          <Menu anchorEl={menu} open={!!menu} onClose={() => setMenu(null)}>
            <MenuItem disabled>{user?.fullName} · {user?.roles.map((r) => r.toLowerCase().replace(/_/g, ' ')).join(', ')}</MenuItem>
            <MenuItem onClick={() => { setMenu(null); navigate('/settings'); }}>Settings</MenuItem>
            <MenuItem onClick={() => { setMenu(null); navigate('/help'); }}>Help &amp; guide video</MenuItem>
            <MenuItem onClick={() => { setMenu(null); tour.start(); }}>Take the tour</MenuItem>
            <MenuItem onClick={async () => { setMenu(null); await logout(); navigate('/login'); }}>Log out</MenuItem>
          </Menu>
        </Toolbar>
      </AppBar>
      <Drawer variant={desktop ? 'permanent' : 'temporary'} open={desktop || open} onClose={() => setOpen(false)}
              sx={{ width: DRAWER, flexShrink: 0, '& .MuiDrawer-paper': { width: DRAWER, boxSizing: 'border-box' } }}>
        {drawer}
      </Drawer>
      <Box component="main" sx={{ flexGrow: 1, p: { xs: 2, md: 4 }, width: { md: `calc(100% - ${DRAWER}px)` }, minWidth: 0 }}>
        <Toolbar />
        <Outlet />
        <SessionGuard />
      </Box>
    </Box>
  );
}
