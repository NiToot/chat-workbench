import { expect, test, type Page } from '@playwright/test';
import { readFile } from 'node:fs/promises';

const userId='11111111-1111-4111-8111-111111111111',otherId='22222222-2222-4222-8222-222222222222';
const agentId='33333333-3333-4333-8333-333333333333',versionId='44444444-4444-4444-8444-444444444444',newVersionId='55555555-5555-4555-8555-555555555555',requestId='66666666-6666-4666-8666-666666666666';
const model='test-model';
async function mockApi(page:Page, options:{admin?:boolean;partial?:boolean;loggedIn?:boolean;preflightGate?:Promise<void>}={}) {
  const state={authenticated:options.loggedIn ?? true,admin:options.admin || false,userId,csrf:'csrf-initial',versionId,versionRequests:0,posts:[] as Array<{path:string;body:any;csrf:string|undefined}>,chatRequests:[] as any[]};
  await page.route('**/api/**',async route=>{
    const req=route.request(),url=new URL(req.url()),path=url.pathname;
    const session=()=>({authenticated:state.authenticated,userId:state.authenticated ? state.userId:undefined,admin:state.admin,csrfToken:state.csrf,appScope:'e2e-demo',providerMode:'responses',models:[model]});
    const json=(body:unknown,status=200)=>route.fulfill({status,contentType:'application/json',body:JSON.stringify(body)});
    const agent={id:agentId,name:'财务助手',description:'核对报销资料与工作清单',currentVersionId:state.versionId,version:state.versionId===versionId ? 1:2,model,enabled:true,prompt:'只根据已提供资料回答。'};
    if(req.method()!=='GET') state.posts.push({path,body:req.postDataJSON(),csrf:req.headers()['x-csrf-token']});
    if(path==='/api/session') { if(req.method()==='POST') {state.authenticated=true;state.csrf='csrf-after-login';} return json(session()); }
    if(path==='/api/logout') {state.authenticated=false;state.userId=otherId;return json({});}
    if(path==='/api/agents') return json([agent,...['物流助手','仓管助手','开发助手','新增助手'].map((name,i)=>({...agent,id:`77777777-7777-4777-8777-77777777777${i}`,name,description:'按实际资料提供文字问答'}))]);
    if(path.includes('/versions/') && !path.startsWith('/api/admin')) {state.versionRequests++;if(options.preflightGate) await options.preflightGate;return json({id:path.split('/').at(-1),agentId,name:'财务助手',description:agent.description,version:path.endsWith(versionId) ? 1:2,available:true,model}).catch(()=>{});}
    if(path==='/api/chat/stream') {
      const body=req.postDataJSON(); state.chatRequests.push(body);
      return route.fulfill({contentType:'text/event-stream',body:`event: accepted\ndata: ${JSON.stringify({requestId})}\n\nevent: delta\ndata: ${JSON.stringify({text:'<img src=x onerror="window.xss=1">这是模拟回复。'})}\n\n${options.partial ? '':`event: completed\ndata: ${JSON.stringify({requestId,status:'succeeded',inputTokens:null,outputTokens:null})}\n\n`}`});
    }
    if(path.startsWith('/api/model-requests/')) return json({id:requestId,status:'unknown',inputTokens:null,outputTokens:null});
    if(path==='/api/admin/login') {state.admin=true;state.csrf='csrf-admin';return json({});}
    if(path==='/api/admin/logout') {state.admin=false;return json({});}
    if(path==='/api/admin/agents') return json(req.method()==='GET' ? [agent]:agent);
    if(path.startsWith('/api/admin/agents/')) return json(req.method()==='GET' ? [{id:versionId,agentId,name:agent.name,version:1,model,prompt:agent.prompt,available:true}]:{});
    if(path==='/api/admin/users') return json([{id:userId,status:'active',identityKind:'anonymous',requestCount:1}]);
    if(path==='/api/admin/model-stats') return json({total:1,dispatched:1,succeeded:0,failed:0,unknown:1,inputTokens:null,outputTokens:null,inputUsageMissingCount:1,outputUsageMissingCount:1,providerMode:'responses',breakdownSince:'2026-10-05T00:00:00.000Z',byDay:[{date:'2026-11-02',total:0},{date:'2026-11-03',total:1}],byAgent:[{agentId,name:'财务助手',total:1},{agentId:'77777777-7777-4777-8777-777777777770',name:'物流助手',total:0}],byModel:[{model,total:1},{model:'historical-model',total:0}]});
    const meta={id:requestId,userId,agentId,agentVersionId:versionId,model,status:'unknown',inputTokens:null,outputTokens:null,question:'MUST_NOT_RENDER_PRIVATE_BODY'};
    if(path==='/api/admin/model-requests') return json({items:[meta],total:1,page:0,size:20});
    if(path.startsWith('/api/admin/model-requests/')) return json(meta);
    return json({code:'NOT_FOUND'},404);
  });
  return state;
}
async function login(page:Page) { await page.goto('/chat');await expect(page.getByLabel('输入问题')).toBeEnabled(); }
test('single deletion cancels safely, preserves other chats, and clears a deleted current chat',async({page})=>{
  await mockApi(page,{loggedIn:true});await page.goto('/chat');
  await send(page,'保留会话');await expect(page.getByText('已完成',{exact:true})).toHaveCount(1);
  await page.getByRole('button',{name:'本机历史',exact:true}).click();await page.getByRole('button',{name:'开始新会话',exact:true}).click();
  await send(page,'删除会话');await expect(page.getByText('已完成',{exact:true})).toHaveCount(1);
  await page.getByRole('button',{name:'本机历史',exact:true}).click();
  await page.getByRole('button',{name:'会话操作：删除会话',exact:true}).click();
  await page.getByRole('button',{name:'删除会话：删除会话',exact:true}).click();await page.getByRole('dialog').getByRole('button',{name:'取消',exact:true}).click();
  await expect(page.locator('.history-item')).toHaveCount(2);
  await page.getByRole('button',{name:'会话操作：保留会话',exact:true}).click();
  await page.getByRole('button',{name:'删除会话：保留会话',exact:true}).click();await page.getByRole('dialog').getByRole('button',{name:'确认删除',exact:true}).click();
  await expect(page.locator('.history-item')).toHaveCount(1);
  expect((await localRecords(page)).messages).toHaveLength(2);
  await page.getByRole('button',{name:'会话操作：删除会话',exact:true}).click();
  await page.getByRole('button',{name:'删除会话：删除会话',exact:true}).click();await page.getByRole('dialog').getByRole('button',{name:'确认删除',exact:true}).click();
  await expect(page.locator('.message')).toHaveCount(0);
  expect((await localRecords(page)).messages).toHaveLength(0);
  await page.reload();await page.getByRole('button',{name:'本机历史',exact:true}).click();await expect(page.locator('.history-item')).toHaveCount(0);
});
test('left and right touch swipes reveal pin and delete actions without opening the conversation',async({page,context})=>{
  await mockApi(page,{loggedIn:true});await page.goto('/chat');
  await send(page,'较早会话');await expect(page.getByText('已完成',{exact:true})).toHaveCount(1);
  await page.getByRole('button',{name:'本机历史',exact:true}).click();await page.getByRole('button',{name:'开始新会话',exact:true}).click();
  await send(page,'较新会话');await expect(page.getByText('已完成',{exact:true})).toHaveCount(1);
  await page.getByRole('button',{name:'本机历史',exact:true}).click();
  const cdp=await context.newCDPSession(page);
  async function swipe(direction:'left'|'right') {
    const box=(await page.locator('.history-row').filter({hasText:'较早会话'}).boundingBox())!;
    const start=direction==='left'?box.x+box.width-48:box.x+25,end=direction==='left'?box.x+25:box.x+box.width-48,y=box.y+32;
    await cdp.send('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:[{x:start,y}]});
    for(let i=1;i<=6;i++)await cdp.send('Input.dispatchTouchEvent',{type:'touchMove',touchPoints:[{x:start+(end-start)*i/6,y}]});
    await cdp.send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]});
  }
  await swipe('left');await expect(page.locator('.history-panel')).toBeVisible();
  await page.getByRole('button',{name:'置顶会话：较早会话',exact:true}).click();
  await expect(page.locator('.history-item').first()).toContainText('较早会话');await expect(page.locator('.pinned-label')).toHaveCount(1);
  await page.reload();await page.getByRole('button',{name:'本机历史',exact:true}).click();await expect(page.locator('.history-item').first()).toContainText('较早会话');
  await swipe('right');await expect(page.locator('.history-row.revealed.swipe-right')).toHaveCount(1);
  await page.getByRole('button',{name:'取消置顶会话：较早会话',exact:true}).click();await expect(page.locator('.pinned-label')).toHaveCount(0);
});
for(const width of [320,390,430,768,1440]) test(`chat layout and closable backup settings at ${width}px`,async({page},testInfo)=>{
  await page.setViewportSize({width,height:844});await mockApi(page,{loggedIn:true});await page.goto('/chat');
  await expect(page.getByLabel('输入问题')).toBeEnabled();
  await expect(page.getByRole('link',{name:'管理',exact:true})).toHaveCount(0);
  expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true);
  if(width<=768) await page.getByRole('button',{name:'本机历史',exact:true}).click();
  await page.getByRole('button',{name:'历史与备份设置',exact:true}).click();
  await expect(page.locator('.backup-tools')).toBeVisible();
  await page.getByRole('button',{name:'关闭备份设置',exact:true}).click();await expect(page.locator('.backup-tools')).not.toBeVisible();
  await page.getByRole('button',{name:'历史与备份设置',exact:true}).click();
  await page.getByRole('button',{name:'关闭备份设置',exact:true}).click();await expect(page.locator('.backup-tools')).not.toBeVisible();
  if(width<=768) {
    await page.getByRole('button',{name:'关闭',exact:true}).click();await expect(page.locator('.history-panel')).not.toBeVisible();
    await page.getByRole('button',{name:'本机历史',exact:true}).click();await page.getByRole('button',{name:'关闭历史面板',exact:true}).click({position:{x:width-5,y:100}});await expect(page.locator('.history-panel')).not.toBeVisible();
    await page.setViewportSize({width,height:420});await page.getByLabel('输入问题').fill('键盘空间检查');
    const composer=await page.locator('.composer').boundingBox();expect(composer!.y+composer!.height).toBeLessThanOrEqual(420);
    expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true);
    await page.setViewportSize({width,height:844});
  }
  await page.screenshot({path:testInfo.outputPath(`chat-responsive-${width}.png`),fullPage:true});
});
async function send(page:Page,text:string) { await page.getByLabel('输入问题').fill(text); await page.getByRole('button',{name:'发送',exact:false}).click(); }
async function localRecords(page:Page) { return page.evaluate(async()=>{
  const db=await new Promise<IDBDatabase>((resolve,reject)=>{const r=indexedDB.open('workbench-ai-local-v1');r.onsuccess=()=>resolve(r.result);r.onerror=()=>reject(r.error);});
  const tx=db.transaction(['conversations','messages']);
  const get=(name:string)=>new Promise<any[]>(resolve=>{const r=tx.objectStore(name).getAll();r.onsuccess=()=>resolve(r.result);});
  return {conversations:await get('conversations'),messages:await get('messages')};
}); }

