import { defineConfig } from 'vite';
import preact from '@preact/preset-vite';

// The deployed Worker to talk to, e.g. STRONGER_API=https://stronger-cloud.<account>.workers.dev npm run dev

export default defineConfig({
  root: 'web',
  plugins: [preact()],
  build: { outDir: '../dist', emptyOutDir: true },
  // `npm run dev` serves the UI locally and talks to the deployed API.
  server: { proxy: { '/api': { target: process.env.STRONGER_API ?? 'http://localhost:8787', changeOrigin: true } } },
});
