import { Button, Dialog, DialogActions, DialogContent, DialogContentText, DialogTitle } from '@mui/material';
import { useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { accessTokenAgeMs } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { lastActivity, recordActivity } from '../auth/session';

/** The warning appears this long before the automatic sign-out. */
export const WARNING_MS = 2 * 60 * 1000;
/** While the user is active, renew the session once the access token is this old, so the server sees the activity. */
const KEEPALIVE_AFTER_MS = 10 * 60 * 1000;
const ACTIVE_WITHIN_MS = 60 * 1000;
const EVENTS = ['mousedown', 'mousemove', 'keydown', 'wheel', 'scroll', 'touchstart'] as const;

/**
 * Signs the user out after the server's inactivity limit (default 30 minutes) and when the sign-in reaches its maximum
 * age, with a warning two minutes before an inactivity sign-out. Activity in any open tab counts. The server enforces
 * the same limits on its own, so this is the friendly half of the rule, not the only one.
 */
export function SessionGuard() {
  const { user, idleSeconds, sessionExpiresAt, logout, renew } = useAuth();
  const navigate = useNavigate();
  const [secondsLeft, setSecondsLeft] = useState<number | null>(null);
  const renewing = useRef(false);
  const signingOut = useRef(false);

  useEffect(() => {
    if (!user) return;
    signingOut.current = false;
    recordActivity();
    // The check runs every second; sign out once, not on every tick while the request is on its way.
    const signOut = (reason: 'idle' | 'expired') => {
      if (signingOut.current) return;
      signingOut.current = true;
      setSecondsLeft(null);
      logout(reason).then(() => navigate('/login', { replace: true }));
    };
    const onActivity = () => recordActivity();
    EVENTS.forEach((e) => window.addEventListener(e, onActivity, { passive: true }));

    const check = () => {
      const now = Date.now();
      const idleMs = now - lastActivity();
      const limitMs = idleSeconds * 1000;
      if (signingOut.current) return;
      if (sessionExpiresAt !== null && now >= sessionExpiresAt) { signOut('expired'); return; }
      if (idleMs >= limitMs) { signOut('idle'); return; }
      setSecondsLeft(idleMs >= limitMs - WARNING_MS ? Math.ceil((limitMs - idleMs) / 1000) : null);
      if (idleMs < ACTIVE_WITHIN_MS && accessTokenAgeMs() > KEEPALIVE_AFTER_MS && !renewing.current) {
        renewing.current = true;
        renew().catch(() => { /* the server's refusal signs the user out via the client handler */ })
          .finally(() => { renewing.current = false; });
      }
    };
    const timer = window.setInterval(check, 1000);
    const onVisible = () => { if (document.visibilityState === 'visible') check(); };
    document.addEventListener('visibilitychange', onVisible);
    return () => {
      window.clearInterval(timer);
      document.removeEventListener('visibilitychange', onVisible);
      EVENTS.forEach((e) => window.removeEventListener(e, onActivity));
    };
  }, [user, idleSeconds, sessionExpiresAt, logout, renew, navigate]);

  if (!user || secondsLeft === null) return null;
  const mm = Math.floor(secondsLeft / 60), ss = String(secondsLeft % 60).padStart(2, '0');
  return (
    <Dialog open aria-labelledby="idle-title">
      <DialogTitle id="idle-title">Still there?</DialogTitle>
      <DialogContent>
        <DialogContentText>
          For your security you will be signed out in <strong>{mm}:{ss}</strong> because the app has not been used for a while.
        </DialogContentText>
      </DialogContent>
      <DialogActions>
        <Button onClick={() => { logout().then(() => navigate('/login', { replace: true })); }}>Sign out now</Button>
        <Button variant="contained" autoFocus onClick={() => { recordActivity(Date.now(), true); setSecondsLeft(null); renew().catch(() => undefined); }}>
          Stay signed in
        </Button>
      </DialogActions>
    </Dialog>
  );
}
