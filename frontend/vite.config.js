import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// In dev, the console talks to the gateway through this proxy (same origin, so the
// x-prism-* headers are readable and SSE streams are not buffered).
const target = process.env.PRISM_GATEWAY_URL || 'http://localhost:8080';

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      '/v1': { target, changeOrigin: true },
      '/admin': { target, changeOrigin: true },
      '/health': { target, changeOrigin: true },
    },
  },
});
