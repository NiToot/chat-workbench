<script setup lang="ts">
import { computed, onMounted, onBeforeUnmount, reactive, ref, watch } from 'vue';
import MarkdownMessage from './MarkdownMessage.vue';
import AssistantSelect from './AssistantSelect.vue';
import ChatDialog from './ChatDialog.vue';
import {requestStates,statusLabel,metadataValue} from './metadataPresentation';
import {purposeFor} from './chatExperience';
import ProviderSettings from './ProviderSettings.vue';
import GuestSettings from './GuestSettings.vue';
import { api, errorText } from './api';
import type { Agent, AgentVersion, RequestMetadata, Session, Stats } from './types';

const props=defineProps<{session:Session}>(),emit=defineEmits<{(event:'session-change'):void}>();
const dialog=ref<InstanceType<typeof ChatDialog>>();
async function confirmAction(message:string,title='放弃未保存的修改',confirmLabel='确认放弃'){return await dialog.value!.ask({title,message,confirmLabel})!==null;}
type AdminTab='overview'|'agents'|'requests'|'users'|'provider'|'guest';
const tabStorageKey=`workbench-admin-tab:${props.session.appScope}`;
function rememberedTab():AdminTab {
  try {const value=sessionStorage.getItem(tabStorageKey);if(value && ['overview','agents','requests','users','provider','guest'].includes(value)) return value as AdminTab;} catch { /* Navigation still works when browser storage is unavailable. */ }
  return 'agents';
}
const password=ref(''),error=ref(''),notice=ref(''),busy=ref(false),tab=ref<AdminTab>(rememberedTab());
watch(tab,value=>{try {sessionStorage.setItem(tabStorageKey,value);} catch { /* Keep the current in-memory selection. */ }});
const agents=ref<Agent[]>([]),versions=ref<AgentVersion[]>([]),stats=ref<Stats|null>(null),users=ref<Array<Record<string,unknown>>>([]),requests=ref<RequestMetadata[]>([]),detail=ref<RequestMetadata|null>(null);
const page=ref(0),size=ref(20),total=ref(0),filterStatus=ref(''),filterAgent=ref(''),editingId=ref(''),editing=ref(false),upload=ref<HTMLInputElement>();
const form=reactive({name:'',description:'',prompt:'',model:'',enabled:true});
const baseline=ref(''),providerDirty=ref(false),guestDirty=ref(false),savedAgent=ref('');
const editorDirty=computed(()=>editing.value && JSON.stringify(form)!==baseline.value);
async function mayLeave(){return !(editorDirty.value||providerDirty.value||guestDirty.value)||await confirmAction('修改尚未保存，确定放弃这些修改？');}
async function selectTab(next:AdminTab){if(busy.value||next===tab.value||!await mayLeave())return;closeDetail();editing.value=false;form.prompt='';providerDirty.value=false;guestDirty.value=false;tab.value=next;if(next==='requests')void loadSection('requests');}
async function closeEditor(){if(editorDirty.value&&!await confirmAction('修改尚未保存，确定放弃这些修改？'))return;editing.value=false;form.prompt='';}
function beforeLeave(event:BeforeUnloadEvent){if(editorDirty.value||providerDirty.value||guestDirty.value){event.preventDefault();event.returnValue='';}}
const promptBytes=computed(()=>new TextEncoder().encode(form.prompt).byteLength);
const validForm=computed(()=>form.name.trim().length>0 && form.name.length<=100 && form.description.length<=500 && form.prompt.trim().length>0 && promptBytes.value<=100*1024 && (props.session.models.includes(form.model) || (!props.session.models.length && !form.model)));
const agentRows=computed(():Array<Agent|null>=>editing.value && !editingId.value ? [null,...agents.value] : agents.value);
const statusOptions=[{value:'',label:'全部状态'},...Object.entries(requestStates).map(([value,label])=>({value,label}))];
const agentFilterOptions=computed(()=>[{value:'',label:'全部助手'},...agents.value.map(a=>({value:a.id,label:a.name}))]);
const modelOptions=computed(()=>props.session.models.map(value=>({value,label:value})));
const fields:[keyof RequestMetadata,string][]=[['id','请求标识'],['requestId','请求标识'],['clientRequestId','客户端提交标识'],['userId','用户标识'],['agentId','助手标识'],['agentVersionId','版本标识'],['model','模型'],['provider','接口协议'],['providerRoute','实际接口'],['attemptedRoutes','尝试顺序'],['status','状态'],['receivedAt','受理时间'],['createdAt','创建时间'],['latencyMs','耗时（毫秒）'],['inputTokens','输入 Token'],['outputTokens','输出 Token'],['errorCode','错误码']];
const show=(value:unknown)=>value===null || value===undefined ? '未提供' : String(value);

