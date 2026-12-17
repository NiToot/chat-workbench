import { afterEach, expect, it, vi } from 'vitest';
import { api, ApiError, errorText } from '../src/api';
import type { Session } from '../src/types';
afterEach(()=>{vi.unstubAllGlobals();vi.useRealTimers();});
const session:Session={authenticated:true,userId:'id',csrfToken:'from-server-only',appScope:'test',admin:false,providerMode:'mock',models:['mock-demo']};
it('explains an unavailable model without blaming network connectivity',()=>{
  const message=errorText(new ApiError('UPSTREAM_MODEL_UNAVAILABLE',502));
  expect(message).toContain('当前 SK 分组');expect(message).toContain('模型 ID');expect(message).not.toContain('无法连接');
});
it('uses same-origin credentials and server-issued CSRF on mutations',async()=>{
  const fetcher=vi.fn(async()=>new Response('{}',{status:200}));vi.stubGlobal('fetch',fetcher);
  await api('/api/session',session,'POST',{accessCode:'test-only'});
  const [path,options]=fetcher.mock.calls[0] as unknown as [string,RequestInit];
  expect(path).toBe('/api/session');expect(options.credentials).toBe('same-origin');expect(options.headers).toMatchObject({'X-CSRF-Token':'from-server-only','Content-Type':'application/json'});expect(JSON.parse(options.body as string)).toEqual({accessCode:'test-only'});
});
it('keeps metadata GET requests body-free and token-free',async()=>{
  const fetcher=vi.fn(async()=>new Response('{}',{status:200}));vi.stubGlobal('fetch',fetcher);
  await api('/api/model-requests/request-id',session);
  const options=(fetcher.mock.calls[0] as unknown as [string,RequestInit])[1];expect(options.body).toBeUndefined();expect(options.headers).not.toHaveProperty('X-CSRF-Token');
});
it('does not surface raw upstream error fields or arbitrary error codes',async()=>{
  vi.stubGlobal('fetch',async()=>new Response(JSON.stringify({code:'private upstream body with content',message:'secret question'}),{status:502}));
  let failure:unknown;try{await api('/api/chat/stream',session,'POST',{});}catch(e){failure=e;}
  expect(failure).toBeInstanceOf(ApiError);expect(errorText(failure)).toBe('操作失败（REQUEST_FAILED）。');expect(errorText(failure)).not.toContain('secret');
});
it('bounds GET reads including the response body without replaying requests',async()=>{
 vi.useFakeTimers();
 const fetcher=vi.fn((_path:string,init:RequestInit)=>new Promise<Response>((_resolve,reject)=>{
  init.signal!.addEventListener('abort',()=>reject(new DOMException('aborted','AbortError')));
 }));vi.stubGlobal('fetch',fetcher);
 const result=api('/api/session').catch(e=>e);
 await vi.advanceTimersByTimeAsync(12001);
 expect(await result).toMatchObject({code:'READ_TIMEOUT'});expect(fetcher).toHaveBeenCalledTimes(1);
});
it('honors caller cancellation on reads',async()=>{
 const fetcher=vi.fn((_path:string,init:RequestInit)=>new Promise<Response>((_resolve,reject)=>{
  init.signal!.addEventListener('abort',()=>reject(new DOMException('aborted','AbortError')));
 }));vi.stubGlobal('fetch',fetcher);
 const controller=new AbortController();const result=api('/api/test',null,'GET',undefined,controller.signal).catch(e=>e);
 controller.abort();expect(await result).toMatchObject({name:'AbortError'});expect(fetcher).toHaveBeenCalledTimes(1);
});
