import {test,expect,type Page} from '@playwright/test';

const uid='11111111-1111-4111-8111-111111111111',aid='33333333-3333-4333-8333-333333333333',vid='44444444-4444-4444-8444-444444444444';
const cid='55555555-5555-4555-8555-555555555555',bid='66666666-6666-4666-8666-666666666666';
async function setup(page:Page,seedHistory=true){
 page.on('pageerror',error=>{throw error;});
 const state={remaining:9,fail:false,gate:undefined as Promise<void>|undefined};
 await page.route('**/api/**',async route=>{
  const path=new URL(route.request().url()).pathname;
  if(path==='/api/session'){
   await state.gate;
   if(state.fail)return route.fulfill({status:503,json:{code:'UNAVAILABLE'}});
   return route.fulfill({json:{authenticated:true,userId:uid,authMethod:'guest',admin:false,csrfToken:'test',appScope:'controls-test',providerMode:'responses',models:['test-model'],wechatConfigured:false,trial:{enabled:true,limit:10,used:10-state.remaining,remaining:state.remaining,held:0,reserved:0,canChat:state.remaining>0}}});
  }
  if(path==='/api/agents')return route.fulfill({json:[{id:aid,currentVersionId:vid,name:'仓管助手',description:'库存核对',enabled:true,version:1,model:'test-model'},{id:bid,currentVersionId:vid,name:'开发助手',description:'代码分析',enabled:true,version:1,model:'test-model'}]});
  return route.fulfill({status:404,json:{code:'NOT_FOUND'}});
 });
 await page.goto('/chat');await expect(page.getByLabel('输入问题')).toBeEnabled();
 if(!seedHistory)return state;
 await page.evaluate(async({uid,aid,vid,cid})=>{
  const db=await new Promise<IDBDatabase>((resolve,reject)=>{const r=indexedDB.open('workbench-ai-local-v1');r.onsuccess=()=>resolve(r.result);r.onerror=()=>reject(r.error);});
  const tx=db.transaction('conversations','readwrite'),at=new Date().toISOString();
  tx.objectStore('conversations').add({appScope:'controls-test',userId:uid,conversationId:cid,agentId:aid,agentVersionId:vid,agentNameSnapshot:'仓管助手',title:'库存核对',status:'active',createdAt:at,updatedAt:at,nextSeq:0});
  await new Promise<void>((resolve,reject)=>{tx.oncomplete=()=>resolve();tx.onerror=()=>reject(tx.error);});db.close();
 },{uid,aid,vid,cid});
 await page.reload();await expect(page.getByLabel('输入问题')).toBeEnabled();return state;
}
async function openHistory(page:Page){const button=page.getByRole('button',{name:'本机历史',exact:true});if(await button.isVisible())await button.click();}

test('quota query acknowledges unchanged quota, updates it, and recovers after failure without resetting usage',async({page})=>{
 const state=await setup(page,false);let release!:()=>void;state.gate=new Promise<void>(resolve=>{release=resolve;});
 await page.getByRole('button',{name:'查询剩余次数'}).click();
 await expect(page.getByRole('button',{name:'查询中…'})).toBeDisabled();release();state.gate=undefined;
 await expect(page.locator('.trial-panel [role=status]')).toContainText('剩余 9 轮');
 state.remaining=8;await page.getByRole('button',{name:'查询剩余次数'}).click();await expect(page.locator('.trial-panel strong')).toContainText('8 / 10');
 state.fail=true;await page.getByRole('button',{name:'查询剩余次数'}).click();await expect(page.locator('.trial-panel [role=alert]')).toBeVisible();await expect(page.locator('.trial-panel strong')).toContainText('8 / 10');
 state.fail=false;await page.getByRole('button',{name:'查询剩余次数'}).click();await expect(page.locator('.trial-panel [role=alert]')).toHaveCount(0);await expect(page.getByLabel('输入问题')).toBeEnabled();
});

test('quota query after reload preserves existing conversations and used rounds',async({page})=>{
 await setup(page);await page.getByRole('button',{name:'查询剩余次数'}).click();
 await expect(page.locator('.trial-panel [role=status]')).toContainText('剩余 9 轮');
 await openHistory(page);await expect(page.locator('.history-item')).toContainText('库存核对');
});

