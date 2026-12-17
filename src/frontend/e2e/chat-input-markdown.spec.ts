import { expect, test, type Page } from '@playwright/test';

// Only the external API is replaced; exercise the real UI, SSE consumer and IndexedDB.
const agentId='33333333-3333-4333-8333-333333333333';
const versionId='44444444-4444-4444-8444-444444444444';
const requestId='66666666-6666-4666-8666-666666666666';
const reply='我是**智能工作助手**。\n\n- **排查故障**：分析日志\n- *修改代码*：保留原始数据\n\n> 请核对结果\n\n| 名称 | 状态 |\n| --- | --- |\n| 接口 | 正常 |\n\n```java\nString value = "'+'x'.repeat(140)+'";\n```\n\n[文档](https://example.com/docs)\n\n<img src="https://example.com/track" onerror="window.markdownXss=1">\n\n[危险链接](javascript:alert(1))\n\n![外部图片](https://example.com/track.png)';
async function beforeInput(page:Page,init:Pick<InputEventInit,'inputType'|'isComposing'|'bubbles'|'cancelable'|'data'>) {
  // dispatchEvent('beforeinput') in Playwright creates a generic Event and loses
  // inputType/isComposing. Use the browser's actual InputEvent constructor.
  await page.getByLabel('输入问题').evaluate((el,options)=>el.dispatchEvent(new InputEvent('beforeinput',options)),init);
}
async function setup(page:Page) {
  page.on('pageerror',error=>console.error('Browser error:',error.message));
  page.on('requestfailed',request=>console.error('Browser load failed:',new URL(request.url()).pathname,request.failure()?.errorText));
  const requests:Array<{question:string;context:Array<{content:string}>}>=[];
  await page.route('**/api/**',async route=>{
    const path=new URL(route.request().url()).pathname;
    const json=(value:unknown)=>route.fulfill({contentType:'application/json',body:JSON.stringify(value)});
    if(path==='/api/session') return json({authenticated:true,admin:false,userId:'11111111-1111-4111-8111-111111111111',csrfToken:'test-csrf',appScope:'input-markdown-e2e',providerMode:'responses',models:['test-model']});
    if(path==='/api/agents') return json([{id:agentId,name:'开发助手',description:'代码与接口',enabled:true,currentVersionId:versionId,version:1,model:'test-model'}]);
    if(path.includes('/versions/')) return json({id:versionId,agentId,name:'开发助手',version:1,available:true,model:'test-model'});
    if(path==='/api/chat/stream') {
      requests.push(route.request().postDataJSON());
      return route.fulfill({contentType:'text/event-stream',body:`event: accepted\ndata: ${JSON.stringify({requestId})}\n\nevent: delta\ndata: ${JSON.stringify({text:reply})}\n\nevent: completed\ndata: ${JSON.stringify({requestId,status:'succeeded',inputTokens:null,outputTokens:null})}\n\n`});
    }
    return route.fulfill({status:404,body:'Not found'});
  });
  await page.goto('/chat');
  await expect(page.getByLabel('输入问题')).toBeEnabled();
  return requests;
}

for(const width of [390,1440]) test(`Enter submits exactly once and Shift+Enter preserves a newline at ${width}px`,async({page})=>{
  await page.setViewportSize({width,height:844});
  const requests=await setup(page),input=page.getByLabel('输入问题');
  await input.fill('第一行');await input.press('Shift+Enter');await input.press('a');
  await expect(input).toHaveValue('第一行\na');expect(requests).toHaveLength(0);
  await input.press('Enter');
  await expect.poll(()=>requests.length).toBe(1);
  expect(requests[0].question).toBe('第一行\na');
  await expect(input).toBeEnabled();await expect(input).toHaveValue('');
  await input.press('Enter');expect(requests).toHaveLength(1);
});

