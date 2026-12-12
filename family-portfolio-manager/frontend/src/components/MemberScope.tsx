import { Checkbox, FormControl, InputLabel, ListItemText, MenuItem, Select } from '@mui/material';
import type { FamilyMember } from '../api/types';

/** Entire family (empty selection), one member, or any custom set of members. */
export function MemberScope({ members, value, onChange }: { members: FamilyMember[]; value: number[]; onChange: (ids: number[]) => void }) {
  return (
    <FormControl size="small" sx={{ minWidth: 220 }}>
      {/* shrink: with displayEmpty the empty selection still shows "Entire family", so the label must not sit on top of it */}
      <InputLabel id="scope-label" shrink>View</InputLabel>
      <Select labelId="scope-label" multiple label="View" value={value} notched
              onChange={(e) => onChange((e.target.value as number[]).filter((v) => typeof v === 'number'))}
              renderValue={(sel) => sel.length === 0 ? 'Entire family'
                : sel.map((id) => members.find((m) => m.id === id)?.fullName ?? id).join(', ')}
              displayEmpty>
        {members.map((m) => (
          <MenuItem key={m.id} value={m.id}>
            <Checkbox checked={value.includes(m.id)} size="small" />
            <ListItemText primary={m.fullName} secondary={m.relationship.toLowerCase()} />
          </MenuItem>
        ))}
      </Select>
    </FormControl>
  );
}