test('mobile login, dynamic roles, safe text, frozen versions and account isolation',async({page},testInfo)=>{
  const state=await mockApi(page); await login(page);
  await expect(page.getByRole('button',{name:/新增助手/})).toBeVisible();
  await send(page,'如何核对报销资料？'); await expect(page.getByText('已完成',{exact:true})).toBeVisible();
  await expect(page.locator('.message-text').last()).toHaveText('<img src=x onerror="window.xss=1">这是模拟回复。');
  expect(await page.evaluate(()=>Object.hasOwn(window,'xss'))).toBe(false); await expect(page.locator('.message-text img')).toHaveCount(0);
  expect(state.posts.find(r=>r.path==='/api/chat/stream')?.csrf).toBe('csrf-initial');
  await page.screenshot({path:testInfo.outputPath('mobile-chat-mock.png'),fullPage:true});
  state.versionId=newVersionId; await page.reload(); await page.getByRole('button',{name:'本机历史',exact:true}).click(); await page.locator('.history-item').filter({hasText:'如何核对报销资料'}).click();
  await expect(page.getByText('财务助手 · 会话版本 v1')).toBeVisible(); await send(page,'继续核对'); await expect(page.getByText('已完成',{exact:true})).toHaveCount(2);
  expect(state.chatRequests[1].agentVersionId).toBe(versionId); expect(state.chatRequests[1].context).toHaveLength(2);
  await page.getByRole('button',{name:'退出',exact:true}).click(); await expect(page.locator('.message')).toHaveCount(0); state.authenticated=true;await page.reload();
  await expect(page.locator('.message')).toHaveCount(0); await page.getByRole('button',{name:'本机历史',exact:true}).click(); await expect(page.locator('.history-item')).toHaveCount(0);
});