for(const width of [320,390,1440]){
 test(`rename and clear dialogs are centered, cancellable and collapse actions at ${width}px`,async({page},testInfo)=>{
  await page.setViewportSize({width,height:900});await setup(page);await openHistory(page);
  await page.getByRole('button',{name:'会话操作：库存核对',exact:true}).click();await page.getByRole('button',{name:'重命名会话：库存核对',exact:true}).click();
  const dialog=page.getByRole('dialog',{name:'重命名会话',exact:true});await expect(dialog).toBeVisible();
  await expect(page.locator('.history-row.revealed')).toHaveCount(0);
  const box=(await dialog.boundingBox())!;expect(Math.abs(box.x+box.width/2-width/2)).toBeLessThan(3);expect(Math.abs(box.y+box.height/2-450)).toBeLessThan(3);expect(box.x).toBeGreaterThanOrEqual(12);
  const input=dialog.getByLabel('会话名称');await expect(input).toBeFocused();await input.fill('   ');await expect(dialog.getByRole('button',{name:'保存'})).toBeDisabled();
  await input.fill('月末盘点');await input.dispatchEvent('compositionstart');await input.press('Enter');await expect(dialog).toBeVisible();await input.dispatchEvent('compositionend');
  await page.screenshot({path:testInfo.outputPath(`rename-${width}.png`)});
  await dialog.getByRole('button',{name:'保存'}).click();await expect(dialog).not.toBeVisible();await expect(page.locator('.history-item').filter({hasText:'月末盘点'})).toBeVisible();
  await page.getByRole('button',{name:'会话操作：月末盘点',exact:true}).click();await page.getByRole('button',{name:'重命名会话：月末盘点',exact:true}).click();await dialog.getByLabel('会话名称').fill('不保存');await page.keyboard.press('Escape');
  await expect(dialog).not.toBeVisible();await expect(page.locator('.history-row.revealed')).toHaveCount(0);await expect(page.locator('.history-item')).toContainText('月末盘点');await expect(page.getByRole('button',{name:'会话操作：月末盘点'})).toBeFocused();
  await page.getByRole('button',{name:'历史与备份设置'}).click();await expect(page.getByText('高级恢复选项')).toHaveCount(0);
  await page.getByRole('button',{name:'清空当前账号本机历史'}).click();const clear=page.getByRole('dialog',{name:'清空本机历史'});await expect(clear).toBeVisible();await expect(clear.getByRole('button',{name:'取消'})).toBeFocused();
  await clear.getByRole('button',{name:'取消'}).click();await expect(page.locator('.history-item')).toHaveCount(1);
  await page.getByRole('button',{name:'清空当前账号本机历史'}).click();await page.getByRole('dialog',{name:'清空本机历史',exact:true}).getByRole('button',{name:'确认清空'}).click();await expect(page.locator('.history-item')).toHaveCount(0);await expect(page.getByRole('button',{name:width<=768?'本机历史':'历史与备份设置',exact:true})).toBeFocused();
 });
 test(`assistant menu supports selection, outside click and keyboard without losing drafts at ${width}px`,async({page},testInfo)=>{
  await page.setViewportSize({width,height:900});await setup(page);await page.getByLabel('输入问题').fill('仓管草稿');
  const trigger=page.getByRole('combobox',{name:'当前助手'});await trigger.click();const menu=page.getByRole('listbox',{name:'选择助手'});await expect(menu).toBeVisible();
  const box=(await menu.boundingBox())!;expect(box.x).toBeGreaterThanOrEqual(0);expect(box.x+box.width).toBeLessThanOrEqual(width);
  await page.screenshot({path:testInfo.outputPath(`assistants-${width}.png`)});
  await page.getByRole('option',{name:'开发助手',exact:true}).click();await expect(menu).not.toBeVisible();await expect(trigger).toContainText('开发助手');await expect(page.getByLabel('输入问题')).toHaveValue('');
  await trigger.press('ArrowUp');await page.keyboard.press('Home');await page.keyboard.press('Enter');await expect(trigger).toContainText('仓管助手');await expect(page.getByLabel('输入问题')).toHaveValue('仓管草稿');
  await trigger.click();await page.getByLabel('输入问题').click();await expect(menu).not.toBeVisible();
  await trigger.click();await page.keyboard.press('Escape');await expect(menu).not.toBeVisible();await expect(trigger).toBeFocused();
 });
}
