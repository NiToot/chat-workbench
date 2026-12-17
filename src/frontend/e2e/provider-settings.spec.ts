import { expect, test, type Page } from '@playwright/test';

async function setup(page:Page,empty=false) {
  let config={mode:'responses',endpoint:empty?'':'https://primary.example/v1/responses',model:empty?'':'test-model',keyConfigured:!empty,revision:1,backups:empty?[]:[{id:'backup-a',endpoint:'https://a.example/v1/responses',keyConfigured:true},{id:'backup-b',endpoint:'https://b.example/v1/responses',keyConfigured:true}]};
  const saves:any[]=[],tests:string[]=[];
  const identity={admin:true,csrfToken:'test-csrf',reads:0};
  await page.route('**/api/**',async route=>{
    const req=route.request(),url=new URL(req.url());
    const json=(body:unknown)=>route.fulfill({contentType:'application/json',body:JSON.stringify(body)});
    if(url.pathname==='/api/session') {identity.reads++;return json({authenticated:false,admin:identity.admin,csrfToken:identity.csrfToken,appScope:'provider-ui-test',providerMode:'responses',models:config.model?[config.model]:[]});}
    if(url.pathname==='/api/admin/provider') {
      if(req.method()==='PUT') {
        const body=req.postDataJSON();saves.push(body);
        config={...body,keyConfigured:true,revision:config.revision+1,backups:body.backups.map((b:any,index:number)=>({id:b.id || `new-${index}`,endpoint:b.endpoint,keyConfigured:true}))};
        delete (config as any).apiKey;
      }
      return json(config);
    }
    if(url.pathname==='/api/admin/provider/test') {tests.push(url.searchParams.get('route')!);return json({ok:true,model:config.model,revision:config.revision,route:tests.at(-1)});}
    if(url.pathname==='/api/admin/model-stats') return json({total:0,dispatched:0,succeeded:0,failed:0,unknown:0,inputTokens:null,outputTokens:null,inputUsageMissingCount:0,outputUsageMissingCount:0,byDay:[],byAgent:[],byModel:[]});
    if(url.pathname==='/api/admin/model-requests') return json({items:[],total:0,page:0,size:20});
    return json([]);
  });
  await page.goto('/admin');
  await page.getByRole('button',{name:'模型平台配置',exact:true}).click();
  await expect(page.getByRole('heading',{name:'主用接口',exact:true})).toBeVisible();
  return {saves,tests,identity};
}

test('returning to a visible tab retains provider selection and unsaved inputs',async({page})=>{
  const state=await setup(page);
  await page.getByLabel('模型名称').fill('unsaved-model');
  await page.getByLabel('SK 密钥',{exact:true}).fill('test-only-unsaved-secret');
  const reads=state.identity.reads;
  await page.evaluate(()=>document.dispatchEvent(new Event('visibilitychange')));
  await expect.poll(()=>state.identity.reads).toBeGreaterThan(reads);
  await page.waitForLoadState('networkidle');
  await expect(page.getByRole('button',{name:'模型平台配置',exact:true})).toHaveAttribute('aria-current','page');
  await expect(page.getByLabel('模型名称')).toHaveValue('unsaved-model');
  await expect(page.getByLabel('SK 密钥',{exact:true})).toHaveValue('test-only-unsaved-secret');
  const stored=await page.evaluate(()=>JSON.stringify({local:{...localStorage},session:{...sessionStorage}}));
  expect(stored).not.toContain('test-only-unsaved-secret');
  expect(state.saves).toHaveLength(0);
});

test('admin selection survives reload and navigation back from the workbench',async({page})=>{
  await setup(page);
  await page.reload();
  await expect(page.getByRole('heading',{name:'主用接口',exact:true})).toBeVisible();
  await page.getByRole('link',{name:'工作台',exact:true}).click();
  await page.goto('/admin');
  await expect(page.getByRole('heading',{name:'主用接口',exact:true})).toBeVisible();
  await page.getByRole('button',{name:'用户标识',exact:true}).click();
  await page.reload();
  await expect(page.getByRole('button',{name:'用户标识',exact:true})).toHaveAttribute('aria-current','page');
});

test('returning after admin expiry clears the secret form and shows login',async({page})=>{
  const state=await setup(page);
  await page.getByLabel('SK 密钥',{exact:true}).fill('test-only-expired-secret');
  state.identity.admin=false;
  await page.evaluate(()=>document.dispatchEvent(new Event('visibilitychange')));
  await expect(page.getByLabel('管理员密码',{exact:true})).toBeVisible();
  await expect(page.getByLabel('SK 密钥',{exact:true})).toHaveCount(0);
});

