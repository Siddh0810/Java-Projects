import { createContext, ReactNode, useCallback, useContext, useEffect, useMemo, useState } from 'react';
import { api, refreshSession, setAccessToken, setSessionExpiredHandler, TWO_FACTOR_REQUIRED_EVENT } from '../api/client';
import type { Household, TokenResponse, TwoFactorChallenge, UserView } from '../api/types';
import { broadcastLogout, onOtherTabLogout, recordActivity, setSignOutReason, type SignOutReason } from './session';

/** Used until the server says otherwise (it sends its own limits with every sign-in and renewal). */
const DEFAULT_IDLE_SECONDS = 30 * 60;

interface AuthState {
  user: UserView | null;
  loading: boolean;
  /** Administrator of their own family space. */
  isAdmin: boolean;
  /** Runs the installation (prices, invites, health); sees no family's finances through this role. */
  isPlatformAdmin: boolean;
  canWrite: boolean;
  household: Household | null;
  reloadHousehold: () => void;
  /** Seconds without activity before automatic sign-out. */
  idleSeconds: number;
  /** When this sign-in ends however active the user is (ms since epoch), if known. */
  sessionExpiresAt: number | null;
  /** Signs in; for two-step sign-in returns the challenge to answer with {@link verifyCode}. */
  login: (email: string, password: string) => Promise<{ challenge?: string }>;
  /** Second step: a 6-digit code from the authenticator app, or a recovery code. */
  verifyCode: (challenge: string, code: string) => Promise<void>;
  /** Signed in, but the family requires two-step sign-in and it is not set up yet. */
  needsTwoFactorSetup: boolean;
  /** Reloads the signed-in user (after changing two-step sign-in). */
  reloadUser: () => Promise<void>;
  /** Signs out here and in every other open tab; `reason` is shown on the sign-in page. */
  logout: (reason?: SignOutReason) => Promise<void>;
  /** Renews the session now (used while the user is active, and by "Stay signed in"). */
  renew: () => Promise<void>;
  setUser: (u: UserView) => void;
}

const Ctx = createContext<AuthState | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<UserView | null>(null);
  const [loading, setLoading] = useState(true);
  const [household, setHousehold] = useState<Household | null>(null);
  const [idleSeconds, setIdleSeconds] = useState(DEFAULT_IDLE_SECONDS);
  const [sessionExpiresAt, setSessionExpiresAt] = useState<number | null>(null);

  const accept = useCallback((t: TokenResponse) => {
    setAccessToken(t.accessToken);
    setUser(t.user);
    if (t.sessionIdleSeconds) setIdleSeconds(t.sessionIdleSeconds);
    setSessionExpiresAt(t.sessionExpiresAt ? Date.parse(t.sessionExpiresAt) : null);
  }, []);

  const reloadHousehold = useCallback(() => {
    api.get<Household>('/household').then((r) => setHousehold(r.data)).catch(() => setHousehold(null));
  }, []);
  useEffect(() => { if (user) reloadHousehold(); else setHousehold(null); }, [user?.id, reloadHousehold]);

  useEffect(() => {
    // The server refused to renew the session (idle too long, too old, or signed out elsewhere).
    setSessionExpiredHandler((code) => {
      setSignOutReason(code === 'SESSION_IDLE' ? 'idle' : code === 'SESSION_EXPIRED' ? 'expired' : null);
      setUser(null);
      broadcastLogout();
    });
    // Restore the session from the refresh cookie on page load.
    refreshSession().then(accept).catch(() => setUser(null)).finally(() => setLoading(false));
    // Another tab signed out: so does this one.
    return onOtherTabLogout(() => { setAccessToken(null); setUser(null); });
  }, [accept]);

  const login = useCallback(async (email: string, password: string) => {
    const { data } = await api.post<TokenResponse | TwoFactorChallenge>('/auth/login', { email, password });
    if ('challenge' in data) return { challenge: data.challenge };
    recordActivity();
    accept(data);
    return {};
  }, [accept]);

  const verifyCode = useCallback(async (challenge: string, code: string) => {
    const { data } = await api.post<TokenResponse>('/auth/login/verify', { challenge, code });
    recordActivity();
    accept(data);
  }, [accept]);

  const reloadUser = useCallback(async () => {
    try { setUser((await api.get<UserView>('/auth/me')).data); } catch { /* the session handler deals with sign-out */ }
  }, []);
  useEffect(() => {
    const onRequired = () => { void reloadUser(); };
    window.addEventListener(TWO_FACTOR_REQUIRED_EVENT, onRequired);
    return () => window.removeEventListener(TWO_FACTOR_REQUIRED_EVENT, onRequired);
  }, [reloadUser]);

  const logout = useCallback(async (reason?: SignOutReason) => {
    setSignOutReason(reason ?? null);
    try { await api.post('/auth/logout'); } catch { /* already signed out on the server */ } finally {
      setAccessToken(null);
      setUser(null);
      broadcastLogout();
      // The chart library keeps a hidden measuring element on the page with the last label it sized; clear it so
      // nothing from the family's screens stays in the page after signing out.
      document.getElementById('recharts_measurement_span')?.remove();
    }
  }, []);

  const renew = useCallback(async () => { accept(await refreshSession()); }, [accept]);

  const value = useMemo<AuthState>(() => {
    const isAdmin = !!user?.roles.includes('ADMIN');
    return { user, loading, isAdmin, isPlatformAdmin: !!user?.roles.includes('PLATFORM_ADMIN'),
      canWrite: isAdmin || !!user?.roles.includes('FAMILY_MEMBER'), household, reloadHousehold, idleSeconds, sessionExpiresAt,
      login, verifyCode, needsTwoFactorSetup: !!user?.twoFactorRequired && !user?.twoFactorEnabled, reloadUser, logout, renew, setUser };
  }, [user, loading, household, reloadHousehold, idleSeconds, sessionExpiresAt, login, verifyCode, reloadUser, logout, renew]);

  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}

export function useAuth() {
  const v = useContext(Ctx);
  if (!v) throw new Error('useAuth outside AuthProvider');
  return v;
}