test('partial response persists and startup marks unfinished work interrupted without retry',async({page})=>{
  const state=await mockApi(page,{partial:true,loggedIn:true}); await page.goto('/chat'); await send(page,'中断测试'); await expect(page.getByText('结果未知',{exact:true})).toBeVisible();
  const records=await localRecords(page); expect(records.messages[1].content).toContain('模拟回复');
  await page.evaluate(async()=>{const db=await new Promise<IDBDatabase>(resolve=>{const r=indexedDB.open('workbench-ai-local-v1');r.onsuccess=()=>resolve(r.result);});const tx=db.transaction('messages','readwrite'),s=tx.objectStore('messages'),r=s.getAll();r.onsuccess=()=>r.result.forEach((m:any)=>s.put({...m,status:'streaming'}));await new Promise<void>(resolve=>{tx.oncomplete=()=>resolve();});});
  await page.reload(); await page.getByRole('button',{name:'本机历史',exact:true}).click(); await page.locator('.history-item').filter({hasText:'中断测试'}).click();
  await expect(page.getByText('连接已中断',{exact:true})).toBeVisible(); expect(state.chatRequests).toHaveLength(1);
  await page.getByRole('button',{name:'查询服务器状态'}).click(); await expect(page.getByRole('status').filter({hasText:'状态查询不能恢复回复正文'})).toBeVisible(); expect(state.chatRequests).toHaveLength(1);
});

