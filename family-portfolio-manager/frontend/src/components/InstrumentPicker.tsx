import { Autocomplete, TextField } from '@mui/material';
import { useEffect, useState } from 'react';
import { api } from '../api/client';
import type { Instrument, Page } from '../api/types';

export function InstrumentPicker({ value, onChange, label = 'Investment', error, helperText, disabled }: {
  value: Instrument | null; onChange: (i: Instrument | null) => void; label?: string; error?: boolean; helperText?: string; disabled?: boolean;
}) {
  const [input, setInput] = useState('');
  const [options, setOptions] = useState<Instrument[]>([]);
  useEffect(() => {
    const t = setTimeout(() => {
      api.get<Page<Instrument>>('/instruments', { params: { q: input || undefined, size: 20 } })
        .then((r) => setOptions(r.data.content)).catch(() => setOptions([]));
    }, 250);
    return () => clearTimeout(t);
  }, [input]);
  return (
    <Autocomplete
      options={value && !options.some((o) => o.id === value.id) ? [value, ...options] : options}
      value={value}
      disabled={disabled}
      onChange={(_, v) => onChange(v)}
      onInputChange={(_, v) => setInput(v)}
      filterOptions={(x) => x}
      isOptionEqualToValue={(a, b) => a.id === b.id}
      getOptionLabel={(i) => `${i.name}${i.symbol ? ` (${i.symbol}${i.exchange ? ':' + i.exchange : ''})` : i.schemeCode ? ` [${i.schemeCode}]` : ''}`}
      renderInput={(p) => <TextField {...p} label={label} error={error} helperText={helperText ?? 'Search by name, symbol or scheme code'} />}
    />
  );
}
