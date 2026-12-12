import axios, { AxiosError, AxiosRequestConfig } from 'axios';
import type { ApiError, TokenResponse } from './types';

/**
 * Access token lives in memory only (not localStorage) to limit XSS exposure. The refresh token is
 * an HttpOnly cookie managed by the browser; on a 401 we transparently refresh once and retry.
 */
let accessToken: string | null = null;
let onSessionExpired: () => void = () => {};
let refreshInFlight: Promise<TokenResponse> | null = null;

export const api = axios.create({ baseURL: import.meta.env.VITE_API_BASE ?? '/api/v1', withCredentials: true });

export function setAccessToken(token: string | null) { accessToken = token; }
export function setSessionExpiredHandler(fn: () => void) { onSessionExpired = fn; }

export function refreshSession(): Promise<TokenResponse> {
  refreshInFlight ??= api.post<TokenResponse>('/auth/refresh').then((r) => { setAccessToken(r.data.accessToken); return r.data; })
    .finally(() => { refreshInFlight = null; });
  return refreshInFlight;
}

api.interceptors.request.use((config) => {
  if (accessToken) config.headers.Authorization = `Bearer ${accessToken}`;
  return config;
});

api.interceptors.response.use(undefined, async (error: AxiosError) => {
  const original = error.config as (AxiosRequestConfig & { _retried?: boolean }) | undefined;
  const isAuthCall = original?.url?.startsWith('/auth/');
  if (error.response?.status === 401 && original && !original._retried && !isAuthCall) {
    original._retried = true;
    try {
      await refreshSession();
      return api(original);
    } catch {
      setAccessToken(null);
      onSessionExpired();
    }
  }
  return Promise.reject(error);
});

export function errorMessage(err: unknown): string {
  const e = err as AxiosError<ApiError>;
  const data = e?.response?.data;
  if (data?.fieldErrors?.length) return `${data.message}: ${data.fieldErrors.map((f) => `${f.field} ${f.message}`).join('; ')}`;
  if (data?.message) return data.message;
  if (e?.response?.status === 403) return 'You do not have permission to do that.';
  if (e?.message === 'Network Error') return 'Cannot reach the server. Check that the backend is running.';
  return 'Something went wrong. Please try again.';
}

/** Downloads a file from an authenticated endpoint. */
export async function download(url: string, params: Record<string, unknown>, filename: string) {
  const res = await api.get(url, { params, responseType: 'blob', paramsSerializer: { indexes: null } });
  const href = URL.createObjectURL(res.data as Blob);
  const a = document.createElement('a');
  a.href = href;
  a.download = filename;
  a.click();
  URL.revokeObjectURL(href);
}
