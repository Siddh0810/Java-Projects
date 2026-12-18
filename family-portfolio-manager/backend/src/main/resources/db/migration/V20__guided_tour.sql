-- V20 - Remembers that a person has finished (or skipped) the first-time guided tour, so it shows once on any device.
ALTER TABLE users ADD COLUMN tour_completed_at TIMESTAMPTZ;
-- People who were already using the app before the tour existed do not need it pushed at them.
UPDATE users SET tour_completed_at = now();
