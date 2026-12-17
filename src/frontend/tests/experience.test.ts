import 'fake-indexeddb/auto';
import {describe,it,expect} from 'vitest';
import {LocalHistory} from '../src/storage';
import {contextFor} from '../src/api';
const owner={appScope:'experience',userId:'11111111-1111-4111-8111-111111111111'};
const other={...owner,userId:'22222222-2222-4222-8222-222222222222'};
const agent={id:'33333333-3333-4333-8333-333333333333',currentVersionId:'44444444-4444-4444-8444-444444444444',name:'仓管助手'};
describe('history experience',()=>{
 it('renames without rewriting question and restores a deleted conversation only to its owner',async()=>{
  const h=new LocalHistory(crypto.randomUUID()),c=await h.create(owner,agent),turn=await h.appendTurn(owner,c.conversationId,'原问题');
  await h.updateTurn(owner,c.conversationId,turn.clientRequestId,'原回复','succeeded');
  await h.rename(owner,c.conversationId,'盘点核对');
  expect((await h.list(owner))[0].title).toBe('盘点核对');
  const removed=await h.remove(owner,c.conversationId);
  expect(await h.list(owner)).toHaveLength(0);
  await expect(h.restoreDeleted(other,removed)).rejects.toThrow();
  await h.restoreDeleted(owner,removed);
  expect((await h.messages(owner,c.conversationId))[0].content).toBe('原问题');
  expect((await h.list(owner))[0].title).toBe('盘点核对');
 });
 it('persists failure code without making the system fallback a model response',async()=>{
  const h=new LocalHistory(crypto.randomUUID()),c=await h.create(owner,agent),t=await h.appendTurn(owner,c.conversationId,'问题');
  await h.updateTurn(owner,c.conversationId,t.clientRequestId,'','failed',null,'UPSTREAM_UNAVAILABLE');
  const messages=await h.messages(owner,c.conversationId);
  expect(messages[1].errorCode).toBe('UPSTREAM_UNAVAILABLE');expect(messages[1].content).toBe('');expect(contextFor(messages)).toEqual([]);
  const b=await h.export(owner),copy=new LocalHistory(crypto.randomUUID());await copy.import(owner,JSON.stringify(b));
  expect((await copy.messages(owner,c.conversationId))[1].errorCode).toBe('UPSTREAM_UNAVAILABLE');
 });
});
