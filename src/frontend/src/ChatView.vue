<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
// Prepare the renderer before the first reply: late nested dev-module imports
// stall in Windows WebKit, leaving streamed text invisible while it loads.
import MarkdownMessage from './MarkdownMessage.vue';
import ChatDialog from './ChatDialog.vue';
import AssistantSelect from './AssistantSelect.vue';
import { createComposerEvents } from './composerEvents';
import {DraftStore,purposeFor,starterQuestions,historyGroup,failureText,copyText} from './chatExperience';
import { api, ApiError, consumeSse, contextFor, errorText, responseError } from './api';
import { BACKUP_LIMIT, LocalHistory, StorageError, serializeBackup, validateBackup } from './storage';
import type { Backup, Agent, AgentVersion, Conversation, Message, MessageStatus, Partition, RequestMetadata, Session, Trial } from './types';

const props=defineProps<{session:Session}>(),emit=defineEmits<{(event:'identity-change'):void;(event:'overlay-change',value:boolean):void}>();
const dialog=ref<InstanceType<typeof ChatDialog>>();
const trial=ref<Trial|undefined>(props.session.trial),trialChecking=ref(false),trialError=ref(''),trialNotice=ref('');
const guest=computed(()=>props.session.authMethod==='guest');
let quotaNoticeTimer:ReturnType<typeof setTimeout>|undefined;
watch(()=>props.session.trial,value=>{trial.value=value;});
async function refreshTrial(announce=false){
 if(!guest.value)return true;
 if(trialChecking.value)return false;
 trialChecking.value=true;trialError.value='';trialNotice.value='';
 try{const current=await api<Session>('/api/session');
  if(!alive)return false;
  if(current.userId!==owner.userId||current.appScope!==owner.appScope||!current.authenticated){emit('identity-change');return false;}
  trial.value=current.trial;props.session.csrfToken=current.csrfToken;
  if(announce&&current.trial){trialNotice.value=`已核对，剩余 ${current.trial.remaining} 轮（${new Date().toLocaleTimeString('zh-CN')}）。`;clearTimeout(quotaNoticeTimer);quotaNoticeTimer=setTimeout(()=>{trialNotice.value='';},6000);}
  return !!current.trial?.canChat;
 }catch(e){trialError.value=errorText(e);return false;}finally{trialChecking.value=false;}
}
const owner: Partition={appScope:props.session.appScope,userId:props.session.userId!};
const history=new LocalHistory();
const drafts=new DraftStore(owner);let draftTarget='',undoTimer:ReturnType<typeof setTimeout>|undefined;
const search=ref(''),followLatest=ref(true),undo=ref<{backup:Backup;draft:string}|null>(null);
function switchDraft(target:string){draftTarget=target;question.value=drafts.read(target);}
function trackScroll(){const el=transcript.value;if(el)followLatest.value=el.scrollHeight-el.scrollTop-el.clientHeight<80;}
async function jumpLatest(){followLatest.value=true;await renderScroll();}
async function copyReply(text:string){try{await copyText(text);notice.value='已复制';}catch(e){error.value=errorText(e);}}
async function collapseActions(c:Conversation){revealedId.value='';suppressOpen='';await nextTick();document.getElementById(`history-more-${c.conversationId}`)?.focus({preventScroll:true});}
async function finishHistoryChange(c?:Conversation){
 changingHistory.value=false;await nextTick();
 if(!alive)return;
 const rowButton=c&&document.getElementById(`history-more-${c.conversationId}`);
 const fallback=mobile.value&&!showHistory.value?'.chat-toolbar > .mobile-only':c?'.new-chat':'.backup-toggle';
 (rowButton&&rowButton.offsetParent!==null?rowButton:document.querySelector<HTMLElement>(fallback))?.focus({preventScroll:true});
}
async function renameConversation(c:Conversation){
 if(busy.value||changingHistory.value)return;
 await collapseActions(c);
 changingHistory.value=true;
 try{
  const title=await dialog.value!.ask({title:'重命名会话',message:'为这段对话起一个方便查找的名字，最多 100 字。',inputValue:c.title,confirmLabel:'保存'});
  if(title===null||!alive)return;
  await history.rename(owner,c.conversationId,title);await refreshList();
  if(current.value?.conversationId===c.conversationId)current.value={...current.value,title};
  notice.value='会话名称已更新。';error.value='';
 }catch(e){error.value=errorText(e);}finally{await finishHistoryChange(c);}
}
async function undoDelete(){if(!undo.value||busy.value)return;try{const saved=undo.value;await ownerLock(()=>history.restoreDeleted(owner,saved.backup));drafts.write('conversation:'+saved.backup.conversations[0]!.conversationId,saved.draft);undo.value=null;clearTimeout(undoTimer);await refreshList();notice.value='会话已恢复';}catch(e){error.value=errorText(e);}}

