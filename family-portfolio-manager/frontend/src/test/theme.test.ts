import { describe, expect, it } from 'vitest';
import { buildTheme } from '../theme';

describe('theme', () => {
  // Browser extensions (e.g. a grammar checker's button inside a text field) can add a few pixels of width;
  // dialogs must never show a horizontal scrollbar because of that (defect: "Add family member" popup).
  it.each(['light', 'dark'] as const)('dialogs never scroll sideways (%s)', (mode) => {
    const c = buildTheme(mode).components!;
    expect((c.MuiDialog!.styleOverrides!.paper as Record<string, unknown>).overflowX).toBe('hidden');
    expect((c.MuiDialogContent!.styleOverrides!.root as Record<string, unknown>).overflowX).toBe('hidden');
  });

  it.each(['light', 'dark'] as const)('card actions wrap instead of running off narrow screens (%s)', (mode) => {
    expect((buildTheme(mode).components!.MuiCardHeader!.styleOverrides!.root as Record<string, unknown>).flexWrap).toBe('wrap');
  });
});
