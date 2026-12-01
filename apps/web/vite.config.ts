import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    strictPort: true,
    proxy: { '/api': 'http://127.0.0.1:5188', '/health': 'http://127.0.0.1:5188' },
  },
  build: {
    assetsDir: 'static',
    sourcemap: true,
    rolldownOptions: {
      output: {
        strictExecutionOrder: true,
        codeSplitting: {
          groups: [{ name: 'vendor', test: /node_modules/, maxSize: 350_000, minSize: 20_000 }],
        },
      },
    },
  },
});
