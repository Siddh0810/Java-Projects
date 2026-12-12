import { AxiosError, type AxiosAdapter, type AxiosResponse, type InternalAxiosRequestConfig } from 'axios';
import { api } from '../api/client';

export interface Recorded { method: string; path: string; params: Record<string, unknown>; body: unknown; auth?: string; headers: Record<string, string> }
type Reply = { status?: number; body?: unknown };
type Handler = (req: Recorded & { pathParams: Record<string, string> }) => Reply | unknown;

/**
 * An in-memory backend behind the real axios client: interceptors, token refresh and error handling all
 * run as in the browser. Routes are "METHOD /path/:param"; the reply is the body (status 200), or
 * {status, body}. Unknown routes answer 404, and every request is recorded for assertions.
 */
export class FakeServer {
  readonly requests: Recorded[] = [];
  private routes: { method: string; pattern: RegExp; keys: string[]; handler: Handler }[] = [];

  on(route: string, handler: Handler | unknown) {
    const [method, path] = route.split(' ');
    const keys: string[] = [];
    const pattern = new RegExp('^' + path.replace(/:(\w+)/g, (_, k) => { keys.push(k); return '([^/]+)'; }) + '$');
    this.routes.unshift({ method, pattern, keys, handler: typeof handler === 'function' ? handler as Handler : () => handler });
    return this;
  }

  /** Like {@link on}, but any route the test registers (before or after) takes precedence. */
  fallback(route: string, handler: Handler | unknown) {
    this.on(route, handler);
    this.routes.push(this.routes.shift()!);
    return this;
  }

  calls(method: string, path: string) {
    return this.requests.filter((r) => r.method === method && r.path === path);
  }

  install() {
    const adapter: AxiosAdapter = async (config: InternalAxiosRequestConfig) => {
      const url = new URL((config.url ?? '').replace(/^\/api\/v1/, ''), 'http://test');
      const params: Record<string, unknown> = { ...Object.fromEntries(url.searchParams), ...(config.params ?? {}) };
      let body: unknown = config.data;
      if (typeof body === 'string') { try { body = JSON.parse(body); } catch { /* keep text */ } }
      const headers: Record<string, string> = {};
      Object.entries(config.headers?.toJSON?.() ?? config.headers ?? {}).forEach(([k, v]) => { if (v != null) headers[k.toLowerCase()] = String(v); });
      const req: Recorded = { method: (config.method ?? 'get').toUpperCase(), path: url.pathname, params, body, auth: headers.authorization, headers };
      this.requests.push(req);
      for (const r of this.routes) {
        const m = r.method === req.method ? r.pattern.exec(req.path) : null;
        if (!m) continue;
        const pathParams = Object.fromEntries(r.keys.map((k, i) => [k, m[i + 1]]));
        const out = r.handler({ ...req, pathParams });
        const reply: Reply = out && typeof out === 'object' && 'status' in (out as object) && 'body' in (out as object) ? out as Reply : { status: 200, body: out };
        return respond(config, reply.status ?? 200, reply.body);
      }
      return respond(config, 404, { status: 404, code: 'NOT_FOUND', message: `No fake route for ${req.method} ${req.path}` });
    };
    api.defaults.adapter = adapter;
    return this;
  }
}

function respond(config: InternalAxiosRequestConfig, status: number, data: unknown): Promise<AxiosResponse> {
  const response: AxiosResponse = { data, status, statusText: String(status), headers: {}, config, request: {} };
  if (status >= 400) {
    return Promise.reject(new AxiosError(`Request failed with status code ${status}`, status >= 500 ? 'ERR_BAD_RESPONSE' : 'ERR_BAD_REQUEST', config, {}, response));
  }
  return Promise.resolve(response);
}
