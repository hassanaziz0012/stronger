import { defineConfig } from 'vite';
import preact from '@preact/preset-vite';

export default defineConfig({
  root: 'web',
  plugins: [preact()],
  build: { outDir: '../dist', emptyOutDir: true },
  // `npm run dev` serves the UI locally and talks to the deployed API.
  server: { proxy: { '/api': { target: 'https://stronger-cloud.hassanaziz0012.workers.dev', changeOrigin: true } } },
});
