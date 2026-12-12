/**
 * What jsdom lacks but the app uses: matchMedia (MUI breakpoints, colour scheme), ResizeObserver (charts),
 * object URLs (downloads). matchMedia evaluates min/max-width queries against window.innerWidth, so tests
 * can render at phone, tablet or desktop width with {@link setViewport}.
 */
export function installBrowserShims() {
  const listeners = new Set<() => void>();
  window.matchMedia = (query: string) => {
    const evaluate = () => {
      const w = window.innerWidth;
      const min = /min-width:\s*([\d.]+)px/.exec(query);
      const max = /max-width:\s*([\d.]+)px/.exec(query);
      if (/prefers-color-scheme/.test(query)) return false;
      return (!min || w >= Number(min[1])) && (!max || w <= Number(max[1]));
    };
    const mql = {
      media: query,
      get matches() { return evaluate(); },
      onchange: null,
      addListener: (cb: () => void) => listeners.add(cb),
      removeListener: (cb: () => void) => listeners.delete(cb),
      addEventListener: (_: string, cb: () => void) => listeners.add(cb),
      removeEventListener: (_: string, cb: () => void) => listeners.delete(cb),
      dispatchEvent: () => true,
    };
    return mql as unknown as MediaQueryList;
  };
  (window as unknown as { __mqListeners: Set<() => void> }).__mqListeners = listeners;

  class RO {
    private cb: ResizeObserverCallback;
    constructor(cb: ResizeObserverCallback) { this.cb = cb; }
    observe(target: Element) {
      this.cb([{ target, contentRect: { width: 800, height: 300 } } as unknown as ResizeObserverEntry], this as unknown as ResizeObserver);
    }
    unobserve() {}
    disconnect() {}
  }
  window.ResizeObserver = RO as unknown as typeof ResizeObserver;
  URL.createObjectURL ??= () => 'blob:test';
  URL.revokeObjectURL ??= () => {};
  window.scrollTo = () => {};
}

export function setViewport(width: number) {
  Object.defineProperty(window, 'innerWidth', { configurable: true, writable: true, value: width });
  window.dispatchEvent(new Event('resize'));
}
