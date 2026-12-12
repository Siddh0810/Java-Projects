import { render } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import type { UserView } from '../api/types';
import { setAccessToken } from '../api/client';
import App from '../App';
import { AuthProvider } from '../auth/AuthContext';
import { FakeServer } from './server';

/**
 * Renders the whole app (router, auth, theme, layout, page) at a path, signed in as {@code user}
 * (or signed out), against a fake backend that the test fills with routes first.
 */
export function renderApp(path: string, opts: { user?: UserView | null; server?: FakeServer } = {}) {
  const server = opts.server ?? new FakeServer();
  const user = opts.user === undefined ? null : opts.user;
  server.fallback('POST /auth/refresh', user
    ? { accessToken: `token-${user.id}`, tokenType: 'Bearer', expiresIn: 900, user }
    : { status: 401, body: { status: 401, code: 'INVALID_REFRESH', message: 'Session expired' } });
  server.fallback('GET /notifications', { unread: 0, items: [] });
  server.install();
  setAccessToken(null);
  try { localStorage.clear(); } catch { /* ignore */ }
  const u = userEvent.setup();
  const view = render(
    <MemoryRouter initialEntries={[path]}>
      <AuthProvider><App /></AuthProvider>
    </MemoryRouter>,
  );
  return { ...view, server, user: u };
}