test('Chinese composition and Safari confirming Enter never submit; next intentional Enter does',async({page})=>{
  const requests=await setup(page),input=page.getByLabel('输入问题');
  await input.fill('选词之前');
  await input.dispatchEvent('compositionstart');
  await input.dispatchEvent('keydown',{key:'Enter',code:'Enter',keyCode:13,isComposing:true,bubbles:true});
  await beforeInput(page,{inputType:'insertLineBreak',isComposing:true,bubbles:true,cancelable:true});
  await input.dispatchEvent('compositionend',{data:'中文'});
  // Safari may report compositionend before the same confirming keydown.
  await input.dispatchEvent('keydown',{key:'Enter',keyCode:229,isComposing:false,bubbles:true});
  await input.dispatchEvent('keyup',{key:'Enter',keyCode:229,bubbles:true});
  await page.waitForTimeout(150);
  expect(requests).toHaveLength(0);await expect(input).toHaveValue('选词之前');
  await input.fill('确认后的中文');await input.press('Enter');
  await expect.poll(()=>requests.length).toBe(1);
  expect(requests[0].question).toBe('确认后的中文');
});

test('mobile beforeinput sends once, ignores noncancelable events and retains explicit newline and pasted text',async({page})=>{
  const requests=await setup(page),input=page.getByLabel('输入问题');
  await expect(input).toHaveAttribute('enterkeyhint','send');
  await input.fill('前半后半');await input.evaluate((el:HTMLTextAreaElement)=>el.setSelectionRange(2,2));
  await page.getByRole('button',{name:'换行',exact:true}).click();
  await expect(input).toHaveValue('前半\n后半');expect(requests).toHaveLength(0);
  await input.fill('粘贴第一行\n粘贴第二行');
  await input.dispatchEvent('input',{inputType:'insertFromPaste',data:'粘贴第一行\n粘贴第二行',bubbles:true});
  await beforeInput(page,{inputType:'insertLineBreak',isComposing:false,bubbles:true,cancelable:false});
  expect(requests).toHaveLength(0);
  await input.dispatchEvent('keydown',{key:'Unidentified',keyCode:229,bubbles:true});
  await beforeInput(page,{inputType:'insertLineBreak',isComposing:false,bubbles:true,cancelable:true});
  await beforeInput(page,{inputType:'insertLineBreak',isComposing:false,bubbles:true,cancelable:true});
  await expect.poll(()=>requests.length).toBe(1);
  expect(requests[0].question).toBe('粘贴第一行\n粘贴第二行');
});

test('streamed incomplete Markdown becomes formatted without changing saved content',async({page})=>{
  // A controllable byte stream isolates the external provider while exercising
  // real fetch Response/ReadableStream, SSE parsing and incremental UI updates.
  await page.addInitScript(()=>{
    const original=window.fetch;
    window.fetch=async function(resource,init) {
      if(String(resource)==='/api/chat/stream') {
        const body=new ReadableStream<Uint8Array>({start(controller){(window as any).__replyStream=controller;}});
        return new Response(body,{headers:{'Content-Type':'text/event-stream'}});
      }
      return original.call(this,resource,init);
    };
  });
  await setup(page);await page.getByLabel('输入问题').fill('流式格式');await page.getByRole('button',{name:'发送',exact:false}).click();
  await expect.poll(()=>page.evaluate(()=>!!(window as any).__replyStream)).toBe(true);
  async function chunk(event:string,data:unknown) {
    await page.evaluate(({event,data})=>(window as any).__replyStream.enqueue(new TextEncoder().encode(`event: ${event}\ndata: ${JSON.stringify(data)}\n\n`)),{event,data});
  }
  await chunk('accepted',{requestId});await chunk('delta',{text:'**第一段'});
  await expect(page.locator('.message.assistant .message-text')).toContainText('第一段');
  await chunk('delta',{text:'**\n\n```java\nint a = 1;'});
  await expect(page.locator('.message.assistant strong')).toHaveText('第一段');
  await expect(page.locator('.message.assistant pre')).toContainText('int a = 1;');
  await chunk('delta',{text:'\n```\n\n- **完成**'});await chunk('completed',{requestId,status:'succeeded',inputTokens:null,outputTokens:null});
  await page.evaluate(()=>(window as any).__replyStream.close());
  await expect(page.locator('.message.assistant li strong')).toHaveText('完成');
  await expect(page.getByLabel('输入问题')).toBeEnabled();
  await page.reload();await page.getByRole('button',{name:'本机历史',exact:true}).click();await page.locator('.history-item').first().click();
  await expect(page.locator('.message.assistant pre')).toContainText('int a = 1;');
});

