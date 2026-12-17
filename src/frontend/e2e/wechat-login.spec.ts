import {test,expect} from '@playwright/test';
const session={authenticated:false,userId:null,admin:false,appScope:'login-test',csrfToken:'test-csrf',providerMode:'responses',models:['test-model'],wechatConfigured:false};
test('without configuration there is no access-code or anonymous bypass',async({page})=>{
 await page.route('**/api/session',r=>r.fulfill({json:session}));await page.goto('/chat');
 await expect(page.getByText('暂时无法登录',{exact:true})).toBeVisible();await expect(page.getByLabel('访问码')).toHaveCount(0);
});
test('desktop WeChat still requires a QR and expired QR can be refreshed',async({browser})=>{
 const context=await browser.newContext({userAgent:'Mozilla/5.0 (Windows NT 10.0; Win64; x64) MicroMessenger/4.0 Chrome/130.0'});const page=await context.newPage();
 await page.route('**/api/session',r=>r.fulfill({json:{...session,wechatConfigured:true}}));
 await page.route('**/api/auth/qr',r=>r.fulfill({json:{id:'qr1',scanUrl:'https://login.example.test/wechat/confirm?ticket=test',checkCode:'123456',expiresAt:new Date(Date.now()+120000).toISOString()}}));
 await page.route('**/api/auth/qr/qr1',r=>r.fulfill({status:410,json:{code:'QR_EXPIRED'}}));
 await page.goto('/chat');await expect(page.getByRole('heading',{name:'微信扫码登录'})).toBeVisible();await expect(page.getByRole('button',{name:'刷新二维码'})).toBeVisible();await context.close();
});
test('mobile WeChat uses an explicit authorization button, with no QR creation',async({browser})=>{
 const context=await browser.newContext({userAgent:'Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) Mobile MicroMessenger/8.0'});const page=await context.newPage();let creates=0;
 await page.route('**/api/session',r=>r.fulfill({json:{...session,wechatConfigured:true}}));await page.route('**/api/auth/qr',r=>{creates++;return r.fulfill({status:500,json:{}});});
 await page.goto('/chat');await expect(page.getByRole('button',{name:'同意并使用微信登录'})).toBeVisible();expect(creates).toBe(0);await context.close();
});
