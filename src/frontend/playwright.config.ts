import { defineConfig } from '@playwright/test';
export default defineConfig({
  testDir:'./e2e',outputDir:'./test-results',workers:1,fullyParallel:false,timeout:30000,
  expect:{timeout:5000},
  use:{baseURL:'http://127.0.0.1:4173',viewport:{width:390,height:844},launchOptions:{executablePath:process.env.PLAYWRIGHT_CHROME_PATH || undefined},trace:'retain-on-failure'},
  // Windows cold starts may exceed 30s; keep page/assertion timeouts unchanged.
  webServer:{command:'npm run dev -- --port 4173 --strictPort',url:'http://127.0.0.1:4173',reuseExistingServer:false,timeout:120000},
});