test('backup ID conflicts reject whole file; explicit foreign copy remaps local IDs',async({page},testInfo)=>{
  await mockApi(page,{loggedIn:true}); await page.goto('/chat'); await send(page,'备份测试'); await expect(page.getByText('已完成',{exact:true})).toBeVisible();
  await page.getByRole('button',{name:'本机历史',exact:true}).click(); await page.getByRole('button',{name:'历史与备份设置'}).click();
  const downloadPromise=page.waitForEvent('download'); await page.getByRole('button',{name:'备份聊天',exact:true}).click();await page.getByRole('dialog',{name:'备份聊天',exact:true}).getByRole('button',{name:'导出备份'}).click(); const download=await downloadPromise; const file=testInfo.outputPath('backup.json');await download.saveAs(file); const backup=JSON.parse(await readFile(file,'utf8'));
  await page.getByLabel('选择 JSON 备份').setInputFiles(file); await expect(page.getByRole('alert')).toContainText('重复，整批未导入'); await expect(page.getByRole('dialog',{name:'历史与备份设置',exact:true})).toContainText('重复，整批未导入'); expect((await localRecords(page)).conversations).toHaveLength(1);
  backup.ownerUserId=otherId;backup.conversations.forEach((c:any)=>{c.userId=otherId;});backup.messages.forEach((m:any)=>{m.userId=otherId;});
  const foreignFile={name:'old-account.json',mimeType:'application/json',buffer:Buffer.from(JSON.stringify(backup))};
  await page.getByLabel('选择 JSON 备份').setInputFiles(foreignFile);
  const copyDialog=page.getByRole('dialog',{name:'复制旧备份到当前账号'});await expect(copyDialog).toContainText('不会恢复旧身份或合并账号');await copyDialog.getByRole('button',{name:'取消'}).click();expect((await localRecords(page)).conversations).toHaveLength(1);
  await page.getByLabel('选择 JSON 备份').setInputFiles(foreignFile);await copyDialog.getByRole('button',{name:'确认复制'}).click();
  await expect(page.getByRole('status')).toContainText('已在本机导入 1 个会话'); const after=await localRecords(page);expect(after.conversations).toHaveLength(2); const copy=after.conversations.find((c:any)=>c.conversationId!==backup.conversations[0].conversationId);expect(copy.userId).toBe(userId); const copyMessages=after.messages.filter((m:any)=>m.conversationId===copy.conversationId);expect(copyMessages.every((m:any)=>m.requestId===null)).toBe(true);expect(copyMessages[0].clientRequestId).toBe(copyMessages[1].clientRequestId);expect(copyMessages[0].clientRequestId).not.toBe(backup.messages[0].clientRequestId);
});

