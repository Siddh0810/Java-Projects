/// <reference types="vitest" />
import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    // Same-origin proxy in development so the HttpOnly refresh cookie works without CORS issues.
    proxy: { '/api': { target: process.env.VITE_API_PROXY ?? 'http://localhost:8080', changeOrigin: true } },
  },
  // Whole-app flow tests render the full UI; under parallel load a few take over the 5 s default.
  test: { environment: 'jsdom', globals: true, setupFiles: ['./src/setupTests.ts'], testTimeout: 15000 },
});
