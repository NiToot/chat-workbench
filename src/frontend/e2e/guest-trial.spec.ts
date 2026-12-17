import {test,expect,type Page} from '@playwright/test';
const aid='33333333-3333-4333-8333-333333333333',vid='44444444-4444-4444-8444-444444444444';
async function setup(page:Page,admin=false){
 const state={entered:false,enabled:true,limit:10,used:0,reserved:0,reject:false,rejectCode:'TRIAL_QUOTA_EXHAUSTED',requests:0,saved:[] as any[],config:{enabled:false,limit:10,perMinute:6,dailyLimit:1000,allowedAgentIds:[] as string[],revision:0}};
 await page.route('**/api/**',async route=>{
  const path=new URL(route.request().url()).pathname;
  const reply=(json:unknown,status=200)=>route.fulfill({json,status});
  if(path==='/api/session')return reply({authenticated:state.entered,userId:state.entered?'11111111-1111-4111-8111-111111111111':null,authMethod:state.entered?'guest':null,admin,appScope:'guest-browser',csrfToken:'test-token',providerMode:'responses',models:['test-model'],wechatConfigured:false,trial:{enabled:state.enabled,limit:state.limit,used:state.used,held:0,reserved:state.reserved,remaining:Math.max(0,state.limit-state.used),canChat:state.enabled&&state.used<state.limit&&!state.reserved}});
  if(path==='/api/auth/guest'){state.entered=true;return reply({ok:true});}
  if(path==='/api/logout'){state.entered=false;return reply({ok:true});}
  if(path==='/api/agents'||path==='/api/admin/agents')return reply([{id:aid,currentVersionId:vid,name:'开发助手',description:'代码与接口',enabled:true,version:1,model:'test-model'}]);
  if(path.includes('/versions/'))return reply({id:vid,agentId:aid,name:'开发助手',version:1,available:true,model:'test-model'});
  if(path==='/api/admin/guest-trial'){if(route.request().method()==='PUT'){state.saved.push(route.request().postDataJSON());state.config={...state.saved.at(-1),revision:state.config.revision+1};}return reply(state.config);}
  if(path==='/api/admin/model-stats')return reply({total:0});
  if(path==='/api/admin/model-requests')return reply({items:[],total:0,page:0,size:20});
  if(path==='/api/admin/users')return reply([]);
  if(path==='/api/chat/stream'){
   state.requests++;if(state.reject){if(state.rejectCode==='TRIAL_QUOTA_EXHAUSTED')state.used=state.limit;return reply({code:state.rejectCode},429);}
   state.used++;const requestId=crypto.randomUUID();
   return route.fulfill({contentType:'text/event-stream',body:`event: accepted\ndata: ${JSON.stringify({requestId})}\n\nevent: delta\ndata: ${JSON.stringify({text:'**自动化测试回复**'})}\n\nevent: completed\ndata: ${JSON.stringify({requestId,status:'succeeded'})}\n\n`});
  }
  return reply({code:'NOT_FOUND'},404);
 });return state;
}
for(const width of [390,1440])test(`guest entry, Enter send and cumulative limit at ${width}px`,async({page})=>{
 await page.setViewportSize({width,height:900});const state=await setup(page);state.limit=2;
 await page.goto('/chat');await page.getByRole('button',{name:'先体验 2 轮'}).click();
 await expect(page.getByText('游客体验 · 剩余 2 / 2 轮')).toBeVisible();
 const input=page.getByLabel('输入问题');await input.fill('第一轮');await input.press('Enter');await expect(page.locator('.message-body strong').first()).toHaveText('自动化测试回复');await expect(page.getByText('游客体验 · 剩余 1 / 2 轮')).toBeVisible();
 await page.reload();await expect(page.getByText('游客体验 · 剩余 1 / 2 轮')).toBeVisible();
 await input.fill('第二轮');await input.press('Enter');await expect(page.getByText('游客体验 · 剩余 0 / 2 轮')).toBeVisible();await expect(input).toBeEnabled();await expect(page.getByRole('button',{name:/^发送/})).toBeDisabled();expect(state.requests).toBe(2);
 await expect(page.getByText('微信登录暂时不可用，请稍后重试。')).toBeVisible();await expect(page.getByRole('button',{name:'微信登录继续使用'})).toHaveCount(0);
 await page.goto('/admin');await expect(page.getByRole('heading',{name:'管理工作台'})).toBeVisible();await expect(page.getByLabel('管理员密码')).toBeVisible();
});
for(const manual of [true,false])test(`interrupted stream reconciles status and unlocks input (${manual?'manual':'automatic'}) without replay`,async({page})=>{
 const state=await setup(page);state.entered=true;let statusReads=0;
 const requestId='55555555-5555-4555-8555-555555555555';
 await page.route('**/api/chat/stream',route=>{state.requests++;state.reserved=1;return route.fulfill({contentType:'text/event-stream',body:`event: accepted\ndata: ${JSON.stringify({requestId})}\n\n`});});
 await page.route('**/api/model-requests/*',route=>{statusReads++;state.reserved=0;return route.fulfill({json:{id:requestId,status:'unknown',errorCode:'UPSTREAM_TIMEOUT'}});});
 await page.goto('/chat');await page.getByLabel('输入问题').fill('测试状态恢复');await page.getByLabel('输入问题').press('Enter');
 await expect(page.getByRole('button',{name:'查询服务器状态'})).toBeVisible();
 if(manual)await page.getByRole('button',{name:'查询服务器状态'}).click();
 await expect(page.locator('.system-notice').first()).toContainText('响应超时',{timeout:15000});
 await expect(page.getByLabel('输入问题')).toBeEnabled();expect(statusReads).toBeGreaterThan(0);expect(state.requests).toBe(1);
});
test('server rejection retains draft and refreshes quota',async({page})=>{
 const state=await setup(page);state.entered=true;state.reject=true;await page.goto('/chat');const input=page.getByLabel('输入问题');await input.fill('不能丢掉这份草稿');await input.press('Enter');
 await expect(page.getByText('游客体验 · 剩余 0 / 10 轮')).toBeVisible();await expect(input).toHaveValue('不能丢掉这份草稿');await page.reload();await expect(input).toHaveValue('不能丢掉这份草稿');
});
test('switch off is reflected without discarding draft',async({page})=>{
 const state=await setup(page);state.entered=true;await page.goto('/chat');await page.getByLabel('输入问题').fill('保留草稿');state.enabled=false;await page.getByRole('button',{name:'查询剩余次数'}).click();await expect(page.getByText('游客体验已暂停，已有记录仍可查看。')).toBeVisible();await expect(page.getByLabel('输入问题')).toHaveValue('保留草稿');await expect(page.getByLabel('输入问题')).toBeEnabled();await expect(page.getByRole('button',{name:/^发送/})).toBeDisabled();
});
for(const [code,message] of [['TRIAL_RATE_LIMITED','一分钟'],['TRIAL_DAILY_LIMIT','今日游客体验名额已满']])test(`renders ${code} without a misleading AI outage`,async({page})=>{
 const state=await setup(page);state.entered=true;state.reject=true;state.rejectCode=code;await page.goto('/chat');await page.getByLabel('输入问题').fill('稍后发送');await page.getByLabel('输入问题').press('Enter');await expect(page.locator('.system-notice').first()).toContainText(message);await expect(page.getByLabel('输入问题')).toHaveValue('稍后发送');await expect(page.getByText('游客体验 · 剩余 10 / 10 轮')).toBeVisible();
});
test('admin edits switch, cumulative rounds and allowed assistants',async({page})=>{
 await page.setViewportSize({width:1440,height:1000});const state=await setup(page,true);await page.goto('/admin');await page.getByRole('button',{name:'游客体验',exact:true}).click();
 await expect(page.getByLabel('每位游客累计轮数')).toHaveValue('10');await page.getByLabel('开放游客体验').check();await page.getByLabel('允许体验：开发助手').check();await page.getByLabel('每位游客累计轮数').fill('20');
 await page.getByRole('button',{name:'保存游客配置'}).click();await expect(page.getByText('游客配置已保存，已有使用次数不会清零。')).toBeVisible();expect(state.saved).toHaveLength(1);expect(state.saved[0]).toMatchObject({enabled:true,limit:20,allowedAgentIds:[aid]});
 await page.reload();await expect(page.getByLabel('每位游客累计轮数')).toHaveValue('20');await page.getByLabel('每位游客累计轮数').fill('0');await expect(page.getByRole('button',{name:'保存游客配置'})).toBeDisabled();
});
