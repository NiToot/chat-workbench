import {test,expect,type Page} from '@playwright/test';
const agent={id:'agent-a',name:'仓管助手',description:'库存核对',model:'test-model',enabled:true,version:1,currentVersionId:'version-a'};
async function admin(page:Page){
 const state={statsFail:false,agentsFail:false,slow:false,release:()=>{},agentsGate:undefined as Promise<void>|undefined,seen:[] as string[],saves:0};
 await page.route('**/api/**',async route=>{
  const req=route.request(),url=new URL(req.url()),path=url.pathname;state.seen.push(path+url.search);
  if(path==='/api/session')return route.fulfill({json:{authenticated:false,admin:true,csrfToken:'test',appScope:'ux-admin',models:['test-model'],providerMode:'responses'}});
  if(path==='/api/admin/agents'){await state.agentsGate;return route.fulfill(state.agentsFail?{status:503,json:{code:'UNAVAILABLE'}}:{json:[agent]});}
  if(path==='/api/admin/agents/agent-a/versions'){
   if(req.method()==='POST'){state.saves++;state.agentsFail=true;return route.fulfill({json:{id:agent.id}});}
   return route.fulfill({json:[{id:'version-a',agentId:agent.id,name:agent.name,description:'库存核对',model:'test-model',version:1,prompt:'仅根据资料回答'}]});
  }
  if(path==='/api/admin/model-stats')return route.fulfill(state.statsFail?{status:503,json:{code:'UNAVAILABLE'}}:{json:{total:2,dispatched:2,succeeded:2,failed:0,unknown:0,inputTokens:0,outputTokens:0}});
  if(path==='/api/admin/model-requests')return route.fulfill({json:{items:[{id:'request-a',status:'succeeded',model:'test-model'},{id:'request-b',status:'unknown',model:'test-model'}],page:0,size:50,total:2}});
  if(path.startsWith('/api/admin/model-requests/')){
   if(path.endsWith('request-a')&&state.slow)await new Promise<void>(r=>{state.release=r;});
   return route.fulfill({json:{id:path.split('/').at(-1),status:path.endsWith('a')?'succeeded':'unknown',model:path.endsWith('a')?'model-A':'model-B',provider:'responses',providerRoute:'primary'}}).catch(()=>{});
  }
  return route.fulfill({json:[]});
 });
 await page.goto('/admin');await expect(page.getByRole('button',{name:'编辑 / 版本'})).toBeVisible();return state;
}
test('admin filters are Chinese, independent pickers and row details stay attached during races',async({page})=>{
 const state=await admin(page);await page.getByRole('button',{name:'调用元数据',exact:true}).click();
 const status=page.getByRole('combobox',{name:'状态',exact:true}),assistant=page.getByRole('combobox',{name:'助手',exact:true});
 expect(await status.getAttribute('aria-controls')).not.toBe(await assistant.getAttribute('aria-controls'));
 await status.click();await page.getByRole('option',{name:'已完成',exact:true}).click();
 await expect.poll(()=>state.seen.some(p=>p.includes('status=succeeded'))).toBe(true);
 await expect(page.locator('.metadata-status').first()).toHaveText('已完成');
 state.slow=true;await page.getByRole('button',{name:'元数据详情'}).first().click();await expect(page.getByText('正在读取此条记录…')).toBeVisible();
 await page.getByRole('button',{name:'元数据详情'}).click();await expect(page.locator('.request-detail-row:not([inert]) .metadata-detail')).toContainText('model-B');await expect(page.locator('.request-detail-row')).toHaveCount(1);state.release();
 await expect(page.locator('.metadata-detail')).not.toContainText('model-A');
 expect(await page.locator('.request-detail-row').evaluate(el=>el.previousElementSibling?.textContent)).toContain('request-b');
 await expect(page.locator('.metadata-detail')).toContainText('主用接口');await page.locator('.metadata-detail').getByRole('button',{name:'收起详情'}).click();await expect(page.locator('.request-detail-row')).toHaveCount(0);await expect(page.locator('#request-toggle-request-b')).toBeFocused();
});
test('failed stats do not block assistants and successful save is not reported as failed refresh',async({page})=>{
 const state=await admin(page);state.statsFail=true;
 await page.getByRole('button',{name:'刷新数据'}).click();await page.getByRole('button',{name:'概览',exact:true}).click();await expect(page.getByRole('alert')).toContainText('读取失败');
 await page.getByRole('button',{name:'助手配置',exact:true}).click();await page.getByRole('button',{name:'编辑 / 版本'}).click();
 await page.getByLabel('名称',{exact:true}).fill('仓管新名称');await page.getByRole('button',{name:'保存新版本',exact:true}).click();
 await expect(page.getByRole('status').filter({hasText:'配置已保存为新版本'})).toContainText('配置已保存为新版本');await expect(page.getByRole('alert')).toContainText('读取失败');expect(state.saves).toBe(1);
});
test('unsaved edits use themed confirmation and cancel retains the draft',async({page})=>{
 await admin(page);await page.getByRole('button',{name:'编辑 / 版本'}).click();await page.getByLabel('名称',{exact:true}).fill('未保存');
 await page.getByRole('button',{name:'概览',exact:true}).click();const dialog=page.getByRole('dialog',{name:'放弃未保存的修改'});await expect(dialog).toBeVisible();
 await dialog.getByRole('button',{name:'取消',exact:true}).click();await expect(page.getByLabel('名称',{exact:true})).toHaveValue('未保存');
});
test('assistant writes wait for the same section refresh without losing editor drafts',async({page})=>{
 const state=await admin(page);await page.getByRole('button',{name:'编辑 / 版本'}).click();await page.getByLabel('名称',{exact:true}).fill('保留的编辑');
 let release!:()=>void;state.agentsGate=new Promise<void>(r=>{release=r;});await page.getByRole('button',{name:'刷新数据'}).click();
 await expect(page.getByRole('button',{name:'保存新版本',exact:true})).toBeDisabled();await expect(page.getByRole('button',{name:'停用',exact:true})).toBeDisabled();expect(state.saves).toBe(0);
 release();state.agentsGate=undefined;await expect(page.getByRole('button',{name:'保存新版本',exact:true})).toBeEnabled();await expect(page.getByLabel('名称',{exact:true})).toHaveValue('保留的编辑');
 await page.getByRole('button',{name:'保存新版本',exact:true}).click();await expect(page.getByRole('status').filter({hasText:'配置已保存为新版本'})).toBeVisible();expect(state.saves).toBe(1);
});
async function guest(page:Page,authenticated=true){
 const state={hold:false,release:()=>{}};
 await page.route('**/api/**',async route=>{
  const path=new URL(route.request().url()).pathname;
  if(path==='/api/session'){
   if(state.hold)await new Promise<void>(r=>{state.release=r;});
   return route.fulfill({json:{authenticated,userId:authenticated?'user-ux':undefined,admin:false,authMethod:authenticated?'guest':undefined,csrfToken:'test',appScope:'ux-mobile',providerMode:'responses',models:['test-model'],wechatConfigured:false,trial:{enabled:true,limit:10,used:1,remaining:9,held:0,reserved:0,canChat:true}}}).catch(()=>{});
  }
  if(path==='/api/agents')return route.fulfill({json:[agent]});
  return route.fulfill({json:{}});
 });await page.goto('/chat');return state;
}
test('unavailable login offers trial without exposing configuration language',async({page})=>{
 await guest(page,false);await expect(page.getByRole('heading',{name:'开始 AI 工作对话'})).toBeVisible();await expect(page.getByText(/尚未配置/)).toHaveCount(0);
 await expect(page.getByRole('button',{name:'先体验 10 轮'})).toBeVisible();await page.getByRole('button',{name:'重试微信登录'}).click();await expect(page.getByRole('alert')).toContainText('暂时不可用');
});
for(const width of [320,390])test('short viewport retains readable transcript and reachable composer '+width,async({page})=>{
 await page.setViewportSize({width,height:420});await guest(page);await expect(page.getByLabel('输入问题')).toBeEnabled();
 const transcript=(await page.locator('.transcript').boundingBox())!,input=(await page.getByLabel('输入问题').boundingBox())!;
 expect(transcript.height).toBeGreaterThanOrEqual(100);expect(input.y+input.height).toBeLessThan(420);expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
 expect(await page.getByLabel('输入问题').evaluate(el=>getComputedStyle(el).minHeight)).toBe('42px');
});
test('history traps focus, backup opens separately and closing restores focus',async({page})=>{
 await page.setViewportSize({width:390,height:844});await guest(page);await expect(page.locator('.backup-dialog')).not.toBeVisible();await page.getByRole('button',{name:'本机历史',exact:true}).click();
 const panel=page.getByRole('dialog',{name:'本机历史',exact:true});await expect(panel.getByRole('button',{name:'关闭',exact:true})).toBeFocused();
 await panel.getByRole('button',{name:'历史与备份设置'}).focus();await page.keyboard.press('Tab');await expect(panel.getByRole('button',{name:'关闭',exact:true})).toBeFocused();
 await expect(page.locator('.site-header')).toHaveAttribute('inert','');await panel.getByRole('button',{name:'历史与备份设置'}).click();
 const backup=page.getByRole('dialog',{name:'历史与备份设置',exact:true});await expect(backup).toBeVisible();await expect(backup.locator('input[type=file]')).not.toBeVisible();expect(await backup.evaluate(el=>!!el.closest('.history-panel'))).toBe(false);
 await backup.getByRole('button',{name:'关闭备份设置'}).click();await expect(backup).not.toBeVisible();await expect(panel.getByRole('button',{name:'历史与备份设置'})).toBeFocused();
 await page.keyboard.press('Escape');await expect(page.getByRole('button',{name:'本机历史',exact:true})).toBeFocused();await expect(page.locator('.site-header')).not.toHaveAttribute('inert','');
});
test('quota read delay permits editing but blocks sending until confirmed',async({page})=>{
 const state=await guest(page);await expect(page.getByLabel('输入问题')).toBeEnabled();state.hold=true;
 await page.getByRole('button',{name:'查询剩余次数'}).click();await page.getByLabel('输入问题').fill('保留草稿');await expect(page.getByRole('button',{name:'发送',exact:false})).toBeDisabled();
 state.hold=false;state.release();await expect(page.getByRole('button',{name:'发送',exact:false})).toBeEnabled();await expect(page.getByLabel('输入问题')).toHaveValue('保留草稿');
});
