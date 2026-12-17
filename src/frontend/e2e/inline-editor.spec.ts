import { expect, test, type Page } from '@playwright/test';

async function installFixture(page:Page, configured=true) {
  const model=configured ? 'api-model' : '';
  const agents=Array.from({length:4},(_,i)=>({id:`agent-${i}`,name:`助手 ${i+1}`,description:`助手 ${i+1} 的配置`,currentVersionId:`version-${i}`,version:1,model,enabled:true,prompt:`提示词 ${i+1}`,sourceUrl:'https://github.com/f/awesome-chatgpt-prompts'}));
  const saves:Array<{path:string;body:any}>=[];
  await page.route('**/api/**',async route=>{
    const request=route.request(),path=new URL(request.url()).pathname;
    const json=(body:unknown)=>route.fulfill({json:body});
    if(path==='/api/session') return json({authenticated:true,userId:'editor-user',admin:true,appScope:'inline-editor-test',csrfToken:'editor-csrf',providerMode:configured ? 'responses':'unconfigured',models:configured ? [model]:[]});
    if(path==='/api/admin/agents') return json(agents);
    if(path==='/api/admin/model-stats') return json({total:0,dispatched:0,succeeded:0,failed:0,unknown:0,inputTokens:0,outputTokens:0});
    if(path==='/api/admin/users') return json([]);
    if(path==='/api/admin/model-requests') return json({items:[],total:0,page:0,size:20});
    const agent=agents.find(a=>path===`/api/admin/agents/${a.id}/versions`);
    if(agent) {
      if(request.method()==='POST') { const body=request.postDataJSON();saves.push({path,body});Object.assign(agent,body,{version:agent.version+1});return json({}); }
      return json([{...agent,id:agent.currentVersionId,agentId:agent.id,createdAt:'2026-11-16T00:00:00Z'}]);
    }
    throw new Error(`Unexpected API call: ${request.method()} ${path}`);
  });
  return {saves};
}

for(const width of [390,1280]) test(`editor opens directly below selected card at ${width}px`,async({page})=>{
  await page.setViewportSize({width,height:900});
  const state=await installFixture(page);await page.goto('/admin');
  const entries=page.locator('.admin-agent-entry');
  await expect(entries).toHaveCount(4);
  await entries.nth(0).getByRole('button',{name:'编辑 / 版本'}).click();
  const editor=page.locator('.agent-editor');await expect(editor).toHaveCount(1);
  await expect(entries.nth(0).locator('.agent-editor')).toBeVisible();
  await expect(editor.getByLabel('名称',{exact:true})).toHaveValue('助手 1');
  await expect(editor.getByLabel('系统提示词 · 纯文本预览与编辑')).toHaveValue('提示词 1');
  await expect(entries.nth(0).getByRole('button',{name:'编辑 / 版本'})).toHaveAttribute('aria-expanded','true');
  await expect(entries.nth(0).getByRole('link',{name:'基础配置来源'})).toHaveCount(0);
  await expect.poll(async()=>{const box=await editor.boundingBox(),next=await entries.nth(1).boundingBox();return !!box && !!next && box.y+box.height<=next.y+1;}).toBe(true);
  await entries.nth(2).getByRole('button',{name:'编辑 / 版本'}).click();
  await expect(entries.nth(2).locator('.agent-editor')).toBeVisible();await expect(entries.nth(0).locator('.agent-editor')).toHaveCount(0);await expect(editor).toHaveCount(1);
  await expect(editor.getByLabel('名称',{exact:true})).toHaveValue('助手 3');
  await editor.getByLabel('上传提示词').setInputFiles({name:'prompt.md',mimeType:'text/markdown',buffer:Buffer.from('更新后的系统提示词')});
  await expect(editor.getByLabel('系统提示词 · 纯文本预览与编辑')).toHaveValue('更新后的系统提示词');
  await editor.locator('summary').filter({hasText:'配置版本历史'}).click();await expect(editor.locator('.version-list')).toContainText('v1');
  await editor.getByRole('button',{name:'保存新版本',exact:true}).click();
  await expect(editor).toHaveCount(0);expect(state.saves).toHaveLength(1);expect(state.saves[0].path).toBe('/api/admin/agents/agent-2/versions');expect(state.saves[0].body.prompt).toBe('更新后的系统提示词');
  await page.getByRole('button',{name:'＋ 新建助手'}).click();
  await expect(entries.first()).toHaveAttribute('data-agent-id','new-agent');await expect(editor.getByLabel('名称',{exact:true})).toHaveValue('');
  await editor.getByRole('button',{name:'关闭',exact:true}).click();await expect(editor).toHaveCount(0);await expect(entries).toHaveCount(4);
  expect(await page.evaluate(()=>document.documentElement.scrollWidth<=window.innerWidth)).toBe(true);
});

test('unconfigured API still allows saving assistant instructions',async({page})=>{
  const state=await installFixture(page,false);await page.goto('/admin');
  await expect(page.getByText('待配置 API',{exact:true})).toBeVisible();
  await page.getByRole('button',{name:'编辑 / 版本'}).first().click();
  const editor=page.locator('.agent-editor');
  await expect(editor.getByLabel('白名单模型')).toBeDisabled();await expect(editor.getByLabel('白名单模型')).toContainText('请先配置 API 模型');
  await editor.getByLabel('系统提示词 · 纯文本预览与编辑').fill('先维护提示词');
  await editor.getByRole('button',{name:'保存新版本',exact:true}).click();await expect(editor).toHaveCount(0);
  expect(state.saves[0].body.model).toBe('');expect(state.saves[0].body.prompt).toBe('先维护提示词');
  await expect(page.locator('body')).not.toContainText(/mock|模拟|演示/);
});

 test('unsaved editor changes survive cancelled navigation and show Markdown preview',async({page})=>{
 await installFixture(page);await page.goto('/admin');await page.getByRole('button',{name:'编辑 / 版本'}).first().click();
 await page.getByLabel('系统提示词 · 纯文本预览与编辑').fill('**重要规则**');
 await page.getByText('格式预览',{exact:true}).click();await expect(page.locator('.agent-editor strong')).toHaveText('重要规则');
 await page.getByRole('button',{name:'模型平台配置',exact:true}).click();await page.getByRole('dialog',{name:'放弃未保存的修改'}).getByRole('button',{name:'取消',exact:true}).click();
 await expect(page.getByLabel('系统提示词 · 纯文本预览与编辑')).toHaveValue('**重要规则**');
 });

test('upload button opens actual file chooser inside an inline editor',async({page})=>{
 await installFixture(page);await page.goto('/admin');await page.getByRole('button',{name:'编辑 / 版本'}).nth(2).click();
 const chooser=page.waitForEvent('filechooser',{timeout:5000});await page.getByRole('button',{name:'上传 .md / .txt',exact:true}).click();
 await (await chooser).setFiles({name:'rules.md',mimeType:'text/markdown',buffer:Buffer.from('**上传按钮真实点击**')});
 await expect(page.getByLabel('系统提示词 · 纯文本预览与编辑')).toHaveValue('**上传按钮真实点击**');
});
