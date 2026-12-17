import type { Agent, Backup, Conversation, Message, MessageStatus, Partition } from './types';

export const BACKUP_LIMIT = 5 * 1024 * 1024;
export function serializeBackup(backup:Backup,owner:Partition):string {
  const source=JSON.stringify(backup);
  if(new TextEncoder().encode(source).byteLength>BACKUP_LIMIT) throw new Error('单个备份文件上限 5 MiB，超限无法生成可恢复备份，请保留本机数据，不要清空。');
  validateBackup(source,owner);
  return source;
}
export class StorageError extends Error { constructor(message = '本机存储写入失败，内容可能尚未保存。请保留当前页面并尝试导出。') { super(message); this.name = 'StorageError'; } }
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
const states = new Set(['pending', 'streaming', 'succeeded', 'failed', 'interrupted', 'unknown', 'rejected', 'timeout']);
const active = (s: string) => s === 'pending' || s === 'streaming';
const now = () => new Date().toISOString();
const key = (p: Partition) => [p.appScope, p.userId];
const ckey = (p: Partition, id: string) => [...key(p), id];
function request<T>(r: IDBRequest<T>): Promise<T> { return new Promise((resolve, reject) => { r.onsuccess = () => resolve(r.result); r.onerror = () => reject(r.error); }); }
function ensure(ok: unknown, message = '备份格式或归属不合法，整批未导入。'): asserts ok { if (!ok) throw new Error(message); }
function record(value: unknown, fields: string[], optional:string[]=[]): asserts value is Record<string, unknown> {
  ensure(value && typeof value === 'object' && !Array.isArray(value));
  ensure(Object.keys(value).every(f=>fields.includes(f) || optional.includes(f)) && fields.every(f => Object.hasOwn(value, f)));
}
const text = (v: unknown, max: number, nonempty = false) => typeof v === 'string' && v.length <= max && (!nonempty || v.length > 0);
const id = (v: unknown) => typeof v === 'string' && uuid.test(v);
const date = (v: unknown) => typeof v === 'string' && v.length <= 40 && Number.isFinite(Date.parse(v)) && new Date(v).toISOString() === v;

export function validateBackup(source: string, p: Partition, copyForeign = false): Backup {
  ensure(new TextEncoder().encode(source).byteLength <= BACKUP_LIMIT, '备份不能超过 5 MB。');
  let b: any;
  try { b = JSON.parse(source); } catch { throw new Error('请选择合法的 JSON 备份。'); }
  record(b, ['formatVersion', 'appScope', 'ownerUserId', 'exportedAt', 'conversations', 'messages']);
  ensure(b.formatVersion === 1 && b.appScope === p.appScope && id(b.ownerUserId) && date(b.exportedAt));
  ensure(b.ownerUserId === p.userId || copyForeign, '备份属于其他身份。只有明确选择“复制旧备份到当前账号”才能导入，不会恢复身份。');
  ensure(Array.isArray(b.conversations) && b.conversations.length <= 200 && Array.isArray(b.messages) && b.messages.length <= 5000, '备份上限为 200 个会话、5000 条消息。');
  const conversations = new Map<string, Conversation>();
  const messageIds = new Set<string>();
  const submissionConversations = new Map<string, string>();
  const grouped = new Map<string, Message[]>();
  for (const item of b.conversations) {
    record(item, ['appScope','userId','conversationId','agentId','agentVersionId','agentNameSnapshot','title','status','createdAt','updatedAt','nextSeq'],['pinned']);
    const c = item as unknown as Conversation;
    ensure(c.pinned===undefined || typeof c.pinned==='boolean');
    ensure(c.appScope === b.appScope && c.userId === b.ownerUserId && id(c.conversationId) && id(c.agentId) && id(c.agentVersionId));
    ensure(text(c.agentNameSnapshot,100,true) && text(c.title,100) && c.status === 'active' && date(c.createdAt) && date(c.updatedAt));
    ensure(Number.isSafeInteger(c.nextSeq) && c.nextSeq >= 0 && c.nextSeq <= 5000 && c.nextSeq % 2 === 0 && !conversations.has(c.conversationId));
    conversations.set(c.conversationId,c); grouped.set(c.conversationId,[]);
  }
  for (const item of b.messages) {
    record(item, ['appScope','userId','conversationId','seq','messageId','role','content','status','clientRequestId','requestId','createdAt','updatedAt'],['errorCode']);
    const m = item as unknown as Message;
    ensure(m.errorCode===undefined || typeof m.errorCode==='string' && /^[A-Z_]{1,60}$/.test(m.errorCode));
    ensure(m.appScope === b.appScope && m.userId === b.ownerUserId && conversations.has(m.conversationId) && id(m.messageId) && !messageIds.has(m.messageId));
    ensure(id(m.clientRequestId) && (m.requestId === null || id(m.requestId)) && Number.isSafeInteger(m.seq) && m.seq >= 0);
    ensure((m.role === 'user' || m.role === 'assistant') && text(m.content,m.role === 'user' ? 4000 : 64000) && states.has(m.status) && date(m.createdAt) && date(m.updatedAt));
    const prior = submissionConversations.get(m.clientRequestId);
    ensure(!prior || prior === m.conversationId);
    submissionConversations.set(m.clientRequestId, m.conversationId); messageIds.add(m.messageId); grouped.get(m.conversationId)!.push(m);
  }
  const seenSubmissions = new Set<string>();
  for (const [conversationId, messages] of grouped) {
    messages.sort((a,b) => a.seq-b.seq);
    ensure(messages.length === conversations.get(conversationId)!.nextSeq);
    for (let i = 0; i < messages.length; i += 2) {
      const a = messages[i], z = messages[i+1];
      ensure(a && z && a.seq === i && z.seq === i+1 && a.role === 'user' && z.role === 'assistant');
      ensure(a.clientRequestId === z.clientRequestId && a.requestId === z.requestId && !seenSubmissions.has(a.clientRequestId));
      seenSubmissions.add(a.clientRequestId);
    }
  }
  return b as unknown as Backup;
}

