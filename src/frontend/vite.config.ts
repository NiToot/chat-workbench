import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';
export default defineConfig({
  plugins: [vue()],
  server: {
    // Playwright writes HTML trace snapshots here; they must not reload active chats.
    watch: { ignored: ['**/test-results*/**', '**/playwright-report/**'] },
    proxy: { '/api': { target: process.env.API_PROXY_TARGET || 'http://127.0.0.1:8080', changeOrigin: false } },
  },
});