test('provider saves ordered backups, fixed protocol, and clears all key inputs',async({page})=>{
  const state=await setup(page);
  await expect(page.getByLabel('调用模式')).toHaveCount(0);
  await expect(page.getByText(/模拟|mock/)).toHaveCount(0);
  await page.getByRole('button',{name:'上移备用 2',exact:true}).click();
  await expect(page.getByLabel('备用 1 API 地址',{exact:true})).toHaveValue('https://b.example/v1/responses');
  await page.getByRole('button',{name:'删除备用 2',exact:true}).click();
  await page.getByRole('button',{name:/添加备用接口/}).click();
  await page.getByLabel('备用 2 API 地址',{exact:true}).fill('https://new.example/v1/responses');
  await expect(page.getByRole('button',{name:'测试备用 2',exact:true})).toBeDisabled();
  await page.getByLabel('备用 2 SK 密钥',{exact:true}).fill('test-only-new-key');
  await page.getByLabel('SK 密钥',{exact:true}).fill('test-only-primary-key');
  await page.getByRole('button',{name:'保存平台配置',exact:true}).click();
  await expect(page.locator('.admin-section .banner.notice[role=status]')).toContainText('配置已保存并生效');
  expect(state.saves).toHaveLength(1);
  expect(state.saves[0]).toMatchObject({mode:'responses',apiKey:'test-only-primary-key',backups:[{id:'backup-b',endpoint:'https://b.example/v1/responses',apiKey:''},{endpoint:'https://new.example/v1/responses',apiKey:'test-only-new-key'}]});
  expect(state.saves[0].backups[1]).not.toHaveProperty('id');
  await expect(page.locator('input[type=password]')).toHaveCount(3);
  for(const input of await page.locator('input[type=password]').all()) await expect(input).toHaveValue('');
  await page.getByRole('button',{name:'保存平台配置',exact:true}).click();
  await expect.poll(()=>state.saves.length).toBe(2);
  expect(state.saves[1].backups.map((b:any)=>b.apiKey)).toEqual(['','']);
});

test('each saved route is tested independently and edits are disclosed',async({page})=>{
  const state=await setup(page);
  await page.getByLabel('API 地址',{exact:true}).fill('https://edited.example/v1/responses');
  await expect(page.getByRole('button',{name:'测试主用接口',exact:true})).toBeDisabled();
  await page.getByRole('button',{name:'保存平台配置',exact:true}).click();
  await page.getByRole('button',{name:'测试主用接口',exact:true}).click();
  await expect(page.locator('.admin-section .banner.notice[role=status]')).toContainText('主用接口连接测试成功');
  await page.getByRole('button',{name:'测试备用 1',exact:true}).click();
  await expect(page.locator('.admin-section .banner.notice[role=status]')).toContainText('备用接口 1连接测试成功');
  await page.getByRole('button',{name:'测试备用 2',exact:true}).click();
  await expect(page.locator('.admin-section .banner.notice[role=status]')).toContainText('备用接口 2连接测试成功');
  expect(state.tests).toEqual(['primary','backup-a','backup-b']);
  expect(state.saves).toHaveLength(1);
});

test('empty provider is not connected, new keys required, and at most four backups',async({page})=>{
  const state=await setup(page,true);
  await expect(page.getByText('未配置完整',{exact:true})).toBeVisible();
  await expect(page.getByRole('button',{name:'测试主用接口',exact:true})).toBeDisabled();
  await page.getByLabel('模型名称',{exact:true}).fill('test-model');
  await page.getByLabel('API 地址',{exact:true}).fill('https://primary.example/v1/responses');
  await page.getByRole('button',{name:'保存平台配置',exact:true}).click();
  expect(state.saves).toHaveLength(0);
  for(let i=0;i<4;i++) await page.getByRole('button',{name:/添加备用接口/}).click();
  await expect(page.getByRole('button',{name:/添加备用接口/})).toBeDisabled();
  await expect(page.getByTestId('backup-route')).toHaveCount(4);
  await expect(page.getByLabel('备用 1 SK 密钥',{exact:true})).toHaveAttribute('required','');
  await page.getByRole('button',{name:'删除备用 1',exact:true}).click();
  await expect(page.getByRole('button',{name:/添加备用接口/})).toBeEnabled();
});

test('provider accepts a base URL for both primary and backup routes',async({page})=>{
  const state=await setup(page);
  await page.getByLabel('API 地址',{exact:true}).fill('https://gateway.example');
  await page.getByLabel('备用 1 API 地址',{exact:true}).fill('https://backup.example/v1/');
  await page.getByRole('button',{name:'保存平台配置',exact:true}).click();
  await expect(page.locator('.admin-section .banner.notice[role=status]')).toContainText('配置已保存');
  expect(state.saves[0].endpoint).toBe('https://gateway.example');
  expect(state.saves[0].backups[0].endpoint).toBe('https://backup.example/v1/');
  await expect(page.getByText('实际请求地址：https://gateway.example/responses',{exact:true})).toBeVisible();
  await expect(page.getByText('实际请求地址：https://backup.example/v1/responses',{exact:true})).toBeVisible();
});
