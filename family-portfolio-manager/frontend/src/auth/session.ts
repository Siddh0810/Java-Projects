/**
 * Activity and sign-out shared by every open tab of the app, so working in one tab keeps the others signed in and
 * signing out (or being signed out) in one tab signs out all of them. Uses localStorage only for two timestamps.
 */
const ACTIVITY_KEY = 'fw-last-activity';
const LOGOUT_KEY = 'fw-logout';
let lastLocal = Date.now();
let lastWrite = 0;
let pendingReason: SignOutReason | null = null;

export type SignOutReason = 'idle' | 'expired';

export function recordActivity(now = Date.now(), force = false) {
  lastLocal = now;
  if (!force && now - lastWrite < 5000) return;   // at most one write every 5 s unless it must reach other tabs now
  lastWrite = now;
  try { localStorage.setItem(ACTIVITY_KEY, String(now)); } catch { /* storage unavailable: this tab only */ }
}

/** The latest activity in any tab. */
export function lastActivity(): number {
  let shared = 0;
  try { shared = Number(localStorage.getItem(ACTIVITY_KEY)) || 0; } catch { /* ignore */ }
  return Math.max(lastLocal, shared);
}

export function broadcastLogout() {
  try { localStorage.setItem(LOGOUT_KEY, String(Date.now())); } catch { /* ignore */ }
}

/** Calls `fn` when another tab signs out. Returns the unsubscribe function. */
export function onOtherTabLogout(fn: () => void): () => void {
  const listener = (e: StorageEvent) => { if (e.key === LOGOUT_KEY && e.newValue) fn(); };
  window.addEventListener('storage', listener);
  return () => window.removeEventListener('storage', listener);
}

/** Why the last sign-out happened without the user asking, shown once on the sign-in page. */
export function setSignOutReason(r: SignOutReason | null) { pendingReason = r; }
/** Reads the reason without clearing it: React may run a component's setup twice (StrictMode), so reading must be repeatable. */
export function peekSignOutReason(): SignOutReason | null { return pendingReason; }
export function clearSignOutReason() { pendingReason = null; }

/** For tests: start from a clean slate. */
export function resetSessionState(now = Date.now()) {
  lastLocal = now; lastWrite = 0; pendingReason = null;
  try { localStorage.removeItem(ACTIVITY_KEY); localStorage.removeItem(LOGOUT_KEY); } catch { /* ignore */ }
}
