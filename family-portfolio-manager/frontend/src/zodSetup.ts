import { config } from 'zod';

/**
 * Our Content-Security-Policy forbids running code built from text ("eval"). zod 4 would otherwise probe for it on
 * first use to speed up validation, and every page load would log a CSP violation. jitless skips the probe; validation
 * behaves exactly the same. Imported first in main.tsx so it applies before any form schema runs.
 */
config({ jitless: true });
