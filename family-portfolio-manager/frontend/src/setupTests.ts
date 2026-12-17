import './zodSetup';
import '@testing-library/jest-dom';
import { cleanup } from '@testing-library/react';
import { afterEach } from 'vitest';
import { installBrowserShims } from './test/browser';

installBrowserShims();
afterEach(() => cleanup());

// Whole-app tests render twice under StrictMode; give screen lookups more time than the 1 s default when the suite runs in parallel.
import { configure } from '@testing-library/react';
configure({ asyncUtilTimeout: 5000 });