test('admin uses independent password, whitelist models and metadata-only details',async({page},testInfo)=>{
  await page.setViewportSize({width:1440,height:1000});const state=await mockApi(page); await page.goto('/admin'); await page.getByLabel('管理员密码',{exact:true}).fill('test-only-admin'); await page.getByRole('button',{name:'登录后台'}).click(); await expect(page.getByRole('heading',{name:'角色与提示词'})).toBeVisible();
  await page.getByRole('button',{name:'概览',exact:true}).click();await expect(page.getByText('已知输入 / 输出 Token',{exact:true})).toBeVisible();await expect(page.getByText('用量缺失：输入 1 次 / 输出 1 次',{exact:true})).toBeVisible();
  await page.locator('.stats-breakdowns > summary').click();await expect(page.locator('.stats-breakdowns table')).toHaveCount(3);await expect(page.locator('.stats-breakdowns tbody tr')).toHaveCount(6);await expect(page.locator('.stats-breakdowns')).toContainText('2026-11-03');await expect(page.locator('.stats-breakdowns')).toContainText('historical-model');
  expect(state.posts[0].body).toEqual({password:'test-only-admin'});await page.getByRole('button',{name:'助手配置',exact:true}).click(); await page.getByRole('button',{name:'编辑 / 版本'}).click(); await page.getByLabel('系统提示词 · 纯文本预览与编辑').fill('<script>window.adminXss=1</script>只根据已提供资料回答。'); await page.getByRole('button',{name:'保存新版本',exact:true}).click();
  const saved=state.posts.find(r=>r.path.endsWith('/versions')); expect(Object.keys(saved!.body).sort()).toEqual(['description','enabled','model','name','prompt']); expect(saved!.csrf).toBe('csrf-admin'); expect(saved!.body.model).toBe(model);
  await page.getByRole('button',{name:'调用元数据',exact:true}).click(); await page.getByRole('button',{name:'元数据详情'}).click(); await expect(page.getByRole('heading',{name:'请求元数据',exact:true})).toBeVisible(); await expect(page.getByText('MUST_NOT_RENDER_PRIVATE_BODY')).toHaveCount(0); await expect(page.getByText('未提供',{exact:true}).first()).toBeVisible();expect(await page.evaluate(()=>Object.hasOwn(window,'adminXss'))).toBe(false);
  await expect(page.locator('.request-detail-row .editor-collapse')).toHaveAttribute('style',/height: auto/);
  await page.screenshot({path:testInfo.outputPath('admin-metadata-mock.png'),fullPage:true});
});