async function run(work:()=>Promise<void>) { busy.value=true; error.value=''; notice.value=''; try { await work(); } catch(e) { error.value=errorText(e); } finally { busy.value=false; } }
async function login() { await run(async()=>{ await api('/api/admin/login',props.session,'POST',{password:password.value}); password.value=''; emit('session-change'); }); }
async function logout() { if(!await mayLeave())return;await run(async()=>{ await api('/api/admin/logout',props.session,'POST',{}); emit('session-change'); }); }
type DataSection='agents'|'overview'|'users'|'requests';
const readBusy=reactive<Record<DataSection,boolean>>({agents:false,overview:false,users:false,requests:false});
const readErrors=reactive<Record<DataSection,string>>({agents:'',overview:'',users:'',requests:''});
const activeDataSection=computed<DataSection>(()=>tab.value==='provider'||tab.value==='guest'?'agents':tab.value);
async function loadRequests(targetPage=page.value) {
  closeDetail();
  const query=new URLSearchParams({page:String(targetPage),status:filterStatus.value,agentId:filterAgent.value});
  const data=await api<{items:RequestMetadata[];total:number;page:number;size:number}>(`/api/admin/model-requests?${query}`,props.session);
  requests.value=data.items; total.value=data.total; page.value=data.page; size.value=data.size;
}
async function providerSaved() {
  try {const current=await api<Session>('/api/session');props.session.models=current.models;props.session.providerMode=current.providerMode;await loadAll();}
  catch(e){error.value='配置已保存，页面状态刷新失败：'+errorText(e);}
}
async function loadSection(section:DataSection,targetPage=page.value) {
 if(readBusy[section])return;
 readBusy[section]=true;readErrors[section]='';
 try {
  if(section==='agents')agents.value=await api<Agent[]>('/api/admin/agents',props.session);
  else if(section==='overview')stats.value=await api<Stats>('/api/admin/model-stats',props.session);
  else if(section==='users')users.value=await api<Array<Record<string,unknown>>>('/api/admin/users',props.session);
  else await loadRequests(targetPage);
 }catch(e){readErrors[section]='读取失败，已保留上次可用数据。'+errorText(e);}
 finally{readBusy[section]=false;}
}
async function loadAll() {
  await Promise.all((['agents','overview','users','requests'] as DataSection[]).map(section=>loadSection(section)));
}
function expandEditor(element:Element) { const el=element as HTMLElement; const height=el.scrollHeight; el.style.height='0px'; void el.offsetHeight; el.style.height=`${height}px`; }
function finishExpand(element:Element) { (element as HTMLElement).style.height='auto'; }
function prepareCollapse(element:Element) { const el=element as HTMLElement; el.style.height=`${el.scrollHeight}px`; void el.offsetHeight; }
function collapseEditor(element:Element) { (element as HTMLElement).style.height='0px'; }
function prepareDetailCollapse(element:Element){const panel=element.querySelector('.editor-collapse');if(panel)prepareCollapse(panel);(element as HTMLElement).inert=true;}
function collapseDetail(element:Element){const panel=element.querySelector('.editor-collapse');if(panel)collapseEditor(panel);}
function closeDetailFromPanel(){const id=detailId.value;closeDetail();document.getElementById('request-toggle-'+id)?.focus({preventScroll:true});}
async function createAgent() { if(!await mayLeave())return;editingId.value=''; editing.value=true; versions.value=[]; Object.assign(form,{name:'',description:'',prompt:'',model:props.session.models[0] || '',enabled:false});baseline.value=JSON.stringify(form); }
async function editAgent(agent:Agent) {
  if(editing.value&&editingId.value===agent.id){await closeEditor();return;}
  if(!await mayLeave())return;await run(async()=>{
    const history=await api<AgentVersion[]>(`/api/admin/agents/${agent.id}/versions`,props.session);
    versions.value=history; editingId.value=agent.id; editing.value=true;
    const current=history.find(v=>v.id===agent.currentVersionId) || history.find(v=>v.version===agent.version);
    Object.assign(form,{name:agent.name,description:agent.description,prompt:agent.prompt ?? current?.prompt ?? '',model:agent.model,enabled:agent.enabled});baseline.value=JSON.stringify(form);
  });
}
async function uploadPrompt(event:Event) {
  const input=event.target as HTMLInputElement,file=input.files?.[0]; if(!file) return;
  error.value='';
  try {
    if(!/\.(txt|md)$/i.test(file.name)) throw new Error('只支持 UTF-8 .txt 或 .md 纯文本。');
    if(file.size>100*1024) throw new Error('提示词文件不能超过 100 KB。');
    form.prompt=new TextDecoder('utf-8',{fatal:true}).decode(await file.arrayBuffer());
    notice.value='文件已在本机读取，请预览编辑后保存。';
  } catch(e) { error.value=errorText(e); }
  finally { input.value=''; }
}
async function saveAgent() {
  if(!validForm.value || busy.value || readBusy.agents) return;
  await run(async()=>{
    const result=await api<{id:string}>(editingId.value ? `/api/admin/agents/${editingId.value}/versions`:'/api/admin/agents',props.session,'POST',{name:form.name,description:form.description,prompt:form.prompt,model:form.model,enabled:form.enabled});
    savedAgent.value=form.enabled ? result.id : '';editing.value=false; form.prompt=''; notice.value='配置已保存为新版本。已有本机会话继续引用原版本。'; await loadSection('agents');
  });
}
async function toggleAgent(agent:Agent) {
  if(busy.value||readBusy.agents)return;
  if(agent.enabled && !await confirmAction(`停用“${agent.name}”将禁止继续生成，已有本地历史仍可查看。确认停用？`,'停用助手','确认停用')) return;
  if(busy.value||readBusy.agents)return;
  await run(async()=>{ await api(`/api/admin/agents/${agent.id}/status`,props.session,'PATCH',{enabled:!agent.enabled}); notice.value='助手状态已更新。'; await loadSection('agents'); });
}
const detailId=ref(''),detailBusy=ref(false),detailError=ref('');let detailRead:AbortController|undefined;
function closeDetail(){detailRead?.abort();detailRead=undefined;detailId.value='';detail.value=null;detailBusy.value=false;detailError.value='';}
async function requestDetail(row:RequestMetadata,retry=false) {
  const id=row.id || row.requestId; if(!id) return;
  if(detailId.value===id&&!retry){closeDetail();return;}
  closeDetail();detailId.value=id;detailBusy.value=true;
  const controller=new AbortController();detailRead=controller;
  try{const value=await api<RequestMetadata>(`/api/admin/model-requests/${id}`,props.session,'GET',undefined,controller.signal);if(detailRead===controller)detail.value=value;}
  catch(e){if(detailRead===controller&&!controller.signal.aborted)detailError.value=errorText(e);}
  finally{if(detailRead===controller)detailBusy.value=false;}
}
function resetFilter() { void loadSection('requests',0); }
function changePage(delta:number) { void loadSection('requests',page.value+delta); }
onMounted(()=>{window.addEventListener('beforeunload',beforeLeave);if(props.session.admin) void loadAll();});
onBeforeUnmount(()=>{closeDetail();window.removeEventListener('beforeunload',beforeLeave);});
</script>

