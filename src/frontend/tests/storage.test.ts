import 'fake-indexeddb/auto';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { BACKUP_LIMIT, LocalHistory, StorageError, serializeBackup, validateBackup } from '../src/storage';

const owner = { appScope: 'test-app', userId: '11111111-1111-4111-8111-111111111111' };
const other = { ...owner, userId: '22222222-2222-4222-8222-222222222222' };
const agent = { id: '33333333-3333-4333-8333-333333333333', name: '财务助手', currentVersionId: '44444444-4444-4444-8444-444444444444', version: 1 };
let history: LocalHistory;
beforeEach(() => { history = new LocalHistory(`test-${crypto.randomUUID()}`); });
async function sample() {
  const conversation = await history.create(owner, agent);
  const turn = await history.appendTurn(owner, conversation.conversationId, '你好');
  await history.updateTurn(owner, conversation.conversationId, turn.clientRequestId, '答复', 'succeeded', crypto.randomUUID());
  return { conversation, turn, backup: await history.export(owner) };
}

describe('partitioned local history', () => {
  it('persists pin order and carries pins through validated backup import',async()=>{
    const {conversation}=await sample();await history.create(owner,agent);
    await history.setPinned(owner,conversation.conversationId,true);
    expect((await history.list(owner))[0]).toMatchObject({conversationId:conversation.conversationId,pinned:true});
    await expect(history.setPinned(other,conversation.conversationId,false)).rejects.toThrow('会话不存在');
    const backup=await history.export(owner),target=new LocalHistory(`pin-${crypto.randomUUID()}`);
    await target.import(owner,serializeBackup(backup,owner));expect((await target.list(owner))[0].pinned).toBe(true);
    await history.setPinned(owner,conversation.conversationId,false);expect((await history.list(owner)).every(c=>!c.pinned)).toBe(true);
    (backup.conversations[0] as any).pinned='yes';expect(()=>validateBackup(JSON.stringify(backup),owner)).toThrow();
  });
  it('deletes one conversation and its messages without touching other conversations or owners',async()=>{
    const {conversation}=await sample();
    const keep=await history.create(owner,agent);await history.appendTurn(owner,keep.conversationId,'keep');
    const foreign=await history.create(other,agent);await history.appendTurn(other,foreign.conversationId,'foreign');
    await history.remove(owner,conversation.conversationId);
    expect(await history.messages(owner,conversation.conversationId)).toEqual([]);
    expect((await history.list(owner)).map(c=>c.conversationId)).toEqual([keep.conversationId]);
    expect(await history.messages(owner,keep.conversationId)).toHaveLength(2);
    expect(await history.messages(other,foreign.conversationId)).toHaveLength(2);
  });
  it('rejects deletion from another partition',async()=>{
    const {conversation}=await sample();
    await expect(history.remove(other,conversation.conversationId)).rejects.toThrow('会话不存在');
    expect(await history.messages(owner,conversation.conversationId)).toHaveLength(2);
  });
  it('does not delete a conversation still generating in another tab',async()=>{
    const c=await history.create(owner,agent);await history.appendTurn(owner,c.conversationId,'active');
    await expect(history.remove(owner,c.conversationId)).rejects.toThrow('仍在生成');
    expect(await history.list(owner)).toHaveLength(1);expect(await history.messages(owner,c.conversationId)).toHaveLength(2);
  });
  it('shares a submission ID across the pair and allocates sequences transactionally', async () => {
    const { conversation, turn } = await sample();
    const messages = await history.messages(owner, conversation.conversationId);
    expect(messages.map(m => m.seq)).toEqual([0, 1]);
    expect(messages.map(m => m.clientRequestId)).toEqual([turn.clientRequestId, turn.clientRequestId]);
    await expect(history.appendTurn(owner, conversation.conversationId, 'again', turn.clientRequestId)).rejects.toThrow();
    expect((await history.messages(owner, conversation.conversationId)).length).toBe(2);
  });
  it('never reads, updates or clears another server user partition', async () => {
    const { conversation, turn } = await sample();
    expect(await history.list(other)).toEqual([]);
    expect(await history.messages(other, conversation.conversationId)).toEqual([]);
    await expect(history.updateTurn(other, conversation.conversationId, turn.clientRequestId, 'stolen', 'succeeded')).rejects.toThrow();
    await history.clear(other);
    expect((await history.list(owner)).length).toBe(1);
    expect((await history.messages(owner, conversation.conversationId))[1].content).toBe('答复');
  });
  it('isolates app scope as well as user ID', async () => {
    await sample();
    expect(await history.list({ ...owner, appScope: 'different-app' })).toEqual([]);
  });
  it('recovers only this user’s unfinished replies as interrupted without another request', async () => {
    const conversation = await history.create(owner, agent);
    await history.appendTurn(owner, conversation.conversationId, 'question');
    await history.recover(other);
    expect((await history.messages(owner, conversation.conversationId))[1].status).toBe('pending');
    await history.recover(owner);
    expect((await history.messages(owner, conversation.conversationId))[1].status).toBe('interrupted');
  });
  it('serializes concurrent turns and rejects a second unfinished generation', async () => {
    const conversation = await history.create(owner, agent);
    const outcomes = await Promise.allSettled([history.appendTurn(owner, conversation.conversationId, 'a'), history.appendTurn(owner, conversation.conversationId, 'b')]);
    expect(outcomes.filter(r => r.status === 'fulfilled')).toHaveLength(1);
    expect(await history.messages(owner, conversation.conversationId)).toHaveLength(2);
  });
  it('keeps recent active work intact when recovery lacks a cross-tab lock',async()=>{
    const conversation=await history.create(owner,agent);await history.appendTurn(owner,conversation.conversationId,'active in another page');
    await history.recover(owner,Date.now()-90000);expect((await history.messages(owner,conversation.conversationId))[1].status).toBe('pending');
    await expect(history.appendTurn(owner,conversation.conversationId,'concurrent')).rejects.toThrow();
    await history.recover(owner,Date.now()+1);expect((await history.messages(owner,conversation.conversationId))[1].status).toBe('interrupted');
  });
});

