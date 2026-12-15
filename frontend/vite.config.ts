import { defineConfig, type ProxyOptions } from 'vite';
import type { ClientRequest, IncomingMessage } from 'node:http';
import react from '@vitejs/plugin-react';
import tailwind from '@tailwindcss/vite';

const proxy: Record<string, ProxyOptions> = {
  '/api': {
    target: process.env.FLOWFORGE_API_TARGET ?? 'http://127.0.0.1:8080',
    configure: (server) => {
      server.on('proxyReq', (outgoing: ClientRequest, incoming: IncomingMessage) => {
        // Preserve cross-origin requests for the backend's CORS checks. A
        // same-origin browser write already terminated at this local proxy.
        if (incoming.headers.host && incoming.headers.origin === `http://${incoming.headers.host}`) {
          outgoing.removeHeader('origin');
        }
      });
    },
  },
};
export default defineConfig({
  plugins: [react(), tailwind()],
  server: { host: '127.0.0.1', proxy },
  preview: { host: '127.0.0.1', proxy },
});