<template>
  <main v-if="!session.admin" class="login-card">
    <p class="eyebrow">管理工作台</p><h1>管理工作台</h1><p class="muted">使用独立管理员密码登录。</p><form @submit.prevent="login"><label for="admin-password">管理员密码</label><input id="admin-password" v-model="password" type="password" required maxlength="200" autocomplete="current-password"><p v-if="error" class="error" role="alert">{{ error }}</p><button :disabled="busy || !password">{{ busy ? '正在登录…':'登录后台' }}</button></form><p class="fineprint">后台可管理 助手配置、查看用户标识及调用元数据。</p>
  </main>
  <main v-else class="admin-workspace">
    <div class="admin-heading"><div><p class="eyebrow">管理工作台</p><h1>让每一次调用，清晰可见。</h1><p class="muted">管理配置与调用元数据，聊天历史留在用户本机。</p></div><div><span :class="['mode-badge',{real:session.providerMode!=='unconfigured'}]">{{ session.providerMode==='unconfigured' ? '待配置 API':'API 已配置' }}</span><button class="text-button" :disabled="busy" @click="logout">退出后台</button></div></div>
    <p v-if="error" class="banner error" role="alert">{{ error }}</p><p v-if="notice" class="banner notice" role="status">{{ notice }}</p>
    <p v-if="readErrors[activeDataSection]" class="banner error" role="alert">{{ readErrors[activeDataSection] }}<button class="text-button" :disabled="readBusy[activeDataSection]" @click="loadSection(activeDataSection)">重新读取本栏</button></p><p v-if="readBusy[activeDataSection]" role="status">正在更新本栏数据…</p>
    <nav class="admin-tabs" aria-label="后台功能"><button :aria-current="tab==='overview' ? 'page':undefined" @click="selectTab('overview')">概览</button><button :aria-current="tab==='agents' ? 'page':undefined" @click="selectTab('agents')">助手配置</button><button :aria-current="tab==='requests' ? 'page':undefined" @click="selectTab('requests')">调用元数据</button><button :aria-current="tab==='users' ? 'page':undefined" @click="selectTab('users')">用户标识</button><button :aria-current="tab==='provider' ? 'page':undefined" @click="selectTab('provider')">模型平台配置</button><button :aria-current="tab==='guest' ? 'page':undefined" @click="selectTab('guest')">游客体验</button><button class="text-button" :disabled="busy" @click="loadAll">刷新数据</button></nav>
    <div v-if="stats && tab==='overview'" class="stats-grid"><div><span>受理请求</span><strong>{{ stats.total }}</strong></div><div><span>实际派发</span><strong>{{ stats.dispatched ?? 0 }}</strong></div><div><span>成功 / 失败 / 未知</span><strong class="compact-stat">{{ stats.succeeded ?? 0 }} / {{ stats.failed ?? 0 }} / {{ stats.unknown ?? 0 }}</strong></div><div><span>已知输入 / 输出 Token</span><strong class="compact-stat">{{ show(stats.inputTokens) }} / {{ show(stats.outputTokens) }}</strong><small>用量缺失：输入 {{ stats.inputUsageMissingCount ?? 0 }} 次 / 输出 {{ stats.outputUsageMissingCount ?? 0 }} 次</small></div></div>
    <details v-if="stats && tab==='overview'" class="stats-breakdowns"><summary>近30天调用分布 <small>受理次数 · UTC</small></summary><p v-if="stats.breakdownSince" class="fineprint">统计自 {{ new Date(stats.breakdownSince).toLocaleDateString('zh-CN',{timeZone:'UTC'}) }} UTC 起。</p><div class="breakdown-grid"><section><h3>按日期（UTC）</h3><div class="breakdown-scroll"><table><thead><tr><th>日期</th><th>请求数</th></tr></thead><tbody><tr v-for="row in stats.byDay || []" :key="row.date"><td>{{ row.date }}</td><td>{{ row.total }}</td></tr><tr v-if="!stats.byDay?.length"><td colspan="2" class="empty-table">暂无维度数据</td></tr></tbody></table></div></section><section><h3>按助手</h3><div class="breakdown-scroll"><table><thead><tr><th>助手</th><th>请求数</th></tr></thead><tbody><tr v-for="row in stats.byAgent || []" :key="row.agentId"><td>{{ row.name }}</td><td>{{ row.total }}</td></tr><tr v-if="!stats.byAgent?.length"><td colspan="2" class="empty-table">暂无维度数据</td></tr></tbody></table></div></section><section><h3>按模型</h3><div class="breakdown-scroll"><table><thead><tr><th>模型</th><th>请求数</th></tr></thead><tbody><tr v-for="row in stats.byModel || []" :key="row.model"><td class="mono">{{ row.model }}</td><td>{{ row.total }}</td></tr><tr v-if="!stats.byModel?.length"><td colspan="2" class="empty-table">暂无维度数据</td></tr></tbody></table></div></section></div></details>

    <GuestSettings v-if="tab==='guest'" :session="session" :agents="agents" @dirty-change="guestDirty=$event" />
    <ProviderSettings v-if="tab==='provider'" :session="session" @saved="providerSaved" @dirty-change="providerDirty=$event" />
    <section v-if="tab==='agents'" class="admin-section">
      <div class="panel-heading"><h2>角色与提示词</h2><button :disabled="busy" @click="createAgent">＋ 新建助手</button></div>
      <p v-if="savedAgent" class="notice">已保存。<a :href="`/chat?agent=${encodeURIComponent(savedAgent)}`" target="_blank" rel="noopener">打开此助手试聊 ↗</a>（前台需独立微信登录或使用获准的游客体验）</p><div class="admin-agent-list">
        <div v-for="a in agentRows" :key="a?.id || 'new-agent'" class="admin-agent-entry" :data-agent-id="a?.id || 'new-agent'">
          <article v-if="a" class="admin-agent"><div><span :class="['status-dot',{disabled:!a.enabled}]" aria-hidden="true"></span><strong>{{ a.name }}</strong><small>v{{ a.version }} · {{ a.enabled ? '已启用':'已停用' }}</small><p>{{ purposeFor(a) }}</p><span class="fineprint">{{ a.model || '待配置模型' }}</span></div><div class="inline-actions"><button class="secondary" :disabled="busy" :aria-expanded="editing && editingId===a.id" @click="editAgent(a)">编辑 / 版本</button><button class="text-button" :disabled="busy||readBusy.agents" @click="toggleAgent(a)">{{ a.enabled ? '停用':'启用' }}</button></div></article>
          <Transition appear name="editor-expand" @enter="expandEditor" @after-enter="finishExpand" @before-leave="prepareCollapse" @leave="collapseEditor">
            <div v-if="editing && editingId===(a?.id || '')" class="editor-collapse"><form class="agent-editor" :inert="!editing || editingId!==(a?.id || '')" @submit.prevent="saveAgent"><div class="panel-heading"><h2>{{ editingId ? '保存新版本':'新建助手' }}</h2><button class="text-button" type="button" @click="closeEditor">关闭</button></div><div class="form-grid"><label>名称<input v-model="form.name" required maxlength="100"></label><div class="field-label">白名单模型<AssistantSelect v-model="form.model" label="白名单模型" menu-label="选择模型" empty-label="请先配置 API 模型" :options="modelOptions" /></div><label class="full-width">说明<textarea v-model="form.description" maxlength="500" rows="2"></textarea></label></div><div class="panel-heading"><label :for="`prompt-editor-${a?.id || 'new'}`">系统提示词 · 纯文本预览与编辑</label><input :ref="el=>{upload=el as HTMLInputElement|undefined}" class="sr-only" type="file" accept=".md,.txt,text/plain,text/markdown" aria-label="上传提示词" @change="uploadPrompt"><button type="button" class="secondary" @click="upload?.click()">上传 .md / .txt</button></div><textarea :id="`prompt-editor-${a?.id || 'new'}`" v-model="form.prompt" class="prompt-editor" rows="12" required spellcheck="false"></textarea><p :class="['fineprint',{error:promptBytes>102400}]">{{ promptBytes }} / 102400 字节 · 上传内容为文本，不执行脚本或工具。</p><details class="prompt-preview"><summary>格式预览</summary><MarkdownMessage :content="form.prompt" :final="true" /></details><label class="check-label"><input v-model="form.enabled" type="checkbox">发布后启用</label><p class="fineprint">每次保存生成不可变版本；旧本机会话不会被静默换版。模型地址和 SK 可在“模型平台配置”中维护。</p><button :disabled="busy || readBusy.agents || !validForm">{{ busy ? '保存中…':'保存新版本' }}</button><details v-if="versions.length"><summary>配置版本历史（{{ versions.length }}）</summary><ol class="version-list"><li v-for="v in versions" :key="v.id"><span>v{{ v.version }} · {{ v.name }} · {{ v.model || '待配置模型' }}</span><time>{{ v.createdAt ? new Date(v.createdAt).toLocaleString('zh-CN'):'' }}</time></li></ol></details></form></div>
          </Transition>
        </div>
      </div>
      <p v-if="!agents.length && !busy" class="muted">尚无 助手配置。</p>
    </section>
    <section v-if="tab==='requests'" class="admin-section">
      <div class="panel-heading"><h2>请求明细</h2><span class="fineprint">仅调用元数据 · 时间为北京时间 · 缺失用量显示“未提供”</span></div>
      <div class="filters">
       <div class="field-label">状态<AssistantSelect v-model="filterStatus" label="状态" menu-label="选择状态" :options="statusOptions" :disabled="busy||readBusy.requests" @change="resetFilter" /></div>
       <div class="field-label">助手<AssistantSelect v-model="filterAgent" label="助手" menu-label="选择助手" :options="agentFilterOptions" :disabled="busy||readBusy.requests" @change="resetFilter" /></div>
      </div>
      <div class="table-scroll"><table><thead><tr><th>请求标识</th><th>受理时间</th><th>状态</th><th>模型</th><th>耗时（毫秒）</th><th>输入 / 输出 Token</th><th>操作</th></tr></thead><tbody>
       <template v-for="row in requests" :key="row.id || row.requestId">
        <tr :class="{'request-expanded':detailId===(row.id||row.requestId)}"><td class="mono">{{ (row.id || row.requestId)?.slice(0,12) }}</td><td>{{ metadataValue('receivedAt',row.receivedAt) }}</td><td><span :class="['metadata-status',row.status]">{{ statusLabel(row.status) }}</span></td><td>{{ row.model }}</td><td>{{ show(row.latencyMs) }}</td><td>{{ show(row.inputTokens) }} / {{ show(row.outputTokens) }}</td><td><button :id="'request-toggle-'+(row.id||row.requestId)" class="text-button" :aria-expanded="detailId===(row.id||row.requestId)" :aria-controls="'request-detail-'+(row.id||row.requestId)" @click="requestDetail(row)">{{ detailId===(row.id||row.requestId)?'收起详情':'元数据详情' }} <span aria-hidden="true">{{ detailId===(row.id||row.requestId)?'▴':'▾' }}</span></button></td></tr>
        <Transition name="detail-row" :duration="280" @before-leave="prepareDetailCollapse" @leave="collapseDetail"><tr v-if="detailId===(row.id||row.requestId)" class="request-detail-row"><td colspan="7">
         <Transition appear name="editor-expand" @enter="expandEditor" @after-enter="finishExpand"><div :id="'request-detail-'+detailId" class="editor-collapse"><section class="metadata-detail" aria-label="请求元数据">
          <div class="panel-heading"><h3>请求元数据</h3><button class="text-button" @click="closeDetailFromPanel">收起详情</button></div>
          <p v-if="detailBusy" role="status">正在读取此条记录…</p><p v-else-if="detailError" class="error" role="alert">{{ detailError }}<button class="text-button" @click="requestDetail(row,true)">重试读取详情</button></p>
          <template v-else-if="detail"><dl><template v-for="[field,label] in fields.filter(([field])=>!['id','requestId','clientRequestId','userId','agentId','agentVersionId'].includes(field))" :key="field"><dt>{{ label }}</dt><dd>{{ metadataValue(field,detail[field]) }}</dd></template></dl>
           <details><summary>技术信息</summary><dl><template v-for="[field,label] in fields.filter(([field])=>['id','clientRequestId','userId','agentId','agentVersionId'].includes(field))" :key="field"><dt>{{ label }}</dt><dd>{{ show(detail[field]) }}</dd></template><dt>原始状态码</dt><dd>{{ detail.status }}</dd></dl></details>
           <p class="fineprint">此记录仅保存调用信息，未采集对话正文。</p>
          </template>
         </section></div></Transition>
        </td></tr></Transition>
       </template><tr v-if="!requests.length&&!readBusy.requests"><td colspan="7" class="empty-table">暂无符合条件的调用</td></tr>
      </tbody></table></div>
      <div class="pagination"><span>共 {{ total }} 条 · 第 {{ page+1 }} 页</span><button class="secondary" :disabled="busy||readBusy.requests||page===0" @click="changePage(-1)">上一页</button><button class="secondary" :disabled="busy||readBusy.requests||(page+1)*size>=total" @click="changePage(1)">下一页</button></div>
    </section>
    <section v-if="tab==='users'" class="admin-section"><div class="panel-heading"><h2>用户标识</h2><span class="fineprint">{{ users.length }} 个标识</span></div><p class="fineprint">微信身份不代表员工身份。此页只显示内部标识、状态和调用计数；匿名身份包括游客体验及旧历史记录，不代表微信授权用户。</p><div class="table-scroll"><table><thead><tr><th>用户标识</th><th>状态</th><th>身份类型</th><th>最近访问</th><th>请求计数</th></tr></thead><tbody><tr v-for="u in users" :key="String(u.id || u.userId)"><td class="mono">{{ u.id || u.userId }}</td><td>{{ u.status==='active'?'正常':u.status==='disabled'?'已停用':'未知状态' }}</td><td>{{ (u.identityKind || u.identity_kind)==='wechat'?'微信用户':'匿名身份' }}</td><td>{{ u.lastSeenAt || u.last_seen_at || '未提供' }}</td><td>{{ show(u.requestCount ?? u.request_count) }}</td></tr><tr v-if="!users.length"><td colspan="5" class="empty-table">暂无用户标识</td></tr></tbody></table></div></section>
  </main>
  <ChatDialog ref="dialog" />