export class LocalHistory {
  private db?: Promise<IDBDatabase>;
  constructor(private name = 'workbench-ai-local-v1', private factory: IDBFactory | null = globalThis.indexedDB ?? null) {}
  private open(): Promise<IDBDatabase> {
    if (!this.factory) return Promise.reject(new StorageError('当前浏览器无法使用 IndexedDB，暂不能发送和保存聊天。'));
    if (!this.db) this.db = new Promise<IDBDatabase>((resolve,reject) => {
      const r = this.factory!.open(this.name,1);
      r.onupgradeneeded = () => {
        const db = r.result;
        const cs = db.createObjectStore('conversations',{keyPath:['appScope','userId','conversationId']});
        cs.createIndex('owner',['appScope','userId']);
        const ms = db.createObjectStore('messages',{keyPath:['appScope','userId','conversationId','seq']});
        ms.createIndex('owner',['appScope','userId']);
        ms.createIndex('conversation',['appScope','userId','conversationId']);
        ms.createIndex('messageId',['appScope','userId','messageId'],{unique:true});
        // A submission has one user and one assistant message, so this index must not be unique.
        ms.createIndex('submission',['appScope','userId','clientRequestId']);
      };
      r.onerror = () => { this.db = undefined; reject(new StorageError()); };
      r.onblocked = () => { this.db = undefined; reject(new StorageError('存储升级被其他标签页阻塞，请关闭其他页面后重试；未清除任何历史。')); };
      r.onsuccess = () => { r.result.onversionchange = () => { r.result.close(); this.db = undefined; }; resolve(r.result); };
    }).catch((error:unknown) => { this.db=undefined; if(error instanceof StorageError) throw error; throw new StorageError('本机存储无法打开，浏览器可能已禁止存储。未清除任何历史。'); });
    return this.db;
  }
  private async tx<T>(mode: IDBTransactionMode, work: (cs: IDBObjectStore, ms: IDBObjectStore) => Promise<T>): Promise<T> {
    const db = await this.open();
    const tx = db.transaction(['conversations','messages'],mode);
    const done = new Promise<void>((resolve,reject) => { tx.oncomplete = () => resolve(); tx.onabort = () => reject(new StorageError()); tx.onerror = () => {}; });
    try { const result = await work(tx.objectStore('conversations'),tx.objectStore('messages')); await done; return result; }
    catch (error) { try { tx.abort(); } catch {} await done.catch(() => {}); if (error instanceof DOMException) throw new StorageError(); throw error; }
  }
  async list(p: Partition): Promise<Conversation[]> { return this.tx('readonly',async cs => (await request<Conversation[]>(cs.index('owner').getAll(key(p)))).sort((a,b) => Number(!!b.pinned)-Number(!!a.pinned) || b.updatedAt.localeCompare(a.updatedAt))); }
  async messages(p: Partition, conversationId: string): Promise<Message[]> { return this.tx('readonly',async (_cs,ms) => request<Message[]>(ms.index('conversation').getAll(ckey(p,conversationId)))); }
  async create(p: Partition, agent: Pick<Agent,'id'|'currentVersionId'|'name'>): Promise<Conversation> {
    const at = now();
    const c: Conversation = { ...p, conversationId:crypto.randomUUID(), agentId:agent.id, agentVersionId:agent.currentVersionId, agentNameSnapshot:agent.name, title:'新会话',status:'active',createdAt:at,updatedAt:at,nextSeq:0 };
    return this.tx('readwrite',async cs => { ensure(await request(cs.index('owner').count(key(p))) < 200,'当前账号本机最多 200 个会话，请先导出并清理。'); await request(cs.add(c)); return c; });
  }
  async appendTurn(p: Partition, conversationId: string, question: string, clientRequestId: string = crypto.randomUUID()): Promise<Message> {
    ensure(question.trim() && question.length <= 4000 && id(clientRequestId),'问题不能为空且最多 4000 字符。');
    return this.tx('readwrite',async (cs,ms) => {
      const c = await request<Conversation | undefined>(cs.get(ckey(p,conversationId))); ensure(c,'会话不存在。');
      ensure(await request(ms.index('owner').count(key(p))) <= 4998,'当前账号本机消息已达到上限，请先导出并清理。');
      ensure(await request(ms.index('submission').count([...key(p),clientRequestId])) === 0,'提交标识已存在，不会重复发送。');
      const prior = await request<Message[]>(ms.index('conversation').getAll(ckey(p,conversationId)));
      ensure(!prior.some(m => active(m.status)),'该会话仍在其他页面生成，请结束后刷新。');
      const at = now();
      const a: Message = { ...p,conversationId,seq:c.nextSeq,messageId:crypto.randomUUID(),role:'user',content:question,status:'pending',clientRequestId,requestId:null,createdAt:at,updatedAt:at };
      const z: Message = { ...a,seq:c.nextSeq+1,messageId:crypto.randomUUID(),role:'assistant',content:'' };
      await request(ms.add(a)); await request(ms.add(z));
      await request(cs.put({...c,nextSeq:c.nextSeq+2,title:c.nextSeq === 0 ? question.slice(0,60) : c.title,updatedAt:at}));
      return a;
    });
  }
  async updateTurn(p: Partition, conversationId: string, clientRequestId: string, content: string, status: MessageStatus, requestId?: string | null, errorCode?:string): Promise<void> {
    ensure(content.length <= 64000 && states.has(status));
    await this.tx('readwrite',async (cs,ms) => {
      const c = await request<Conversation | undefined>(cs.get(ckey(p,conversationId))); ensure(c,'会话不存在。');
      const pair = await request<Message[]>(ms.index('submission').getAll([...key(p),clientRequestId]));
      ensure(pair.length === 2 && pair.every(m => m.conversationId === conversationId),'消息归属不匹配。');
      const at = now();
      for (const m of pair) await request(ms.put({...m,content:m.role === 'assistant' ? content : m.content,status,requestId:requestId === undefined ? m.requestId : requestId,updatedAt:at,...(errorCode && /^[A-Z_]{1,60}$/.test(errorCode) ? {errorCode}:{})}));
      await request(cs.put({...c,updatedAt:at}));
    });
  }
  async recover(p: Partition, staleBefore=Infinity): Promise<void> {
    await this.tx('readwrite',async (_cs,ms) => { const all = await request<Message[]>(ms.index('owner').getAll(key(p))); for (const m of all) if (active(m.status) && Date.parse(m.updatedAt)<staleBefore) await request(ms.put({...m,status:'interrupted',updatedAt:now()})); });
  }
  async clear(p: Partition): Promise<void> {
    await this.tx('readwrite',async (cs,ms) => { for (const store of [cs,ms]) { const keys = await request(store.index('owner').getAllKeys(key(p))); for (const k of keys) await request(store.delete(k)); } });
  }
  async remove(p:Partition,conversationId:string):Promise<Backup> {
    return this.tx('readwrite',async(cs,ms)=>{
      const id=ckey(p,conversationId);const conversation=await request<Conversation|undefined>(cs.get(id));ensure(conversation,'会话不存在。');
      const messages=await request<Message[]>(ms.index('conversation').getAll(id));
      ensure(!messages.some(m=>active(m.status)),'该会话仍在生成，请先停止生成后再删除。');
      for(const m of messages) await request(ms.delete([...id,m.seq]));
      await request(cs.delete(id));
      return {formatVersion:1,appScope:p.appScope,ownerUserId:p.userId,exportedAt:now(),conversations:[conversation],messages};
    });
  }
  async restoreDeleted(p:Partition,backup:Backup):Promise<void> {await this.import(p,JSON.stringify(backup));}
  async rename(p:Partition,conversationId:string,title:string):Promise<void> {
    ensure(title.trim().length>0 && title.trim().length<=100,'会话名称需为 1–100 个字符。');
    await this.tx('readwrite',async cs=>{const c=await request<Conversation|undefined>(cs.get(ckey(p,conversationId)));ensure(c,'会话不存在。');await request(cs.put({...c,title:title.trim()}));});
  }
  async setPinned(p:Partition,conversationId:string,pinned:boolean):Promise<void> {
    await this.tx('readwrite',async cs=>{
      const c=await request<Conversation|undefined>(cs.get(ckey(p,conversationId)));ensure(c,'会话不存在。');
      await request(cs.put({...c,pinned}));
    });
  }
  async export(p: Partition): Promise<Backup> {
    return this.tx('readonly',async (cs,ms) => ({formatVersion:1,appScope:p.appScope,ownerUserId:p.userId,exportedAt:now(),conversations:await request(cs.index('owner').getAll(key(p))),messages:await request(ms.index('owner').getAll(key(p)))}));
  }
  async import(p: Partition, source: string, copyForeign = false): Promise<number> {
    const b = validateBackup(source,p,copyForeign);
    const foreign = b.ownerUserId !== p.userId;
    if (foreign) {
      const conversationIds = new Map(b.conversations.map(c => [c.conversationId,crypto.randomUUID()]));
      const submissionIds = new Map(b.messages.map(m => [m.clientRequestId,crypto.randomUUID()]));
      b.conversations = b.conversations.map(c => ({...c,...p,conversationId:conversationIds.get(c.conversationId)!}));
      b.messages = b.messages.map(m => ({...m,...p,conversationId:conversationIds.get(m.conversationId)!,messageId:crypto.randomUUID(),clientRequestId:submissionIds.get(m.clientRequestId)!,requestId:null}));
    }
    return this.tx('readwrite',async (cs,ms) => {
      ensure(await request(cs.index('owner').count(key(p))) + b.conversations.length <= 200,'导入后会话超过 200 个。');
      ensure(await request(ms.index('owner').count(key(p))) + b.messages.length <= 5000,'导入后消息超过 5000 条。');
      for (const c of b.conversations) ensure(!await request(cs.get(ckey(p,c.conversationId))),'会话 ID 冲突，整批未导入。');
      const checked = new Set<string>();
      for (const m of b.messages) {
        ensure(!await request(ms.index('messageId').get([...key(p),m.messageId])),'消息 ID 冲突，整批未导入。');
        if (!checked.has(m.clientRequestId)) ensure(await request(ms.index('submission').count([...key(p),m.clientRequestId])) === 0,'提交 ID 冲突，整批未导入。');
        checked.add(m.clientRequestId);
      }
      for (const c of b.conversations) await request(cs.add(c));
      for (const m of b.messages) await request(ms.add({...m,status:active(m.status) ? 'interrupted' : m.status}));
      return b.conversations.length;
    });
  }
}
