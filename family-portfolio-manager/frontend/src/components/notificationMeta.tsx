import AlertIcon from '@mui/icons-material/NotificationsActiveOutlined';
import MoveIcon from '@mui/icons-material/TrendingUpOutlined';
import PortfolioIcon from '@mui/icons-material/ShowChartOutlined';
import SummaryIcon from '@mui/icons-material/SummarizeOutlined';
import NavIcon from '@mui/icons-material/DonutLargeOutlined';
import SipIcon from '@mui/icons-material/EventRepeatOutlined';
import MissingIcon from '@mui/icons-material/HelpOutlineOutlined';
import FailureIcon from '@mui/icons-material/ErrorOutlineOutlined';
import ImportIcon from '@mui/icons-material/UploadFileOutlined';
import TopupIcon from '@mui/icons-material/SavingsOutlined';
import MixIcon from '@mui/icons-material/PieChartOutline';
import TaxIcon from '@mui/icons-material/ReceiptLongOutlined';
import GoalIcon from '@mui/icons-material/FlagOutlined';
import MonthIcon from '@mui/icons-material/CalendarMonthOutlined';
import type { ReactNode } from 'react';
import type { NotificationType } from '../api/types';

export const NOTIFICATION_META: Record<NotificationType, { label: string; icon: ReactNode; color: 'primary' | 'warning' | 'error' | 'info' | 'success' }> = {
  PRICE_ALERT: { label: 'Watchlist alert', icon: <AlertIcon fontSize="small" />, color: 'warning' },
  STOCK_MOVEMENT: { label: 'Big move', icon: <MoveIcon fontSize="small" />, color: 'info' },
  PORTFOLIO_MOVEMENT: { label: 'Portfolio move', icon: <PortfolioIcon fontSize="small" />, color: 'info' },
  DAILY_SUMMARY: { label: 'Daily summary', icon: <SummaryIcon fontSize="small" />, color: 'primary' },
  NAV_UPDATE: { label: 'NAV update', icon: <NavIcon fontSize="small" />, color: 'primary' },
  UPCOMING_SIP: { label: 'SIP due', icon: <SipIcon fontSize="small" />, color: 'success' },
  MISSING_MARKET_DATA: { label: 'Missing prices', icon: <MissingIcon fontSize="small" />, color: 'warning' },
  PROVIDER_FAILURE: { label: 'Refresh problem', icon: <FailureIcon fontSize="small" />, color: 'error' },
  IMPORT_COMPLETED: { label: 'Import', icon: <ImportIcon fontSize="small" />, color: 'success' },
  TOPUP_SIGNAL: { label: 'Lumpsum check', icon: <TopupIcon fontSize="small" />, color: 'info' },
  ALLOCATION_DRIFT: { label: 'Asset mix', icon: <MixIcon fontSize="small" />, color: 'warning' },
  TAX_HARVEST: { label: 'Tax allowance', icon: <TaxIcon fontSize="small" />, color: 'info' },
  GOAL_BEHIND: { label: 'Goal behind', icon: <GoalIcon fontSize="small" />, color: 'warning' },
  MONTHLY_SUMMARY: { label: 'Monthly summary', icon: <MonthIcon fontSize="small" />, color: 'primary' },
};

/** "5 min ago", "3 h ago", or a date: in the viewer's own time zone. */
export function when(iso: string): string {
  const t = new Date(iso).getTime(), mins = Math.round((Date.now() - t) / 60000);
  if (mins < 1) return 'just now';
  if (mins < 60) return `${mins} min ago`;
  if (mins < 24 * 60) return `${Math.round(mins / 60)} h ago`;
  return new Date(iso).toLocaleDateString('en-IN', { day: 'numeric', month: 'short', year: 'numeric' });
}