</template>

<style scoped>
.editor-collapse { display:flow-root; }
.detail-row-leave-active .editor-collapse{overflow:hidden;transition:height .28s ease,opacity .28s ease}.detail-row-leave-to .editor-collapse{opacity:0}
.agent-source { display:inline-block; margin-left:1rem; }
.editor-expand-enter-active,.editor-expand-leave-active { overflow:hidden; transition:height .28s ease,opacity .28s ease; }
.editor-expand-enter-from,.editor-expand-leave-to { opacity:0; }
@media (prefers-reduced-motion:reduce) {
  .editor-expand-enter-active,.editor-expand-leave-active,.detail-row-leave-active .editor-collapse { transition:none; }
}
</style>

<style scoped>
.field-label{display:grid;gap:6px;min-width:160px;font-size:14px}.request-detail-row>td{padding:0!important;background:#f6f9f3}.request-detail-row .metadata-detail{margin:0;border:0;border-radius:0;padding:20px 24px}.request-expanded{background:#f1f6ed}.metadata-detail dl{margin:12px 0;overflow-wrap:anywhere}.metadata-detail summary{cursor:pointer;min-height:36px;padding:8px 0}.metadata-status.failed,.metadata-status.rejected{background:#fff0ed;color:#913e31}.metadata-status.unknown,.metadata-status.timeout,.metadata-status.interrupted{background:#fff5da;color:#7e5d18}.metadata-status.streaming,.metadata-status.dispatched,.metadata-status.accepted{background:#edf4fa;color:#305d80}.metadata-status.succeeded{background:#edf5e9;color:#285f44}
</style>