test('identity change from another tab clears old history before re-identification',async({page})=>{
  const state=await mockApi(page,{loggedIn:true}); await page.goto('/chat'); await send(page,'旧身份的本机内容'); await expect(page.getByText('已完成',{exact:true})).toBeVisible();
  state.authenticated=false;state.userId=otherId;state.csrf='new-identity-csrf';
  await page.evaluate(()=>{const channel=new BroadcastChannel('workbench-identity');channel.postMessage('changed');channel.close();});
  await expect(page.getByRole('heading',{name:'暂时无法登录'})).toBeVisible();await expect(page.locator('.message')).toHaveCount(0);
  state.authenticated=true;await page.reload();await expect(page.locator('.message')).toHaveCount(0);
});

test('Stop during a delayed version preflight prevents a model POST',async({page})=>{
  let release!:()=>void;const gate=new Promise<void>(resolve=>{release=resolve;});const state=await mockApi(page,{loggedIn:true,preflightGate:gate});
  await page.goto('/chat');await send(page,'停止前置检查');await expect.poll(()=>state.versionRequests).toBe(1);await page.getByRole('button',{name:'停止生成'}).click();release();
  await expect(page.getByRole('button',{name:'停止生成'})).toHaveCount(0);expect(state.chatRequests).toHaveLength(0);expect((await localRecords(page)).messages).toHaveLength(0);
});

test('unmount during a delayed version preflight prevents a model POST',async({page})=>{
  let release!:()=>void;const gate=new Promise<void>(resolve=>{release=resolve;});const state=await mockApi(page,{loggedIn:true,preflightGate:gate});
  await page.goto('/chat');await send(page,'身份切换前置检查');await expect.poll(()=>state.versionRequests).toBe(1);state.authenticated=false;state.userId=otherId;
  await page.evaluate(()=>{const channel=new BroadcastChannel('workbench-identity');channel.postMessage('changed');channel.close();});await expect(page.getByRole('heading',{name:'暂时无法登录'})).toBeVisible();release();await page.waitForLoadState('networkidle');expect(state.chatRequests).toHaveLength(0);
});

test('oversized export shows a keep-data error and never starts a download',async({page})=>{
  await mockApi(page,{loggedIn:true});await page.goto('/chat');await send(page,'超限备份测试');await expect(page.getByText('已完成',{exact:true})).toBeVisible();
  await page.evaluate(async()=>{
    const db=await new Promise<IDBDatabase>(resolve=>{const r=indexedDB.open('workbench-ai-local-v1');r.onsuccess=()=>resolve(r.result);});
    const tx=db.transaction(['conversations','messages'],'readwrite'),cs=tx.objectStore('conversations'),ms=tx.objectStore('messages');
    const get=(s:IDBObjectStore)=>new Promise<any[]>(resolve=>{const r=s.getAll();r.onsuccess=()=>resolve(r.result);});const c=(await get(cs))[0],template=await get(ms);ms.clear();
    for(let i=0;i<80;i++){const clientRequestId=crypto.randomUUID(),requestId=crypto.randomUUID();for(let j=0;j<2;j++)ms.put({...template[j],seq:i*2+j,messageId:crypto.randomUUID(),clientRequestId,requestId,content:'x'.repeat(j===0 ? 4000:64000)});}
    cs.put({...c,nextSeq:160});await new Promise<void>(resolve=>{tx.oncomplete=()=>resolve();});
  });
  let downloads=0;page.on('download',()=>{downloads++;});await page.getByRole('button',{name:'本机历史',exact:true}).click();await page.getByRole('button',{name:'历史与备份设置'}).click();await page.getByRole('button',{name:'备份聊天'}).click();await page.getByRole('dialog',{name:'备份聊天',exact:true}).getByRole('button',{name:'导出备份'}).click();
  await expect(page.getByRole('alert')).toContainText('5 MiB');await expect(page.getByRole('alert')).toContainText('不要清空');await expect(page.getByRole('status')).toHaveCount(0);expect(downloads).toBe(0);expect((await localRecords(page)).messages).toHaveLength(160);
});


