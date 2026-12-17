import {test,expect,type Page} from '@playwright/test';
async function selectAssistant(page:Page,name:string){await page.getByRole('combobox',{name:'当前助手'}).click();await page.getByRole('option',{name,exact:true}).click();}
const uid='11111111-1111-4111-8111-111111111111',aid='33333333-3333-4333-8333-333333333333',vid='44444444-4444-4444-8444-444444444444';
test('drafts survive assistant switching and reload; source details are absent',async({page})=>{
 await page.route('**/api/**',r=>{const path=new URL(r.request().url()).pathname;return r.fulfill({json:path==='/api/session'?{authenticated:true,userId:uid,admin:false,csrfToken:'t',appScope:'ux-test',providerMode:'responses',models:['model'],wechatConfigured:true}:[{id:aid,currentVersionId:vid,name:'仓管助手',description:'基于开源 Supply Chain Strategist，来源：https://github.com/test',enabled:true},{id:'55555555-5555-4555-8555-555555555555',currentVersionId:vid,name:'开发助手',description:'基于开源 Backend Architect',enabled:true}]});});
 await page.goto('/chat');await page.getByLabel('输入问题').fill('盘点草稿');await selectAssistant(page,'开发助手');await expect(page.getByLabel('输入问题')).toHaveValue('');await page.getByLabel('输入问题').fill('开发草稿');await selectAssistant(page,'仓管助手');await expect(page.getByLabel('输入问题')).toHaveValue('盘点草稿');await page.reload();await expect(page.getByLabel('输入问题')).toHaveValue('盘点草稿');await expect(page.locator('.agent-grid')).not.toContainText(/GitHub|来源|Supply Chain/);
});
test('an explicit upstream failure is a system notice, not a successful answer',async({page})=>{
 await page.route('**/api/**',r=>{const path=new URL(r.request().url()).pathname;
  if(path==='/api/chat/stream'){const id='66666666-6666-4666-8666-666666666666';return r.fulfill({contentType:'text/event-stream',body:`event:accepted\ndata:${JSON.stringify({requestId:id})}\n\nevent:failed\ndata:${JSON.stringify({requestId:id,status:'failed',code:'UPSTREAM_UNAVAILABLE'})}\n\n`});}
  return r.fulfill({json:path==='/api/session'?{authenticated:true,userId:uid,admin:false,csrfToken:'t',appScope:'ux-failure',providerMode:'responses',models:['model'],wechatConfigured:true}:path.includes('/versions/')?{id:vid,agentId:aid,available:true,version:1}:[{id:aid,currentVersionId:vid,name:'仓管助手',description:'库存核对',enabled:true}]});
 });
 await page.goto('/chat');await page.getByLabel('输入问题').fill('请帮我核对');await page.getByRole('button',{name:'发送',exact:true}).click();await expect(page.locator('.system-notice')).toContainText('AI 服务暂时不可用');await expect(page.locator('.message.assistant .message-label')).toContainText('失败');await expect(page.locator('.message.assistant .message-markdown')).toHaveCount(0);
});

test('refresh removing selected assistant switches drafts without overwriting either assistant',async({page})=>{
 await page.setViewportSize({width:1440,height:900});
 const bid='55555555-5555-4555-8555-555555555555';let disabled=false;
 const agents=[{id:aid,currentVersionId:vid,name:'仓管助手',description:'盘点',enabled:true},{id:bid,currentVersionId:vid,name:'开发助手',description:'开发',enabled:true}];
 await page.route('**/api/**',r=>r.fulfill({json:new URL(r.request().url()).pathname==='/api/session'?{authenticated:true,userId:uid,admin:false,csrfToken:'t',appScope:'refresh-draft',providerMode:'responses',models:['model'],wechatConfigured:true}:agents.filter(a=>!disabled||a.id!==aid)}));
 await page.goto('/chat');await page.getByLabel('输入问题').fill('仓管草稿');await selectAssistant(page,'开发助手');await page.getByLabel('输入问题').fill('开发草稿');await selectAssistant(page,'仓管助手');
 disabled=true;await page.getByRole('button',{name:'更新助手列表',exact:true}).click();await expect(page.getByLabel('当前助手')).toContainText('开发助手');await expect(page.getByLabel('输入问题')).toHaveValue('开发草稿');
 await page.getByLabel('输入问题').fill('开发草稿二');disabled=false;await page.getByRole('button',{name:'更新助手列表',exact:true}).click();await selectAssistant(page,'仓管助手');await expect(page.getByLabel('输入问题')).toHaveValue('仓管草稿');
 await selectAssistant(page,'开发助手');await expect(page.getByLabel('输入问题')).toHaveValue('开发草稿二');
});