const agents=ref<Agent[]>([]), conversations=ref<Conversation[]>([]), messages=ref<Message[]>([]);
const current=ref<Conversation|null>(null), selectedAgentId=ref(new URLSearchParams(location.search).get('agent')||''), version=ref<AgentVersion|null>(null), versionChecking=ref(false);
const question=ref(''), busy=ref(false), loading=ref(true), error=ref(''), notice=ref(''), storageFailed=ref(false), showHistory=ref(false), showTools=ref(false);
const importInput=ref<HTMLInputElement>(), transcript=ref<HTMLElement>();
const questionInput=ref<HTMLTextAreaElement>();
const historyPanel=ref<HTMLElement>(),historyTrigger=ref<HTMLButtonElement>(),backupDialog=ref<HTMLDialogElement>();
const historyLoading=ref(false),historyError=ref('');
const composerEvents=createComposerEvents(submitComposer);
const changingHistory=ref(false),mobile=ref(matchMedia('(max-width:768px)').matches),revealedId=ref(''),swipeSide=ref<'left'|'right'>('left');
let swipe:{id:string;x:number;y:number;horizontal:boolean}|undefined,suppressOpen='';
let controller:AbortController|undefined, alive=true, selection=0;
let statusTimer:ReturnType<typeof setInterval>|undefined,statusChecking=false,pollAttempts=0;
const settledRequests=new Set<string>();
const currentAgent=computed(()=>agents.value.find(a=>a.id===selectedAgentId.value));
const agentOptions=computed(()=>[
 ...(current.value&&!agents.value.some(a=>a.id===current.value?.agentId)?[{value:current.value.agentId,label:current.value.agentNameSnapshot+'（历史）'}]:[]),
 ...agents.value.map(a=>({value:a.id,label:a.name}))
]);
const readOnly=computed(()=>!!current.value && (!version.value?.available || versionChecking.value));
const canEdit=computed(()=>!busy.value && !changingHistory.value && !loading.value && !historyLoading.value && !storageFailed.value && !readOnly.value && !!currentAgent.value);
const canSend=computed(()=>canEdit.value && (!guest.value||!!trial.value?.canChat&&!trialChecking.value&&!trialError.value));
const agentName=computed(()=>current.value?.agentNameSnapshot || currentAgent.value?.name || '选择一位助手');
const modeLabel=computed(()=>props.session.providerMode==='unconfigured' ? '待配置 API':'真实模型 · AI 生成');
const statusLabel:Record<string,string>={pending:'等待受理',streaming:'生成中',succeeded:'已完成',failed:'失败',interrupted:'连接已中断',unknown:'结果未知',rejected:'未受理',timeout:'请求超时'};
const filteredConversations=computed(()=>conversations.value.filter(c=>!search.value.trim()||(c.title+' '+c.agentNameSnapshot).toLocaleLowerCase().includes(search.value.trim().toLocaleLowerCase())));
watch(question,value=>{if(draftTarget&&!drafts.write(draftTarget,value))notice.value='草稿暂时只保留在当前页面，关闭前请复制保存。';},{flush:'sync'});
const lockName=`workbench-generation:${owner.appScope}:${owner.userId}`;

