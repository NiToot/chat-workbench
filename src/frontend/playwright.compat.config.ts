import { defineConfig } from '@playwright/test';
import base from './playwright.config';
const development=process.env.CHAT_COMPAT_DEV==='1';

// Desktop-hosted engine checks, NOT a substitute for WeChat/OS keyboard tests.
export default defineConfig({
  ...base,
  testMatch:['chat-input-markdown.spec.ts','chat-controls.spec.ts','ux-polish.spec.ts'],
  timeout:60000,
  expect:{timeout:15000},
  outputDir:development?'./test-results-compat-dev':'./test-results-compat',
  webServer:{command:development?'npm run dev -- --port 4180 --strictPort':'npx vite preview --host 127.0.0.1 --port 4180 --strictPort',url:'http://127.0.0.1:4180',reuseExistingServer:false,timeout:120000},
  use:{baseURL:'http://127.0.0.1:4180',viewport:{width:390,height:844},trace:'retain-on-failure'},
  projects:[
    {name:'Chrome',use:{browserName:'chromium',launchOptions:{executablePath:process.env.PLAYWRIGHT_CHROME_PATH || undefined}}},
    {name:'WebKit',use:{browserName:'webkit'}},
  ],
});