describe('atomic backup import', () => {
  it('rejects owner, scope, reference, role, sequence and pair mismatches before writes', async () => {
    const { backup } = await sample();
    const target = new LocalHistory(`target-${crypto.randomUUID()}`);
    const text = JSON.stringify(backup);
    await expect(target.import(other, text)).rejects.toThrow();
    for (const mutate of [
      (b: any) => { b.appScope = 'foreign'; },
      (b: any) => { b.messages[0].conversationId = crypto.randomUUID(); },
      (b: any) => { b.messages[0].role = 'system'; },
      (b: any) => { b.messages[0].seq = 3; },
      (b: any) => { b.messages[1].clientRequestId = crypto.randomUUID(); },
      (b: any) => { b.messages[1].requestId = crypto.randomUUID(); },
      (b: any) => { b.messages[0].prompt = 'forbidden'; }
    ]) {
      const invalid = JSON.parse(text); mutate(invalid);
      await expect(target.import(owner, JSON.stringify(invalid))).rejects.toThrow();
      expect(await target.list(owner)).toEqual([]);
    }
  });
  it('rejects entire batch on a conversation or message ID conflict', async () => {
    const { backup } = await sample();
    await expect(history.import(owner, JSON.stringify(backup))).rejects.toThrow();
    expect(await history.list(owner)).toHaveLength(1);
    const conflict = structuredClone(backup);
    conflict.conversations[0].conversationId = crypto.randomUUID();
    conflict.messages.forEach(m => { m.conversationId = conflict.conversations[0].conversationId; });
    await expect(history.import(owner, JSON.stringify(conflict))).rejects.toThrow();
    expect(await history.list(owner)).toHaveLength(1);
  });
  it('copies foreign-owner content only by explicit choice, remapping every identity and request reference', async () => {
    const { backup } = await sample();
    const target = new LocalHistory(`target-${crypto.randomUUID()}`);
    await target.import(other, JSON.stringify(backup), true);
    const copy = await target.export(other);
    expect(copy.ownerUserId).toBe(other.userId);
    expect(copy.conversations[0].conversationId).not.toBe(backup.conversations[0].conversationId);
    expect(copy.messages[0].messageId).not.toBe(backup.messages[0].messageId);
    expect(copy.messages[0].clientRequestId).not.toBe(backup.messages[0].clientRequestId);
    expect(copy.messages[0].clientRequestId).toBe(copy.messages[1].clientRequestId);
    expect(copy.messages[0].requestId).toBeNull();
    expect(copy.messages[1].content).toBe('答复');
    expect(copy.messages.every(m => m.userId === other.userId)).toBe(true);
  });
  it('enforces byte/count limits and rejects duplicate IDs inside the file', async () => {
    const { backup } = await sample();
    expect(() => validateBackup(' '.repeat(5 * 1024 * 1024 + 1), owner)).toThrow();
    const duplicate = structuredClone(backup);
    duplicate.messages[1].messageId = duplicate.messages[0].messageId;
    expect(() => validateBackup(JSON.stringify(duplicate), owner)).toThrow();
    const tooMany = { ...backup, conversations: Array(201).fill(backup.conversations[0]) };
    expect(() => validateBackup(JSON.stringify(tooMany), owner)).toThrow();
  });
  it('surfaces unavailable storage without deleting local data', async () => {
    const unavailable = new LocalHistory('unavailable', null);
    await expect(unavailable.list(owner)).rejects.toBeInstanceOf(StorageError);
  });
  it('turns browser security failures into an actionable storage error', async () => {
    const factory = { open() { throw new DOMException('blocked', 'SecurityError'); } } as unknown as IDBFactory;
    await expect(new LocalHistory('blocked',factory).list(owner)).rejects.toBeInstanceOf(StorageError);
  });
  it('rolls back conversations if a quota error occurs while writing imported messages', async () => {
    const { backup } = await sample();
    const target = new LocalHistory(`quota-${crypto.randomUUID()}`);
    await target.list(owner);
    const original = IDBObjectStore.prototype.add;
    const spy = vi.spyOn(IDBObjectStore.prototype,'add').mockImplementation(function(this:IDBObjectStore,value:any,key?:IDBValidKey) {
      if(this.name==='messages') throw new DOMException('full','QuotaExceededError');
      return original.call(this,value,key);
    });
    try { await expect(target.import(owner,JSON.stringify(backup))).rejects.toBeInstanceOf(StorageError); }
    finally { spy.mockRestore(); }
    expect(await target.list(owner)).toEqual([]);
    expect((await target.export(owner)).messages).toEqual([]);
  });
  it('rejects an oversized self-export before any downloadable backup can be created', async () => {
    const {backup}=await sample();
    const template=backup.messages.slice();backup.messages=[];
    for(let i=0;i<80;i++) {
      const clientRequestId=crypto.randomUUID(),requestId=crypto.randomUUID();
      backup.messages.push(...template.map((m,j)=>({...m,seq:i*2+j,messageId:crypto.randomUUID(),clientRequestId,requestId,content:'x'.repeat(j===0 ? 4000:64000)})));
    }
    backup.conversations[0].nextSeq=backup.messages.length;
    expect(new TextEncoder().encode(JSON.stringify(backup)).byteLength).toBeGreaterThan(BACKUP_LIMIT);
    expect(()=>serializeBackup(backup,owner)).toThrow(/5 MiB.*不要清空/);
  });
  it('makes a permitted self-export independently reimportable with identical content', async()=>{
    const {backup}=await sample();const target=new LocalHistory(`restore-${crypto.randomUUID()}`),template=backup.messages.slice();backup.messages=[];
    for(let i=0;i<26;i++) {const clientRequestId=crypto.randomUUID(),requestId=crypto.randomUUID();backup.messages.push(...template.map((m,j)=>({...m,seq:i*2+j,messageId:crypto.randomUUID(),clientRequestId,requestId,content:j===0 ? 'x'.repeat(4000):'测'.repeat(64000)})));}
    backup.conversations[0].nextSeq=backup.messages.length;
    const source=serializeBackup(backup,owner),bytes=new TextEncoder().encode(source).byteLength;
    expect(bytes).toBeGreaterThan(BACKUP_LIMIT*.95);expect(bytes).toBeLessThanOrEqual(BACKUP_LIMIT);
    await target.import(owner,source);
    const restored=await target.export(owner);expect(restored.conversations).toEqual(backup.conversations);expect(restored.messages).toEqual(backup.messages);
  });
});