async function ownerLock<T>(work:()=>Promise<T>, recovering=false):Promise<T|undefined> {
  if (navigator.locks) return navigator.locks.request(lockName,{ifAvailable:true},async lock=>{ if(lock) return work(); if(!recovering) throw new Error('此账号正在其他标签页生成，请结束后刷新。'); });
  return work();
}
async function refreshList() { conversations.value=await history.list(owner); }
async function refreshAgents() {
  agents.value=(await api<Agent[]>('/api/agents',props.session)).filter(a=>a.enabled);
  if(!selectedAgentId.value || !current.value && !agents.value.some(a=>a.id===selectedAgentId.value)) {selectedAgentId.value=agents.value[0]?.id || '';switchDraft('agent:'+selectedAgentId.value);}
}
async function initialize() {
  loading.value=true;
  try { await ownerLock(()=>history.recover(owner,navigator.locks ? Infinity:Date.now()-90000),true); await Promise.all([refreshAgents(),refreshList()]);switchDraft('agent:'+selectedAgentId.value); }
  catch(e) { error.value=errorText(e); storageFailed.value=e instanceof StorageError; }
  finally { loading.value=false; }
}
async function openConversation(c:Conversation) {
  if(busy.value || changingHistory.value) return;
  if(suppressOpen===c.conversationId) {suppressOpen='';return;}
  if(revealedId.value===c.conversationId) {revealedId.value='';return;}
  const token=++selection;pollAttempts=0; error.value=''; notice.value=''; version.value=null; versionChecking.value=true;historyLoading.value=true;historyError.value='';
  current.value=c; selectedAgentId.value=c.agentId;switchDraft('conversation:'+c.conversationId);followLatest.value=true; showHistory.value=false; messages.value=[];
  try {
    const local=await history.messages(owner,c.conversationId);
    if(token !== selection || !alive) return;
    messages.value=local;
    historyLoading.value=false;
    const original=await api<AgentVersion>(`/api/agents/${c.agentId}/versions/${c.agentVersionId}`,props.session);
    if(token === selection && alive) version.value=original;
  } catch(e) { if(token === selection){error.value=errorText(e);if(historyLoading.value)historyError.value=error.value;} }
  finally { if(token === selection){versionChecking.value=false;historyLoading.value=false;} }
}
function newConversation(id=selectedAgentId.value) {
  if(busy.value || changingHistory.value) return;
  resetConversation(id);
}
function resetConversation(id=selectedAgentId.value) {
  ++selection; current.value=null; version.value=null; messages.value=[]; error.value=''; notice.value='';revealedId.value='';suppressOpen='';historyLoading.value=false;historyError.value='';showTools.value=false;
  selectedAgentId.value=agents.value.some(a=>a.id===id) ? id : agents.value[0]?.id || '';switchDraft('agent:'+selectedAgentId.value);followLatest.value=true;showHistory.value=false;
}
function closeHistory() {showHistory.value=false;showTools.value=false;revealedId.value='';}
function more(c:Conversation) {swipeSide.value='left';revealedId.value=revealedId.value===c.conversationId?'':c.conversationId;}
function startSwipe(event:PointerEvent,c:Conversation) {
  if(busy.value || changingHistory.value || (event.target as HTMLElement).closest('.history-actions,.history-more')) return;
  suppressOpen='';swipe={id:c.conversationId,x:event.clientX,y:event.clientY,horizontal:false};
}
function moveSwipe(event:PointerEvent) {
  if(!swipe) return;
  const dx=event.clientX-swipe.x,dy=event.clientY-swipe.y;
  if(Math.abs(dx)>12 && Math.abs(dx)>Math.abs(dy)*1.4) {
    swipe.horizontal=true;(event.currentTarget as HTMLElement).setPointerCapture(event.pointerId);
    if(event.cancelable) event.preventDefault();
  }
}
function endSwipe(event:PointerEvent) {
  if(swipe?.horizontal && Math.abs(event.clientX-swipe.x)>35) {
    swipeSide.value=event.clientX<swipe.x?'left':'right';revealedId.value=swipe.id;suppressOpen=swipe.id;
  }
  swipe=undefined;
}
async function pinConversation(c:Conversation) {
  if(busy.value || changingHistory.value) return;
  await collapseActions(c);
  changingHistory.value=true;
  try {await history.setPinned(owner,c.conversationId,!c.pinned);revealedId.value='';await refreshList();}
  catch(e){error.value=errorText(e);}finally{await finishHistoryChange(c);}
}
async function deleteConversation(c:Conversation) {
  if(busy.value || changingHistory.value) return;
  await collapseActions(c);
  changingHistory.value=true;
  try {
   if(await dialog.value!.ask({title:'删除会话',message:`删除“${c.title}”及其本机消息？可在删除后 10 秒内撤销，其他会话不受影响。`,confirmLabel:'确认删除',danger:true})===null||!alive)return;
   await ownerLock(async()=>{
    const draft=drafts.read('conversation:'+c.conversationId);const backup=await history.remove(owner,c.conversationId);undo.value={backup,draft};clearTimeout(undoTimer);undoTimer=setTimeout(()=>{undo.value=null;},10000);drafts.write('conversation:'+c.conversationId,'');revealedId.value='';
    if(current.value?.conversationId===c.conversationId) resetConversation();
    await refreshList();notice.value='该会话及本机消息已删除。';error.value='';
  });}catch(e){error.value=errorText(e);}finally{await finishHistoryChange(c);}
}
function resizeViewport() {
  const height=window.visualViewport?.height || window.innerHeight;
  document.documentElement.style.setProperty('--chat-viewport-height',`${height}px`);
  mobile.value=matchMedia('(max-width:768px)').matches;if(!mobile.value)showHistory.value=false;
  document.body.classList.toggle('chat-compact',mobile.value&&height<560);
}
function closeOnEscape(event:KeyboardEvent) {if(event.defaultPrevented||document.querySelector('dialog[open]'))return;if(event.key==='Escape'){if(revealedId.value)revealedId.value='';else closeHistory();}}
function historyFocusables(){return [...historyPanel.value?.querySelectorAll<HTMLElement>('button:not(:disabled),input:not(:disabled),a[href],[tabindex="0"]')||[]].filter(el=>el.offsetParent!==null&&!el.closest('[inert]'));}
function trapHistory(event:KeyboardEvent){
 if(event.key!=='Tab'||!mobile.value||!showHistory.value||document.querySelector('dialog[open]'))return;
 const items=historyFocusables(),first=items[0],last=items.at(-1);
 if(event.shiftKey&&document.activeElement===first){event.preventDefault();last?.focus();}
 else if(!event.shiftKey&&document.activeElement===last){event.preventDefault();first?.focus();}
}
function keepHistoryFocus(event:FocusEvent){if(showHistory.value&&mobile.value&&!document.querySelector('dialog[open]')&&!historyPanel.value?.contains(event.target as Node))historyFocusables()[0]?.focus({preventScroll:true});}
watch(()=>showHistory.value&&mobile.value,async(open)=>{await nextTick();if(open)historyFocusables()[0]?.focus({preventScroll:true});else if(mobile.value&&!showTools.value)historyTrigger.value?.focus({preventScroll:true});});
watch(showTools,async(open)=>{
 await nextTick();
 if(open)backupDialog.value?.showModal();
 else {
  backupDialog.value?.close();
  // WebKit does not focus pointer-clicked buttons, so native dialog restoration is insufficient.
  const target=mobile.value&&!showHistory.value?historyTrigger.value:historyPanel.value?.querySelector<HTMLElement>('.backup-toggle');
  target?.focus({preventScroll:true});
 }
});
watch(()=>showTools.value||showHistory.value&&mobile.value,value=>emit('overlay-change',value));
function trialRules(){void dialog.value?.ask({title:'游客体验规则',message:'跨会话累计计次；查询不会重置次数。明确失败且无回复不扣轮次，部分回复计 1 轮。清空聊天不恢复次数。',confirmLabel:'知道了'});}
async function renderScroll() { await nextTick(); if(followLatest.value)transcript.value?.scrollTo({top:transcript.value.scrollHeight,behavior:'auto'}); }
function showTurn(clientRequestId:string, content:string,status:MessageStatus,requestId?:string|null,errorCode?:string) {
  if(!alive) return;
  messages.value=messages.value.map(m=>m.clientRequestId===clientRequestId ? {...m,content:m.role==='assistant' ? content : m.content,status,requestId:requestId===undefined ? m.requestId : requestId,...(errorCode?{errorCode}:{})} : m);
}
function submitComposer() {
  if(composerEvents.isComposing()) return;
  // Read the committed DOM value too: mobile IMEs may update it before v-model.
  question.value=questionInput.value?.value ?? question.value;
  void send();
}
async function insertNewline() {
  const input=questionInput.value;
  if(!input || !canEdit.value || composerEvents.isComposing()) return;
  const start=input.selectionStart,end=input.selectionEnd;
  const value=input.value.slice(0,start)+'\n'+input.value.slice(end);
  if(value.length>4000) return;
  question.value=value;
  await nextTick();input.focus({preventScroll:true});input.setSelectionRange(start+1,start+1);
}
async function send(text=question.value, retryOfId?:string) {
  if(!canSend.value || !text.trim() || text.length>4000) return;
  if(props.session.providerMode==='unconfigured') { error.value='请先在后台配置真实 API 地址、模型名称和 SK，保存后刷新页面。';return; }
  const runController=new AbortController();controller=runController;
  pollAttempts=0;
  const checkActive=()=>{if(!alive || runController.signal.aborted) throw new DOMException('Generation canceled','AbortError');};
  busy.value=true; error.value=''; notice.value='';
  if(guest.value&&!(await refreshTrial())){busy.value=false;controller=undefined;return;}
  try { await ownerLock(async()=>{
    let c=current.value, pair:Message|undefined, answer='', requestId:string|null=null, terminal=false;
    const csrf=props.session.csrfToken;
    try {
      checkActive();
      if(!c) { c=await history.create(owner,currentAgent.value!); checkActive(); current.value=c; version.value={id:c.agentVersionId,agentId:c.agentId,name:c.agentNameSnapshot,description:'',version:currentAgent.value!.version,available:true,model:currentAgent.value!.model}; }
      const check=await api<AgentVersion>(`/api/agents/${c.agentId}/versions/${c.agentVersionId}`,props.session,'GET',undefined,runController.signal);
      checkActive();
      version.value=check;
      if(!check.available) throw new Error('此 Agent 或版本已停用，历史保留为只读。请新建会话。');
      const context=contextFor(messages.value);
      pair=await history.appendTurn(owner,c.conversationId,text);
      checkActive();
      const localMessages=await history.messages(owner,c.conversationId);checkActive();messages.value=localMessages;drafts.write(draftTarget,'');draftTarget='conversation:'+c.conversationId;question.value='';followLatest.value=true;
      await refreshList();checkActive();await renderScroll();checkActive();
      const response=await fetch('/api/chat/stream',{method:'POST',credentials:'same-origin',headers:{'Content-Type':'application/json',Accept:'text/event-stream','X-CSRF-Token':csrf},signal:runController.signal,body:JSON.stringify({clientRequestId:pair.clientRequestId,agentId:c.agentId,agentVersionId:c.agentVersionId,question:text,context,...(retryOfId ? {retryOfId}: {})})});
      checkActive();
      if(!response.ok) throw await responseError(response);
      if(!response.headers.get('content-type')?.includes('text/event-stream') || !response.body) throw new Error('服务器未返回预期的流式响应。');
      await consumeSse(response.body,async(event,data)=>{
        checkActive();
        let state:MessageStatus='streaming';
        if(event==='accepted') {
          if(requestId || typeof data.requestId!=='string' || !/^[0-9a-f-]{36}$/i.test(data.requestId)) throw new Error('受理信息不合法。');
          requestId=data.requestId;
        } else {
          if(!requestId) throw new Error('流式响应缺少受理标识。');
          if(event==='delta') { if(typeof data.text!=='string' || answer.length+data.text.length>64000) throw new Error('回复超过本地长度限制，已停止。'); answer+=data.text; }
          if(event==='completed') { if(data.requestId!==requestId || data.status!=='succeeded') throw new Error('结束状态不匹配。'); state='succeeded'; terminal=true; }
          if(event==='failed') {
            if(data.requestId!==requestId) throw new Error('失败状态不匹配。');
            state=['failed','interrupted','unknown','rejected','timeout'].includes(String(data.status)) ? data.status as MessageStatus : 'unknown';
            terminal=true; error.value='';
          }
        }
        const failureCode=event==='failed'?String(data.code||'REQUEST_FAILED'):undefined;
        showTurn(pair!.clientRequestId,answer,state,requestId,failureCode);
        await history.updateTurn(owner,c!.conversationId,pair!.clientRequestId,answer,state,requestId,failureCode);
        checkActive();
        await renderScroll();
      });
    } catch(e) {
      runController.abort();
      error.value=errorText(e);
      if(e instanceof ApiError&&['TRIAL_QUOTA_EXHAUSTED','TRIAL_DISABLED','TRIAL_REQUEST_IN_PROGRESS','TRIAL_DAILY_LIMIT','TRIAL_RATE_LIMITED','TRIAL_AGENT_UNAVAILABLE'].includes(e.code)){question.value=text;drafts.write('agent:'+selectedAgentId.value,text);}
      if(pair && c && !terminal) {
        if(e instanceof ApiError && e.requestId) requestId=e.requestId;
        const status:MessageStatus=e instanceof Error && e.name==='AbortError' ? 'interrupted':e instanceof ApiError && e.status!==409 && e.status<500 ? 'rejected' : 'unknown';
        const failureCode=e instanceof ApiError?e.code:'CONNECTION_INTERRUPTED';
        showTurn(pair.clientRequestId,answer,status,requestId,failureCode);error.value='';
        try { await history.updateTurn(owner,c.conversationId,pair.clientRequestId,answer,status,requestId,failureCode); }
        catch { storageFailed.value=true; error.value+=' 本机保存失败，屏幕上的部分内容可能未保存。'; }
      }
      if(e instanceof StorageError) storageFailed.value=true;
    } finally { if(alive) await refreshList().catch(e=>{storageFailed.value=true; error.value=errorText(e);}); }
  }); } catch(e) { error.value=errorText(e); }
  finally { if(controller===runController) controller=undefined;busy.value=false;if(alive&&guest.value)void refreshTrial(); }
}
async function retry(message:Message) {
  const original=messages.value.find(m=>m.clientRequestId===message.clientRequestId && m.role==='user');
  if(!original || !canSend.value || await dialog.value!.ask({title:'重新发送问题',message:'另行尝试会创建新的请求，旧请求可能已经执行并产生费用。确认继续？',confirmLabel:'确认发送'})===null || !alive) return;
  await send(original.content,message.requestId || undefined);
}
async function queryStatus(message:Message) {
  if(!message.requestId||busy.value||statusChecking) return;
  statusChecking=true;pollAttempts=0;
  try {await reconcileMessage(message,true);}
  catch(e) { error.value=errorText(e); }
  finally {await refreshTrial();statusChecking=false;}
}
async function reconcileMessage(message:Message,announce=false){
  if(!message.requestId)return;
  const meta=await api<RequestMetadata>(`/api/model-requests/${message.requestId}`,props.session);
  if(!alive)return;
  if(announce)notice.value=`服务器状态：${statusLabel[meta.status] || meta.status}。状态查询不能恢复回复正文。`;
  if(['accepted','dispatched','streaming'].includes(meta.status))return;
  if(!['succeeded','failed','unknown','timeout','interrupted','rejected'].includes(meta.status))return;
  // Status lookup cannot reconstruct missing text or prove a locally partial answer is complete.
  const missingReply=meta.status==='succeeded'&&message.status!=='succeeded';
  const state:MessageStatus=missingReply?'interrupted':meta.status as MessageStatus;
  const code=missingReply?'REPLY_NOT_STORED':meta.errorCode||undefined;
  await history.updateTurn(owner,message.conversationId,message.clientRequestId,message.content,state,message.requestId,code);
  if(alive&&current.value?.conversationId===message.conversationId)showTurn(message.clientRequestId,message.content,state,message.requestId,code);
  settledRequests.add(message.requestId);
}
async function reconcilePending(){
  if(!alive||document.hidden||busy.value||loading.value||statusChecking||pollAttempts>=132)return;
  const pending=messages.value.filter(m=>m.role==='assistant'&&m.requestId&&!settledRequests.has(m.requestId)&&['unknown','interrupted','timeout','pending','streaming'].includes(m.status)).slice(-5);
  if(!pending.length&&!trial.value?.reserved)return;
  statusChecking=true;pollAttempts++;
  try{for(const message of pending)await reconcileMessage(message);}
  catch{/* Keep local text and allow manual status lookup; never replay a generation. */}
  finally{if(alive)await refreshTrial();statusChecking=false;}
}
function resumeStatus(){if(!document.hidden){pollAttempts=0;void reconcilePending();}}
async function exportHistory() {
  if(busy.value||changingHistory.value)return;
  if(await dialog.value!.ask({title:'备份聊天',message:'备份是包含聊天正文的明文 JSON，请自行妥善保管。继续导出？',confirmLabel:'导出备份'})===null||!alive)return;
  error.value='';notice.value='';
  try {
    const source=serializeBackup(await history.export(owner),owner),blob=new Blob([source],{type:'application/json;charset=utf-8'});
    const url=URL.createObjectURL(blob),a=document.createElement('a'); a.href=url; a.download=`workbench-backup-${new Date().toISOString().slice(0,10)}.json`; a.click(); setTimeout(()=>URL.revokeObjectURL(url),10000);
    notice.value='已请求浏览器保存备份；请确认文件确实下载。微信文件行为须在实际手机验证。';
  } catch(e) { error.value=errorText(e); }
}
async function importHistory(event:Event) {
  const input=event.target as HTMLInputElement, file=input.files?.[0];
  if(!file) return;
  if(busy.value||changingHistory.value){input.value='';return;}
  changingHistory.value=true;
  try {
    if(file.size>BACKUP_LIMIT) throw new Error('备份不能超过 5 MB。');
    const source=new TextDecoder('utf-8',{fatal:true}).decode(await file.arrayBuffer());
    // Validate structure and app scope before offering an explicit copy for a different identity.
    const preview=validateBackup(source,owner,true),copyForeign=preview.ownerUserId!==owner.userId;
    const conflicts=copyForeign?0:preview.conversations.filter(c=>conversations.value.some(existing=>existing.conversationId===c.conversationId)).length;
    if(conflicts)throw new Error(`备份中有 ${conflicts} 个会话与本机重复，整批未导入，原记录不变。`);
    const summary=`${preview.conversations.length} 个会话、${preview.messages.length} 条消息。备份只导入本机，不上传服务器。`;
    if(await dialog.value!.ask({title:copyForeign?'复制旧备份到当前账号':'恢复备份',message:copyForeign?`此备份属于其他身份，是否复制到当前账号？\n${summary}\n将重建本地 ID 并移除旧请求关联，不会恢复旧身份或合并账号。`:`确认恢复 ${summary}`,confirmLabel:copyForeign?'确认复制':'确认恢复'})===null||!alive)return;
    const count=await ownerLock(()=>history.import(owner,source,copyForeign)); await refreshList(); notice.value=`已在本机导入 ${count} 个会话；备份未上传服务器。`; error.value='';
  } catch(e) { error.value=errorText(e); }
  finally { input.value='';await finishHistoryChange(); }
}
async function clearHistory() {
  if(busy.value||changingHistory.value)return;
  changingHistory.value=true;
  try {
   if(await dialog.value!.ask({title:'清空本机历史',message:'确认清空当前账号在本机的全部聊天历史？此操作不可撤销，建议先导出备份。后台调用元数据不受影响。',confirmLabel:'确认清空',danger:true})===null||!alive)return;
   await ownerLock(()=>history.clear(owner));for(const c of conversations.value)drafts.write('conversation:'+c.conversationId,'');for(const a of agents.value)drafts.write('agent:'+a.id,'');undo.value=null;clearTimeout(undoTimer);resetConversation(); await refreshList(); notice.value='当前账号本机历史已清空。';
  }catch(e) { error.value=errorText(e); }finally{await finishHistoryChange();}
}
function beforeUnload() { controller?.abort(); }
onMounted(()=>{document.body.classList.add('chat-page');document.addEventListener('focusin',keepHistoryFocus);resizeViewport();window.addEventListener('resize',resizeViewport);window.visualViewport?.addEventListener('resize',resizeViewport);window.addEventListener('keydown',closeOnEscape);window.addEventListener('focus',resumeStatus);document.addEventListener('visibilitychange',resumeStatus);statusTimer=setInterval(()=>void reconcilePending(),5000);void initialize();});
window.addEventListener('beforeunload',beforeUnload);
onBeforeUnmount(()=>{clearTimeout(undoTimer);clearTimeout(quotaNoticeTimer);document.removeEventListener('focusin',keepHistoryFocus);emit('overlay-change',false);document.body.classList.remove('chat-compact');clearInterval(statusTimer);window.removeEventListener('focus',resumeStatus);document.removeEventListener('visibilitychange',resumeStatus);undo.value=null;alive=false; controller?.abort(); window.removeEventListener('beforeunload',beforeUnload);window.removeEventListener('resize',resizeViewport);window.visualViewport?.removeEventListener('resize',resizeViewport);window.removeEventListener('keydown',closeOnEscape);document.body.classList.remove('chat-page');document.documentElement.style.removeProperty('--chat-viewport-height');});
</script>