test('button and modifier shortcuts use the same send validation; held Enter does not send',async({page})=>{
  const requests=await setup(page),input=page.getByLabel('输入问题');
  await input.fill('长按');await input.dispatchEvent('keydown',{key:'Enter',repeat:true,bubbles:true});
  expect(requests).toHaveLength(0);
  for(const [index,key] of ['Control+Enter','Meta+Enter','button'].entries()) {
    await input.fill(`消息${index}`);
    if(key==='button') await page.getByRole('button',{name:'发送',exact:false}).click();else await input.press(key);
    await expect.poll(()=>requests.length).toBe(index+1);await expect(input).toBeEnabled();
    expect(requests[index].question).toBe(`消息${index}`);
  }
});

test('code blocks render when legacy engines reject RegExp lookbehind constructors',async({page})=>{
  await page.addInitScript(()=>{
    const native=window.RegExp;
    const check=(args:any[])=>{if(/\(\?<([=!])/.test(String(args[0])))throw new SyntaxError('Lookbehind unsupported in compatibility test');};
    window.RegExp=new Proxy(native,{
      construct(target,args){check(args);return Reflect.construct(target,args);},
      apply(target,thisArg,args){check(args);return Reflect.apply(target,thisArg,args);},
    });
  });
  const errors:string[]=[];page.on('pageerror',e=>errors.push(e.message));
  await setup(page);await page.getByLabel('输入问题').fill('代码兼容');await page.getByRole('button',{name:'发送',exact:false}).click();
  await expect(page.locator('.message.assistant pre')).toContainText('String value');
  expect(errors).toEqual([]);
});

for(const width of [320,390,1440]) test(`Markdown is formatted safely, preserves raw history and fits ${width}px`,async({page},testInfo)=>{
  // Windows WebKit dev cold-start alone can take ~24s. This flow also sends twice,
  // screenshots, reloads and restores IndexedDB history; retain every step's timeout.
  if(process.platform==='win32' && process.env.CHAT_COMPAT_DEV==='1' && testInfo.project.name==='WebKit') test.setTimeout(120000);
  await page.setViewportSize({width,height:844});
  const external:string[]=[];page.on('request',r=>{if(r.url().startsWith('https://example.com/'))external.push(r.url());});
  const requests=await setup(page),input=page.getByLabel('输入问题');
  await input.fill('**用户原文**');await page.getByRole('button',{name:'发送',exact:false}).click();
  const answer=page.locator('.message.assistant .message-text');
  await expect(answer.locator('strong').first()).toHaveText('智能工作助手');
  await expect(answer.locator('li')).toHaveCount(2);await expect(answer.locator('table')).toHaveCount(1);
  await expect(answer.locator('blockquote')).toContainText('请核对结果');await expect(answer.locator('pre')).toContainText('String value');
  await expect(answer.locator('a[href="https://example.com/docs"]')).toBeVisible();
  await expect(answer.locator('script,img,iframe,a[href^="javascript:"]')).toHaveCount(0);
  expect(await page.evaluate(()=>Object.hasOwn(window,'markdownXss'))).toBe(false);expect(external).toEqual([]);
  await expect(page.locator('.message.user .message-text')).toHaveText('**用户原文**');
  expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true);
  expect(await answer.evaluate(el=>el.scrollWidth<=el.clientWidth+1)).toBe(true);
  await page.screenshot({path:testInfo.outputPath(`markdown-${width}.png`),fullPage:true});
  await expect(input).toBeEnabled();await input.fill('继续');await page.getByRole('button',{name:'发送',exact:false}).click();
  await expect.poll(()=>requests.length).toBe(2);expect(requests[1].context[1].content).toBe(reply);
  await expect(input).toBeEnabled();await page.reload();
  if(width<=768) await page.getByRole('button',{name:'本机历史',exact:true}).click();
  await page.locator('.history-item').first().click();
  await expect(page.locator('.message.assistant strong').first()).toHaveText('智能工作助手');
});
