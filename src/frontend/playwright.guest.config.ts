import {defineConfig} from '@playwright/test';
import base from './playwright.compat.config';
// Desktop Chrome/WebKit coverage; this does not certify real WeChat or OS keyboards.
export default defineConfig({...base,testMatch:['guest-trial.spec.ts','chat-input-markdown.spec.ts','wechat-login.spec.ts'],outputDir:'./test-results-guest-compat'});