<template>
  <main class="workspace">
    <button v-if="showHistory && mobile" tabindex="-1" class="history-backdrop" aria-label="关闭历史面板" @click="closeHistory"></button>
    <aside ref="historyPanel" class="history-panel" :class="{open:showHistory}" :role="mobile?'dialog':undefined" :aria-modal="showHistory&&mobile?true:undefined" aria-label="本机历史" :inert="showTools" @keydown="trapHistory">
      <div class="panel-heading"><h2>本机历史</h2><button class="text-button mobile-only" @click="closeHistory">关闭</button></div>
      <p v-if="showHistory && !showTools && error" class="banner error" role="alert">{{ error }}</p><p v-if="showHistory && !showTools && notice" class="banner notice" role="status">{{ notice }}</p>
      <button class="new-chat" :disabled="busy" @click="newConversation()"><span aria-hidden="true">＋</span> 开始新会话</button>
      <input v-model="search" class="history-search" aria-label="搜索会话" placeholder="搜索会话标题或助手">
      <p class="fineprint">仅当前账号 · {{ conversations.length }} 个会话</p>
      <p v-if="conversations.length" class="fineprint swipe-hint">左右滑动会话可置顶、删除，也可点击 ⋯</p>
      <div class="history-list">
        <template v-for="(c,index) in filteredConversations" :key="c.conversationId"><h3 v-if="index===0 || historyGroup(c)!==historyGroup(filteredConversations[index-1]!)" class="history-group">{{ historyGroup(c) }}</h3><div class="history-row" :class="{revealed:revealedId===c.conversationId,'swipe-right':swipeSide==='right'}" @pointerdown="startSwipe($event,c)" @pointermove="moveSwipe" @pointerup="endSwipe" @pointercancel="swipe=undefined">
          <div class="history-actions" :inert="revealedId!==c.conversationId"><button :aria-label="`${c.pinned?'取消置顶':'置顶'}会话：${c.title}`" :disabled="busy || changingHistory" @click="pinConversation(c)">{{ c.pinned?'取消置顶':'置顶' }}</button><button :aria-label="`重命名会话：${c.title}`" :disabled="busy || changingHistory" @click="renameConversation(c)">重命名</button><button class="delete-chat" :aria-label="`删除会话：${c.title}`" :disabled="busy || changingHistory" @click="deleteConversation(c)">删除</button></div>
          <button :class="['history-item',{selected:current?.conversationId===c.conversationId}]" :disabled="busy || changingHistory" @click="openConversation(c)"><span>{{ c.title }}</span><small><b v-if="c.pinned" class="pinned-label">置顶 · </b>{{ c.agentNameSnapshot }} · {{ new Date(c.updatedAt).toLocaleDateString('zh-CN') }}</small></button>
          <button v-if="revealedId!==c.conversationId" :id="`history-more-${c.conversationId}`" class="history-more" :aria-label="`会话操作：${c.title}`" :disabled="busy || changingHistory" @click.stop="more(c)">⋯</button>
        </div></template><p v-if="search && !filteredConversations.length" class="empty-history">没有找到相关会话</p><p v-if="!conversations.length && !loading" class="empty-history">你的思路，从这里开始。</p>
      </div>
      <div class="local-note"><span aria-hidden="true">◎</span><p>聊天正文保存在本机<br><small>换设备或清理浏览器可能丢失，请主动备份。</small></p></div>
      <button class="text-button backup-toggle" aria-label="历史与备份设置" aria-controls="backup-tools" @click="showTools=!showTools" :aria-expanded="showTools">{{ showTools?'收起历史与备份设置 ▴':'历史与备份设置 ▾' }}</button>

    </aside>
    <section class="chat-panel" aria-label="AI 聊天" :inert="showTools || showHistory && mobile">
      <div class="chat-toolbar"><button ref="historyTrigger" class="secondary mobile-only" @click="showHistory=true">本机历史</button><div class="agent-selector"><label for="agent-select">当前助手</label><AssistantSelect id="agent-select" :model-value="selectedAgentId" :options="agentOptions" :disabled="busy || loading || changingHistory" @change="newConversation" /></div><span :class="['mode-badge',{real:session.providerMode!=='unconfigured'}]">{{ modeLabel }}</span><button class="text-button refresh-button" :disabled="busy" @click="refreshAgents().catch(e=>error=errorText(e))">更新助手列表</button></div>
      <div class="privacy-strip">问题和必要上下文会临时发送服务器及模型。AI 内容请核实，助手不会执行实际业务。</div>
      <p v-if="error && !showHistory && !showTools" class="banner error" role="alert">{{ error }}</p><p v-if="notice && !showHistory && !showTools" class="banner notice" role="status">{{ notice }}</p>
      <div v-if="storageFailed" class="banner error">本机存储不可用，已暂停新请求。请保留页面并先导出可读取的历史；不会自动清库。<button class="text-button" @click="exportHistory">尝试导出</button></div>
      <div ref="transcript" class="transcript" @scroll="trackScroll">
        <div v-if="loading" class="welcome"><p>正在加载本机工作台…</p></div>
        <div v-else-if="historyLoading" class="history-loading" role="status">正在读取本机对话…</div><div v-else-if="historyError" class="history-loading"><p>{{ historyError }}</p><button class="secondary" @click="current&&openConversation(current)">重新读取对话</button></div><div v-else-if="current&&!messages.length" class="history-loading">此会话暂无消息。<button class="text-button" @click="newConversation()">开始新会话</button></div>
        <div v-else-if="!messages.length" class="welcome">
          <h1>今天需要什么帮助？</h1><p class="muted">选择助手，或直接输入问题。</p>
          <div class="starter-questions"><button v-for="text in starterQuestions(agentName)" :key="text" class="secondary" @click="question=text">{{ text }}</button></div>
          <div class="agent-grid"><button v-for="(a,index) in agents" :key="a.id" :class="['agent-card',{active:selectedAgentId===a.id}]" @click="newConversation(a.id)"><span class="agent-number">0{{ index+1 }}</span><strong>{{ a.name }}</strong><span>{{ purposeFor(a) }}</span><small>开始文字问答 <span aria-hidden="true">↗</span></small></button></div>
          <p v-if="!agents.length" class="muted">暂无启用的助手，请联系管理员。</p>
        </div>
        <template v-else>
          <div class="conversation-meta"><span>{{ agentName }} · 会话版本 {{ version?.version ? `v${version.version}` : current?.agentVersionId.slice(0,8) }}</span><button class="text-button" :disabled="busy" @click="newConversation()">用最新设置开始新会话</button></div>
          <p v-if="readOnly" class="banner notice">{{ versionChecking ? '正在核验原版本…':'原助手或版本不可用，本机会话只读。不会自动切换版本。' }}</p>
          <article v-for="message in messages" :key="message.messageId" :class="['message',message.role]"><div class="message-avatar" aria-hidden="true">{{ message.role==='user' ? '我':'AI' }}</div><div class="message-body"><div class="message-label">{{ message.role==='user' ? '你':agentName }}<span v-if="message.role==='assistant'">{{ statusLabel[message.status] }}</span></div><MarkdownMessage v-if="message.role==='assistant' && message.content" :content="message.content" :final="!['pending','streaming'].includes(message.status)" /><p v-else class="message-text">{{ message.content || (message.status==='pending' || message.status==='streaming' ? '正在思考…':'') }}</p><p v-if="message.role==='assistant' && !['succeeded','pending','streaming'].includes(message.status)" class="system-notice" role="status">{{ failureText(message) }}<small v-if="!storageFailed">问题已保存在本机。</small><small v-else>本机保存失败，请先复制问题保存。</small></p><button v-if="message.role==='assistant' && message.content" class="text-button copy-reply" @click="copyReply(message.content)">复制回复</button><div v-if="message.role==='assistant' && !['succeeded','pending','streaming'].includes(message.status)" class="message-actions"><button v-if="message.requestId" class="text-button" :disabled="busy" @click="queryStatus(message)">查询服务器状态</button><button class="text-button" :disabled="!canSend" @click="retry(message)">另行尝试（新请求）</button></div></div></article>
        </template>
      </div>
      <button v-if="!followLatest && messages.length" class="jump-latest secondary" @click="jumpLatest">回到最新 ↓</button>
      <aside v-if="guest && trial" class="trial-panel" aria-label="游客体验额度">
        <div><button type="button" class="text-button quota-summary" aria-label="游客体验规则" @click="trialRules"><strong>游客体验 · 剩余 {{ trial.remaining }} / {{ trial.limit }} 轮</strong></button><button type="button" class="text-button" :disabled="busy||trialChecking" @click="refreshTrial(true)">{{ trialChecking?'查询中…':'查询剩余次数' }}</button></div>
        <p v-if="trialNotice" class="trial-notice" role="status">{{ trialNotice }}</p>
        <p v-if="!trial.enabled" role="status">游客体验已暂停，已有记录仍可查看。</p>
        <p v-else-if="trial.remaining===0" role="status">体验次数已用完，已有记录仍可查看、复制或备份。</p>
        <p v-if="trial.held">{{ trial.held }} 轮结果待核对，暂占额度，不会自动重发。</p><p v-if="trial.reserved">{{ trial.reserved }} 轮正在处理，请稍后刷新额度。</p>
        <p v-if="trialError" class="error" role="alert">{{ trialError }}</p>
        <a v-if="session.wechatConfigured" class="trial-login" href="/chat?login=wechat">微信登录继续使用</a><p v-else-if="!trial.canChat">微信登录暂时不可用，请稍后重试。</p>
        
      </aside>
      <form class="composer" @submit.prevent="submitComposer">
        <label class="sr-only" for="question">输入问题</label>
        <textarea id="question" ref="questionInput" v-model="question" rows="2" maxlength="4000" enterkeyhint="send"
          :disabled="!canEdit" :placeholder="readOnly ? '此历史为只读，请新建会话':`向${agentName}提问…`"
          @keydown="composerEvents.keydown" @keyup="composerEvents.keyup" @beforeinput="composerEvents.beforeinput"
          @compositionstart="composerEvents.compositionStart" @compositionend="composerEvents.compositionEnd"
          @input="composerEvents.input" @blur="composerEvents.blur"></textarea>
        <div class="composer-footer">
          <span>{{ question.length }} / 4000 <span class="desktop-only">· Enter 发送 · Shift + Enter 换行</span></span>
          <div class="composer-actions">
            <button type="button" class="text-button" :disabled="!canEdit" @mousedown.prevent @click="insertNewline">换行</button>
            <button v-if="busy" type="button" class="secondary" @click="controller?.abort()">停止生成</button>
            <button v-else :disabled="!canSend || !question.trim()" type="submit">发送 <span aria-hidden="true">↑</span></button>
          </div>
        </div>
      </form>
      <p class="chat-footnote">AI 生成内容仅供参考 · 历史仅在本机，不提供自动跨设备恢复</p>
    </section>
    <div v-if="undo" class="undo-toast" role="status">会话已删除，10 秒内可撤销<button class="text-button" @click="undoDelete">撤销删除</button></div>
      <Teleport to="body"><dialog ref="backupDialog" id="backup-tools" class="backup-tools backup-dialog" aria-labelledby="backup-title" @cancel.prevent="showTools=false" @keydown.esc.stop><div class="panel-heading"><h2 id="backup-title">历史与备份设置</h2><button type="button" class="text-button" @click="showTools=false">关闭备份设置</button></div><p v-if="error" class="error" role="alert">{{ error }}</p><p v-if="notice" role="status">{{ notice }}</p><button class="secondary" :disabled="busy || changingHistory" @click="exportHistory">备份聊天</button><input ref="importInput" hidden aria-label="选择 JSON 备份" type="file" accept=".json,application/json" @change="importHistory"><button class="secondary" :disabled="busy || changingHistory" @click="importInput?.click()">恢复备份</button><p class="fineprint">备份为明文 JSON，请妥善保管。最多 5 MB / 200 会话 / 5000 消息；选择文件后确认恢复，重复记录不会覆盖。</p><button class="danger-button" :disabled="busy || changingHistory" @click="clearHistory">清空当前账号本机历史</button></dialog></Teleport>
    <ChatDialog ref="dialog" />
  </main>
</template>

<style scoped>
.trial-panel{flex:none;margin:8px 24px 0;padding:10px 14px;border-radius:10px;background:#eef4eb;font-size:13px;line-height:1.6}.trial-panel>div{display:flex;align-items:center;justify-content:space-between;gap:8px;flex-wrap:wrap}.trial-panel p{margin:4px 0}.trial-panel small{display:block;color:#53665b}.trial-login{display:inline-block;margin:6px 0;text-decoration:underline}@media(max-width:768px){.trial-panel{margin:4px 10px 0;padding:8px 10px;font-size:12px}}
</style>

