import { Box, Button, MobileStepper, Paper, Portal, Stack, Typography } from '@mui/material';
import { createContext, ReactNode, useCallback, useContext, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { api, currentAccessToken } from '../api/client';
import type { UserView } from '../api/types';
import { useAuth } from '../auth/AuthContext';

/** One stop of the tour: a menu item to point at (by its link), or none for a centred card. */
export interface TourStep { target?: string; title: string; body: string; adminOnly?: boolean }

/** Short, plain explanations of each part of the app, in the order a new family usually uses them. */
export const TOUR_STEPS: TourStep[] = [
  { title: 'Welcome to Family Wealth', body: 'A one-minute tour of the main parts of the app. You can skip it at any time and take it again from Help.' },
  { target: '/', title: 'Dashboard', body: "Your family's total value, today's change, and anything that needs your attention." },
  { target: '/family', title: 'Family Members', body: 'Start here: add each person. Accounts, investments and who-can-see-what all belong to a member.' },
  { target: '/accounts', title: 'Accounts', body: 'Demat accounts, mutual fund folios and bank accounts, each owned by one or more members.' },
  { target: '/imports', title: 'Import', body: 'Bring in broker reports, Zerodha trade books or your mutual fund CAS instead of typing transactions.' },
  { target: '/transactions', title: 'Transactions', body: 'The ledger: every buy, sell, SIP and dividend. Holdings and gains are worked out from it, never typed in.' },
  { target: '/holdings/all', title: 'Holdings', body: 'What you own today at the latest prices, with gains. Shares and funds also have their own pages.' },
  { target: '/sips', title: 'SIP Manager', body: 'Your SIPs, upcoming instalments, and any that were missed.' },
  { target: '/lumpsum', title: 'Lumpsum Check', body: 'Follow index funds and be told at noon when the market is down enough for your own top-up rule.' },
  { target: '/analytics', title: 'Analytics', body: 'Your real return on money invested (XIRR), next to the market.' },
  { target: '/insights', title: 'Insights', body: 'Look inside your funds, use the tax-free allowance, check your asset mix, fund costs, goals and risk.' },
  { target: '/planners', title: 'Planners', body: 'What if markets fall, should you prepay a loan, and will you have enough to retire, on your own figures.' },
  { target: '/net-worth', title: 'Net Worth', body: 'Deposits, PPF, gold, property and loans, alongside your investments.' },
  { target: '/reports', title: 'Reports', body: 'Capital gains and statements for tax time, as CSV or for your CA.' },
  { target: '/documents', title: 'Documents', body: 'Keep statements and papers in one place. Files are stored encrypted.' },
  { target: '/notifications', title: 'Notifications', body: 'Alerts, SIP reminders and the monthly family summary. Choose what you get, in the app or by email.' },
  { target: '/admin/users', title: 'Users & Access', body: 'Invite family members to sign in and choose what each person can see or change.', adminOnly: true },
  { target: '/emergency', title: 'Emergency file', body: 'Nominees, people to contact and where things are, for a hard day.', adminOnly: true },
  { target: '/settings', title: 'Settings', body: 'Your profile, password and two-step sign-in, and your family data.' },
  { title: "You're ready", body: 'Watch the short guide video under Help any time, and take this tour again from there or from the account menu.' },
];

interface TourApi { start: () => void; running: boolean }

const doneKey = (userId: number) => `fw-tour-done-${userId}`;
function locallyDone(userId: number) { try { return localStorage.getItem(doneKey(userId)) === '1'; } catch { return false; } }
function rememberLocally(userId: number) { try { localStorage.setItem(doneKey(userId), '1'); } catch { /* private mode: the server copy still counts */ } }

/** Tells the server, even if the page is being left right now (keepalive); the local note covers the gap until it lands. */
function saveDone(): Promise<UserView | null> {
  const token = currentAccessToken();
  if (!token) return Promise.resolve(null);
  return fetch(`${api.defaults.baseURL ?? '/api/v1'}/auth/me/tour`, {
    method: 'PUT', keepalive: true, credentials: 'include',
    headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` }, body: JSON.stringify({ completed: true }),
  }).then((r) => (r.ok ? r.json() as Promise<UserView> : null)).catch(() => null);
}
const Ctx = createContext<TourApi>({ start: () => {}, running: false });
export const useTour = () => useContext(Ctx);

/** Shows the tour once to each new person (remembered on the server), and on request from Help or the account menu. */
export function TourProvider({ children }: { children: ReactNode }) {
  const { user, isAdmin, setUser, needsTwoFactorSetup } = useAuth();
  const [index, setIndex] = useState<number | null>(null);
  const steps = useMemo(() => TOUR_STEPS.filter((s) => !s.adminOnly || isAdmin), [isAdmin]);
  const started = useRef(false);

  useEffect(() => {
    if (!user) { started.current = false; return; }
    // Only when the server says so: a missing flag (older server) never pops the tour up.
    if (user.tourCompleted !== false || needsTwoFactorSetup || started.current) return;
    started.current = true;
    if (locallyDone(user.id)) { void saveDone(); return; }   // finished here before, but the server never heard: tell it now, quietly
    setIndex(0);
  }, [user, needsTwoFactorSetup]);

  const finish = useCallback(async () => {
    setIndex(null);
    if (user) rememberLocally(user.id);
    const updated = await saveDone();
    if (updated) setUser(updated);
  }, [setUser, user]);

  const value = useMemo<TourApi>(() => ({ start: () => setIndex(0), running: index !== null }), [index]);
  return (
    <Ctx.Provider value={value}>
      {children}
      {index !== null && user && <TourOverlay steps={steps} index={index} onIndex={setIndex} onDone={finish} />}
    </Ctx.Provider>
  );
}

function findTarget(target?: string): HTMLElement | null {
  if (!target) return null;
  const el = document.querySelector<HTMLElement>(`[data-tour="${CSS.escape(target)}"]`);
  if (!el) return null;
  const r = el.getBoundingClientRect();
  return r.width > 0 && r.height > 0 ? el : null;          // hidden (e.g. the closed menu on a phone): use a centred card
}

function TourOverlay({ steps, index, onIndex, onDone }: { steps: TourStep[]; index: number; onIndex: (i: number) => void; onDone: () => void }) {
  const step = steps[index];
  const last = index === steps.length - 1;
  const [rect, setRect] = useState<DOMRect | null>(null);
  const nextRef = useRef<HTMLButtonElement>(null);
  const navigate = useNavigate();

  useLayoutEffect(() => {
    const el = findTarget(step.target);
    // Centre the item in its (scrolling) menu, so neither it nor its highlight sits on the edge of the screen.
    if (el) { el.scrollIntoView({ block: 'center' }); setRect(el.getBoundingClientRect()); } else setRect(null);
    nextRef.current?.focus();
    const onResize = () => { const e = findTarget(step.target); setRect(e ? e.getBoundingClientRect() : null); };
    window.addEventListener('resize', onResize);
    return () => window.removeEventListener('resize', onResize);
  }, [step]);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') { e.preventDefault(); onDone(); }
      else if (e.key === 'ArrowRight' && !last) onIndex(index + 1);
      else if (e.key === 'ArrowLeft' && index > 0) onIndex(index - 1);
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [index, last, onDone, onIndex]);

  const pad = 6;
  const cardWidth = 340;
  const cardStyle = rect
    ? { position: 'fixed' as const, top: Math.min(Math.max(8, rect.top - 8), window.innerHeight - 260), left: Math.min(rect.right + 16, window.innerWidth - cardWidth - 8) }
    : { position: 'fixed' as const, top: '50%', left: '50%', transform: 'translate(-50%, -50%)' };

  return (
    <Portal>
      <Box sx={{ position: 'fixed', inset: 0, zIndex: 2000 }} onClick={(e) => e.stopPropagation()}>
        {rect ? (
          <Box aria-hidden sx={{ position: 'fixed', top: rect.top - pad, left: rect.left - pad, width: rect.width + pad * 2, height: rect.height + pad * 2,
            borderRadius: 2, boxShadow: '0 0 0 9999px rgba(0,0,0,0.55)', outline: '2px solid', outlineColor: 'primary.main', transition: 'all 200ms ease', pointerEvents: 'none' }} />
        ) : <Box aria-hidden sx={{ position: 'fixed', inset: 0, bgcolor: 'rgba(0,0,0,0.55)' }} />}
        <Paper role="dialog" aria-modal="true" aria-labelledby="tour-title" aria-describedby="tour-body" elevation={8}
               sx={{ ...cardStyle, width: { xs: 'calc(100vw - 32px)', sm: cardWidth }, maxWidth: cardWidth, p: 2.5, borderRadius: 2 }}>
          <Typography id="tour-title" variant="h6" component="h2" gutterBottom>{step.title}</Typography>
          <Typography id="tour-body" variant="body2" color="text.secondary">{step.body}</Typography>
          <MobileStepper variant="text" steps={steps.length} activeStep={index} position="static" sx={{ px: 0, mt: 2, bgcolor: 'transparent' }}
                         aria-label={`Step ${index + 1} of ${steps.length}`}
                         backButton={<Button size="small" onClick={() => onIndex(index - 1)} disabled={index === 0}>Back</Button>}
                         nextButton={last
                           ? <Button size="small" variant="contained" ref={nextRef} onClick={() => { onDone(); navigate('/help'); }}>Open Help</Button>
                           : <Button size="small" variant="contained" ref={nextRef} onClick={() => onIndex(index + 1)}>Next</Button>} />
          <Stack direction="row" justifyContent="space-between" sx={{ mt: 1 }}>
            <Button size="small" color="inherit" onClick={onDone}>{last ? 'Close' : 'Skip tour'}</Button>
            <Typography variant="caption" color="text.secondary" sx={{ alignSelf: 'center' }}>Esc to skip · ← → to move</Typography>
          </Stack>
        </Paper>
      </Box>
    </Portal>
  );
}
