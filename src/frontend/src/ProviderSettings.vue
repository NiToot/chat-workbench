<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { api, errorText } from './api';
import ChatDialog from './ChatDialog.vue';
import type { Session } from './types';

const dialog=ref<InstanceType<typeof ChatDialog>>();
const props=defineProps<{session:Session}>();
const emit=defineEmits<{(event:'saved'):void;(event:'dirty-change',value:boolean):void}>();
type Backup={id:string;endpoint:string;keyConfigured:boolean};
type Configuration={endpoint:string;model:string;keyConfigured:boolean;revision:number;tests?:Array<{route:string;ok:boolean;testedAt:string;revision:number}>;backups?:Backup[]};
type BackupForm={id?:string;endpoint:string;apiKey:string;localId:number};
let nextId=0;
const form=reactive({endpoint:'',model:'',apiKey:'',revision:0,backups:[] as BackupForm[]});
const saved=ref<Configuration>();
const ready=ref(false),busy=ref(false),error=ref(''),notice=ref('');
const tested=reactive<Record<string,boolean>>({});
const snapshot=ref('');
const dirty=computed(()=>JSON.stringify(form)!==snapshot.value);
watch(dirty,value=>emit('dirty-change',value),{flush:'sync'});
const testedAt=reactive<Record<string,string>>({});
const primaryConfigured=computed(()=>Boolean(saved.value?.endpoint && saved.value?.model && saved.value?.keyConfigured));
function apply(config:Configuration) {
  saved.value=config;
  Object.assign(form,{endpoint:config.endpoint,model:config.model,revision:config.revision,apiKey:'',backups:(config.backups || []).map(b=>({id:b.id,endpoint:b.endpoint,apiKey:'',localId:nextId++}))});
  snapshot.value=JSON.stringify(form);
  Object.keys(tested).forEach(key=>delete tested[key]);Object.keys(testedAt).forEach(key=>delete testedAt[key]);
  for(const test of config.tests||[])if(test.revision===config.revision){tested[test.route]=test.ok;testedAt[test.route]=test.testedAt;}
}
function backupConfigured(id?:string) { return Boolean(id && saved.value?.model && saved.value.backups?.some(b=>b.id===id && b.endpoint && b.keyConfigured)); }
function move(index:number,direction:number) {
  const target=index+direction;
  if(target<0 || target>=form.backups.length) return;
  const row=form.backups.splice(index,1)[0]!;
  form.backups.splice(target,0,row);
}
function validEndpoint(value:string) {
  try { const url=new URL(value);return url.protocol==='https:' && !url.username && !url.password && !url.search && !url.hash; }
  catch { return false; }
}
function requestEndpoint(value:string) {
  if(!validEndpoint(value)) return '';
  const base=value.trim().replace(/\/+$/,'');
  return base.endsWith('/responses')?base:`${base}/responses`;
}
async function load() {
  if(ready.value&&dirty.value&&await dialog.value!.ask({title:'重新读取平台配置',message:'修改尚未保存，重新读取将放弃这些修改。继续？',confirmLabel:'放弃并读取'})===null)return;
  busy.value=true;error.value='';notice.value='';
  try { apply(await api<Configuration>('/api/admin/provider',props.session));ready.value=true; }
  catch(e) { error.value=errorText(e); }
  finally { busy.value=false; }
}
async function save(event?:Event) {
  const testAfter=(event as SubmitEvent|undefined)?.submitter?.getAttribute('data-test-after')==='true';let success=false;
  error.value='';notice.value='';
  if(![form.endpoint,...form.backups.map(b=>b.endpoint)].every(validEndpoint)) {
    error.value='请填写有效的 HTTPS 基础地址或 Responses 完整接口地址，不含用户名、密码、查询参数或锚点。';return;
  }
  busy.value=true;
  try {
    apply(await api<Configuration>('/api/admin/provider',props.session,'PUT',{
      mode:'responses',endpoint:form.endpoint,model:form.model,apiKey:form.apiKey,revision:form.revision,
      backups:form.backups.map(({id,endpoint,apiKey})=>({...id ? {id}:{},endpoint,apiKey}))
    }));
    notice.value='配置已保存并生效。模型变更后请在前台刷新角色并新建会话。';
    emit('saved');success=true;
  } catch(e) { error.value=errorText(e); }
  finally { busy.value=false; }
  if(success&&testAfter)await testConnection('primary','主用接口');
}
async function testConnection(route:string,label:string) {
  if(dirty.value||busy.value)return;
  busy.value=true;error.value='';notice.value='';
  try {
    const result=await api<{ok:boolean;model:string;revision:number;route:string;testedAt:string}>(`/api/admin/provider/test?route=${encodeURIComponent(route)}&revision=${saved.value?.revision}`,props.session,'POST',{});
    if(!result.ok) throw new Error(`${label}连接测试失败。`);
    tested[route]=true;testedAt[route]=result.testedAt||new Date().toISOString();
    notice.value=`${label}连接测试成功，模型 ${result.model}（已保存配置版本 ${result.revision}）。`;
  } catch(e) { tested[route]=false;testedAt[route]=new Date().toISOString();error.value=errorText(e); }
  finally { busy.value=false; }
}
onMounted(load);
</script>

