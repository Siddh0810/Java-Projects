import { MenuItem, TextField } from '@mui/material';

/** Indian financial year picker (e.g. "FY 2025-26"); years with data first, the current year always available. */
export function YearPicker({ years, value, onChange }: { years: string[]; value: string; onChange: (fy: string) => void }) {
  const now = new Date();
  const start = now.getMonth() >= 3 ? now.getFullYear() : now.getFullYear() - 1;
  const current = `FY ${start}-${String((start + 1) % 100).padStart(2, '0')}`;
  const all = Array.from(new Set([value, current, ...years])).filter(Boolean).sort().reverse();
  return (
    <TextField select size="small" label="Financial year" value={value} onChange={(e) => onChange(e.target.value)} sx={{ minWidth: 150 }}>
      {all.map((y) => <MenuItem key={y} value={y}>{y}</MenuItem>)}
    </TextField>
  );
}
