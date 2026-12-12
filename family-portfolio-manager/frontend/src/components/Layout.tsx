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
import { ReactNode, useState } from 'react';
import { Link as RouterLink, Outlet, useLocation, useNavigate } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { useColorMode } from '../App';
import { NotificationBell } from './NotificationBell';

const DRAWER = 248;

interface NavItem { label: string; to: string; icon: ReactNode; phase?: number; admin?: boolean }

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
  { label: 'Dividends', to: '/dividends', icon: <PaymentsIcon /> },
  { label: 'Watchlist', to: '/watchlist', icon: <VisibilityIcon /> },
  { label: 'Analytics', to: '/analytics', icon: <InsightsIcon /> },
  { label: 'Net Worth', to: '/net-worth', icon: <AccountBalanceIcon /> },
  { label: 'Reports', to: '/reports', icon: <DescriptionIcon /> },
  { label: 'Documents', to: '/documents', icon: <FolderIcon /> },
  { label: 'Notifications', to: '/notifications', icon: <NotificationsIcon /> },
  { label: 'Settings', to: '/settings', icon: <SettingsIcon /> },
];
const ADMIN_NAV: NavItem[] = [
  { label: 'Users & Access', to: '/admin/users', icon: <AdminIcon />, admin: true },
  { label: 'Market Data', to: '/admin/market-data', icon: <MarketIcon />, admin: true },
  { label: 'Manual Prices', to: '/admin/prices', icon: <PriceIcon />, admin: true },
  { label: 'Reconciliation', to: '/admin/reconciliation', icon: <RuleIcon />, admin: true },
];

export function Layout() {
  const theme = useTheme();
  const desktop = useMediaQuery(theme.breakpoints.up('md'));
  const compact = useMediaQuery(theme.breakpoints.down('sm'));
  const [open, setOpen] = useState(false);
  const [menu, setMenu] = useState<HTMLElement | null>(null);
  const { user, isAdmin, canWrite, logout } = useAuth();
  const { mode, toggle } = useColorMode();
  const location = useLocation();
  const navigate = useNavigate();

  const renderItem = (item: NavItem) => {
    const selected = item.to === '/' ? location.pathname === '/' : location.pathname.startsWith(item.to);
    return (
      <ListItemButton key={item.to} component={RouterLink} to={item.to} selected={selected} disabled={!!item.phase}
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
      {isAdmin && (<><Divider sx={{ mx: 2 }} /><List dense subheader={<Typography variant="overline" sx={{ px: 3 }}>Admin</Typography>}>{ADMIN_NAV.map(renderItem)}</List></>)}
    </Box>
  );

  return (
    <Box sx={{ display: 'flex', minHeight: '100vh' }}>
      <AppBar position="fixed" color="inherit" elevation={0} sx={{ borderBottom: 1, borderColor: 'divider', zIndex: (t) => t.zIndex.drawer + 1 }}>
        <Toolbar sx={{ gap: 1 }}>
          {!desktop && <IconButton edge="start" aria-label="Open navigation" onClick={() => setOpen(true)}><MenuIcon /></IconButton>}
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
            <MenuItem disabled>{user?.fullName} · {user?.roles.join(', ').toLowerCase().replace('_', ' ')}</MenuItem>
            <MenuItem onClick={() => { setMenu(null); navigate('/settings'); }}>Settings</MenuItem>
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
      </Box>
    </Box>
  );
}