<template>
  <section class="admin-section">
    <div class="panel-heading"><h2>模型平台配置</h2><button class="secondary" :disabled="busy" @click="load">重新读取配置</button></div>
    <p v-if="error" class="banner error" role="alert">{{ error }}</p>
    <p v-if="notice" class="banner notice" role="status">{{ notice }}</p>
    <form v-if="ready" class="agent-editor" @submit.prevent="save">
      <fieldset :disabled="busy" class="provider-fields">
        <label>模型名称<input v-model.trim="form.model" required maxlength="150" placeholder="填写账户可用的模型名称，所有接口共用"></label><p class="fineprint">模型名称请从平台复制实际可用的模型 ID，不是自定义配置名称。</p>
        <div class="provider-route">
          <div class="panel-heading"><h3>主用接口</h3><span>{{ !primaryConfigured?'未配置完整':tested.primary===true?'上次测试通过':tested.primary===false?'上次测试失败':'已配置 · 待测试' }}</span></div>
          <p v-if="testedAt.primary" class="fineprint">上次测试：{{ new Date(testedAt.primary).toLocaleString() }} · 已保存版本 {{ saved?.revision }}{{ dirty ? '（不代表未保存的修改）':'' }}</p><div class="form-grid">
            <label class="full-width">API 地址<input v-model.trim="form.endpoint" type="url" required maxlength="2000" placeholder="https://gateway.example"></label>
            <label class="full-width">SK 密钥<input v-model="form.apiKey" type="password" autocomplete="new-password" maxlength="4096" :required="!saved?.keyConfigured" :placeholder="saved?.keyConfigured?'已配置，留空保留原密钥':'输入模型平台 SK'"></label>
          </div>
          <p v-if="requestEndpoint(form.endpoint)" class="fineprint">实际请求地址：{{ requestEndpoint(form.endpoint) }}</p><button type="button" class="secondary" :disabled="!primaryConfigured || dirty" @click="testConnection('primary','主用接口')">测试主用接口</button>
        </div>
        <div v-for="(backup,index) in form.backups" :key="backup.localId" class="provider-route" data-testid="backup-route">
          <div class="panel-heading"><h3>备用接口 {{ index+1 }}</h3><span>{{ !backupConfigured(backup.id)?'未配置完整':tested[backup.id!]===true?'上次测试通过':tested[backup.id!]===false?'上次测试失败':'已配置 · 待测试' }}</span></div>
          <p v-if="backup.id && testedAt[backup.id]" class="fineprint">上次测试：{{ new Date(testedAt[backup.id]!).toLocaleString() }} · 已保存版本 {{ saved?.revision }}</p><div class="form-grid">
            <label class="full-width">备用 {{ index+1 }} API 地址<input v-model.trim="backup.endpoint" type="url" required maxlength="2000" placeholder="https://备用域名"></label>
            <label class="full-width">备用 {{ index+1 }} SK 密钥<input v-model="backup.apiKey" type="password" autocomplete="new-password" maxlength="4096" :required="!backupConfigured(backup.id)" :placeholder="backupConfigured(backup.id)?'已配置，留空保留原密钥':'输入备用接口 SK'"></label>
          </div>
          <p v-if="requestEndpoint(backup.endpoint)" class="fineprint">实际请求地址：{{ requestEndpoint(backup.endpoint) }}</p><div class="route-actions">
            <button type="button" class="secondary" :disabled="!backupConfigured(backup.id) || dirty" @click="testConnection(backup.id!,`备用接口 ${index+1}`)">测试备用 {{ index+1 }}</button>
            <button type="button" class="secondary" :disabled="index===0" :aria-label="`上移备用 ${index+1}`" @click="move(index,-1)">上移</button>
            <button type="button" class="secondary" :disabled="index===form.backups.length-1" :aria-label="`下移备用 ${index+1}`" @click="move(index,1)">下移</button>
            <button type="button" class="secondary" :aria-label="`删除备用 ${index+1}`" @click="form.backups.splice(index,1)">删除</button>
          </div>
        </div>
        <button type="button" class="secondary" :disabled="form.backups.length>=4" @click="form.backups.push({endpoint:'',apiKey:'',localId:nextId++})">添加备用接口（{{ form.backups.length }}/4）</button>
        <p class="fineprint">接口按主用、备用顺序，仅在连接失败或明确 HTTP 失败时切换；收到回复后中断不再切换。</p>
        <p class="fineprint">支持平台提供的基础地址，也支持 /responses 完整地址；不会自动添加 /v1。SK 加密保存，留空保留原密钥。连接测试使用已保存配置，发送一次小额请求，可能产生费用。</p>
        <p v-if="dirty" class="fineprint">有未保存的修改，请先保存再测试；测试通过不代表之后每次调用都可用。</p>
        <button type="submit" data-test-after="true" class="secondary">保存并测试主接口</button> <button type="submit">{{ busy?'处理中…':'保存平台配置' }}</button>
      </fieldset>
    </form>
  <ChatDialog ref="dialog" /></section>
</template>

<style scoped>
.provider-fields { border:0;padding:0;margin:0;min-width:0; }
.provider-route { border:1px solid var(--line,#e0e5ec);border-radius:12px;padding:16px;margin:16px 0; }
.provider-route h3 { margin:0;font-size:1rem; }
.provider-route .panel-heading { flex-wrap:wrap;gap:8px; }
.provider-route .panel-heading span { font-size:.82rem;color:var(--muted,#64748b); }
.route-actions { display:flex;gap:8px;flex-wrap:wrap; }
.provider-route .form-grid { margin-bottom:12px; }
</style>

