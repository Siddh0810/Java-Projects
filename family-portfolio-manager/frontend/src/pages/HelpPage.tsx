import { Alert, Box, Button, Card, CardActionArea, CardContent, List, ListItemButton, ListItemText, Stack, Typography } from '@mui/material';
import PlayIcon from '@mui/icons-material/PlayCircleOutline';
import TourIcon from '@mui/icons-material/AssistantDirectionOutlined';
import { useMemo, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import guide from '../help/guide.json';
import { useAuth } from '../auth/AuthContext';
import { PageHeader } from '../components/PageHeader';
import { TOUR_STEPS, useTour } from '../components/Tour';

interface Chapter { id: string; title: string; seconds: number; route: string | null; caption: string[] }
const CHAPTERS = guide.chapters as Chapter[];

function clock(s: number) { return `${Math.floor(s / 60)}:${String(Math.floor(s % 60)).padStart(2, '0')}`; }

/** How the parts of the app feed each other, left to right. */
const FLOW: { label: string; to: string; note: string }[][] = [
  [{ label: 'Family members', to: '/family', note: 'who' }, { label: 'Accounts', to: '/accounts', note: 'where' }],
  [{ label: 'Transactions', to: '/transactions', note: 'typed or imported' }, { label: 'Import', to: '/imports', note: 'reports, CAS' }],
  [{ label: 'Holdings', to: '/holdings/all', note: 'what you own' }, { label: 'SIPs', to: '/sips', note: 'regular buying' }],
  [{ label: 'Analytics', to: '/analytics', note: 'returns' }, { label: 'Insights', to: '/insights', note: 'mix, tax, goals' }, { label: 'Planners', to: '/planners', note: 'what if' },
    { label: 'Net worth', to: '/net-worth', note: 'everything' }, { label: 'Reports', to: '/reports', note: 'tax time' }],
];

/** The guide video with chapters, how the parts fit together, and the tour. */
export default function HelpPage() {
  const tour = useTour();
  const { isAdmin } = useAuth();
  const navigate = useNavigate();
  const video = useRef<HTMLVideoElement>(null);
  const [missing, setMissing] = useState(false);
  const [now, setNow] = useState(0);
  const starts = useMemo(() => {
    let t = 0;
    return CHAPTERS.map((c) => { const s = t; t += c.seconds; return s; });
  }, []);
  const total = starts[starts.length - 1] + CHAPTERS[CHAPTERS.length - 1].seconds;
  const current = starts.reduce((acc, s, i) => (now >= s ? i : acc), 0);
  const jump = (i: number) => {
    const v = video.current;
    if (!v) return;
    v.currentTime = starts[i] + 0.05;
    void v.play().catch(() => { /* the user can press play */ });
  };

  return (
    <>
      <PageHeader title="Help" subtitle="A short video of every part of the app, how they fit together, and the guided tour."
                  actions={<Button variant="contained" startIcon={<TourIcon />} onClick={() => tour.start()}>Take the tour</Button>} />
      <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr', md: '2fr 1fr' }, mb: 2 }}>
        <Card>
          {missing ? (
            <CardContent><Alert severity="info">The guide video is not included in this installation. The tour and the notes below cover the same ground.</Alert></CardContent>
          ) : (
            <Box component="video" ref={video} controls preload="metadata" src={guide.video} aria-label={`${guide.title} (${clock(total)})`}
                 onError={() => setMissing(true)} onTimeUpdate={(e) => setNow((e.target as HTMLVideoElement).currentTime)}
                 sx={{ width: '100%', display: 'block', bgcolor: 'black', aspectRatio: '16 / 9' }} />
          )}
          <CardContent>
            <Typography variant="subtitle1" component="h2">{guide.title}</Typography>
            <Typography variant="body2" color="text.secondary">{clock(total)} · captions are part of the picture, no sound needed.</Typography>
          </CardContent>
        </Card>
        <Card>
          <CardContent sx={{ pb: 0 }}><Typography variant="subtitle1" component="h2">Chapters</Typography></CardContent>
          <List dense aria-label="Chapters">
            {CHAPTERS.map((c, i) => (
              <ListItemButton key={c.id} selected={!missing && i === current} onClick={() => jump(i)} disabled={missing}>
                <PlayIcon fontSize="small" sx={{ mr: 1, color: 'text.secondary' }} />
                <ListItemText primary={c.title} secondary={clock(starts[i])} />
              </ListItemButton>
            ))}
          </List>
        </Card>
      </Box>

      <Card sx={{ mb: 2 }}><CardContent>
        <Typography variant="h6" component="h2" gutterBottom>How it all fits together</Typography>
        <Stack direction={{ xs: 'column', md: 'row' }} spacing={1} alignItems="stretch" aria-label="How the parts connect">
          {FLOW.map((col, i) => (
            <Stack key={i} direction={{ xs: 'row', md: 'column' }} spacing={1} sx={{ flex: 1, flexWrap: 'wrap', position: 'relative' }}>
              {col.map((n) => (
                <Card key={n.to} variant="outlined" sx={{ flex: 1, minWidth: 120 }}>
                  <CardActionArea onClick={() => navigate(n.to)} sx={{ p: 1.25 }}>
                    <Typography fontWeight={600}>{n.label}</Typography>
                    <Typography variant="caption" color="text.secondary">{n.note}</Typography>
                  </CardActionArea>
                </Card>
              ))}
              {i < FLOW.length - 1 && <Typography aria-hidden sx={{ display: { xs: 'none', md: 'block' }, position: 'absolute', right: -10, top: '45%', color: 'text.secondary' }}>→</Typography>}
            </Stack>
          ))}
        </Stack>
        <Typography variant="body2" color="text.secondary" sx={{ mt: 2 }}>
          Members own accounts; transactions in those accounts (typed or imported) make the holdings; everything on the right is worked out from them.
          Nothing is ever traded for you: the app only records and explains.
        </Typography>
      </CardContent></Card>

      <Typography variant="h6" component="h2" sx={{ mb: 1 }}>Every part in a sentence</Typography>
      <Box sx={{ display: 'grid', gap: 1.5, gridTemplateColumns: { xs: '1fr', sm: '1fr 1fr', lg: '1fr 1fr 1fr' } }}>
        {TOUR_STEPS.filter((s) => s.target && (!s.adminOnly || isAdmin)).map((s) => (
          <Card key={s.target} variant="outlined">
            <CardActionArea onClick={() => navigate(s.target!)} sx={{ height: '100%', p: 1.5 }}>
              <Typography fontWeight={600}>{s.title}</Typography>
              <Typography variant="body2" color="text.secondary">{s.body}</Typography>
            </CardActionArea>
          </Card>
        ))}
      </Box>
    </>
  );
}
