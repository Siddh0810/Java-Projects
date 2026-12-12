import { createTheme, PaletteMode } from '@mui/material';

export const buildTheme = (mode: PaletteMode) =>
  createTheme({
    palette: {
      mode,
      primary: { main: mode === 'light' ? '#0f766e' : '#2dd4bf' },
      secondary: { main: mode === 'light' ? '#4338ca' : '#a5b4fc' },
      success: { main: mode === 'light' ? '#15803d' : '#4ade80' },
      error: { main: mode === 'light' ? '#b91c1c' : '#f87171' },
      background: mode === 'light' ? { default: '#f6f7f9', paper: '#ffffff' } : { default: '#0b1120', paper: '#111827' },
    },
    shape: { borderRadius: 10 },
    typography: {
      fontFamily: '"Inter", "Segoe UI", system-ui, -apple-system, sans-serif',
      h4: { fontWeight: 700, letterSpacing: '-0.02em' },
      h5: { fontWeight: 700 },
      h6: { fontWeight: 600 },
    },
    components: {
      MuiCard: { defaultProps: { variant: 'outlined' } },
      // On narrow screens a card's actions (filters, buttons) wrap below its title instead of running off the edge.
      MuiCardHeader: {
        styleOverrides: {
          root: { flexWrap: 'wrap', rowGap: 8 },
          action: { margin: 0, maxWidth: '100%', '& > .MuiStack-root': { flexWrap: 'wrap', rowGap: 8 } },
        },
      },
      MuiButton: { defaultProps: { disableElevation: true }, styleOverrides: { root: { textTransform: 'none', fontWeight: 600 } } },
      MuiTableCell: { styleOverrides: { head: { fontWeight: 600, whiteSpace: 'nowrap' } } },
    },
  });
