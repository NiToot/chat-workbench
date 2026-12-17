import {describe,it,expect} from 'vitest';
import {DraftStore,failureText,purposeFor,historyGroup} from '../src/chatExperience';
import {loginEnvironment} from '../src/authEnvironment';
describe('chat experience contracts',()=>{
 it('explains upstream timeout separately from client disconnection',()=>{
  expect(failureText({status:'unknown',errorCode:'UPSTREAM_TIMEOUT'})).toContain('响应超时');
  expect(failureText({status:'unknown',errorCode:'CLIENT_DISCONNECTED'})).toContain('浏览器');
 });
 it('keeps drafts separate across accounts and assistants, including unavailable storage',()=>{
  const data=new Map<string,string>();const storage={getItem:(k:string)=>data.get(k)??null,setItem:(k:string,v:string)=>{data.set(k,v);},removeItem:(k:string)=>{data.delete(k);}};
  const a=new DraftStore({appScope:'a',userId:'one'},storage),b=new DraftStore({appScope:'a',userId:'two'},storage);
  expect(a.write('agent:1','未发问题')).toBe(true);expect(a.read('agent:2')).toBe('');expect(b.read('agent:1')).toBe('');expect(a.read('agent:1')).toBe('未发问题');
  const unavailable=new DraftStore({appScope:'a',userId:'one'},null);expect(unavailable.write('a','临时草稿')).toBe(false);expect(unavailable.read('a')).toBe('临时草稿');
 });
 it('distinguishes failed, interrupted and uncertain outcomes without claiming a saved reply',()=>{
  expect(failureText({status:'failed',errorCode:'UPSTREAM_UNAVAILABLE'})).toContain('本次未获得回复');
  expect(failureText({status:'unknown',errorCode:'UPSTREAM_UNAVAILABLE'})).toContain('无法确认');
  expect(failureText({status:'interrupted',content:'部分回复'})).toContain('尚未完成');
 });
 it('shows purpose rather than source and groups pinned history first',()=>{
  expect(purposeFor({name:'开发助手',description:'基于开源 Backend Architect，来源：https://github.com/test'})).toBe('协助代码分析、接口设计和故障排查。');
  expect(historyGroup({pinned:true,updatedAt:new Date().toISOString()})).toBe('置顶');
 });
 it('does not mistake desktop WeChat for mobile',()=>{
  expect(loginEnvironment('Windows NT 10.0 MicroMessenger/4.0')).toBe('desktop');
  expect(loginEnvironment('iPhone Mobile MicroMessenger/8.0')).toBe('wechat-mobile');
  expect(loginEnvironment('Android Chrome')).toBe('external-mobile');
 });
});
