<script setup lang="ts">
import {computed,onMounted,ref,watch} from 'vue';
import {api,errorText} from './api';
import ChatDialog from './ChatDialog.vue';
import type {Agent,GuestConfig,Session} from './types';
const dialog=ref<InstanceType<typeof ChatDialog>>();
const props=defineProps<{session:Session;agents:Agent[]}>(),emit=defineEmits<{(event:'dirty-change',value:boolean):void}>();
const form=ref<GuestConfig>(),baseline=ref(''),busy=ref(false),error=ref(''),notice=ref('');
const dirty=computed(()=>!!form.value&&JSON.stringify(form.value)!==baseline.value);
watch(dirty,value=>emit('dirty-change',value));
const valid=computed(()=>!!form.value&&Number.isInteger(form.value.limit)&&form.value.limit>=1&&form.value.limit<=1000&&Number.isInteger(form.value.perMinute)&&form.value.perMinute>=1&&form.value.perMinute<=10000&&Number.isInteger(form.value.dailyLimit)&&form.value.dailyLimit>=1&&form.value.dailyLimit<=1000000);
async function load(){if(dirty.value&&await dialog.value!.ask({title:'重新读取游客配置',message:'修改尚未保存，确定放弃修改并重新读取？',confirmLabel:'放弃并读取'})===null)return;busy.value=true;error.value='';notice.value='';try{form.value=await api<GuestConfig>('/api/admin/guest-trial',props.session);baseline.value=JSON.stringify(form.value);}catch(e){error.value=errorText(e);}finally{busy.value=false;}}
async function save(){if(!valid.value||busy.value)return;busy.value=true;error.value='';notice.value='';try{form.value=await api<GuestConfig>('/api/admin/guest-trial',props.session,'PUT',form.value);baseline.value=JSON.stringify(form.value);notice.value='游客配置已保存，已有使用次数不会清零。';}catch(e){error.value=errorText(e);}finally{busy.value=false;}}
onMounted(load);
</script>
<template>
 <section class="admin-section guest-settings"><div class="panel-heading"><h2>游客体验设置</h2><button class="secondary" :disabled="busy" @click="load">重新读取游客配置</button></div>
  <p v-if="error" class="banner error" role="alert">{{ error }}</p><p v-if="notice" class="notice" role="status">{{ notice }}</p>
  <form v-if="form" class="guest-form" @submit.prevent="save"><fieldset :disabled="busy">
   <label class="check-label"><input v-model="form.enabled" type="checkbox">开放游客体验</label>
   <p class="fineprint">关闭后立即停止接受新的游客请求；已经受理的请求继续结算，历史仍可查看。微信登录和管理员权限不受影响。</p>
   <div class="guest-grid"><label>每位游客累计轮数<input v-model.number="form.limit" type="number" min="1" max="1000" step="1" required></label><label>每位游客每分钟请求上限<input v-model.number="form.perMinute" type="number" min="1" max="10000" step="1" required></label><label>全站游客每日请求上限<input v-model.number="form.dailyLimit" type="number" min="1" max="1000000" step="1" required></label></div>
   <p class="fineprint">默认累计 10 轮，不按天重置。调整轮数不会清零已用或待核对次数。每日请求上限按 UTC 统计，明确失败也计入请求频率及每日上限。</p>
   <h3>允许游客使用的助手</h3><p class="fineprint">仅开放当前版本。请先检查提示词，避免包含内部资料；新增助手默认不开放给游客。</p>
   <label v-for="agent in agents" :key="agent.id" class="check-label"><input v-model="form.allowedAgentIds" type="checkbox" :value="agent.id" :aria-label="`允许体验：${agent.name}`">{{ agent.name }}{{ agent.enabled?'':'（已停用）' }}</label>
   <p v-if="!form.allowedAgentIds.length" class="notice">尚未选择助手，游客进入后将没有可用助手。</p>
   <p class="fineprint">额度按浏览器中的游客身份计算，并不等于每个自然人；清除 Cookie 或更换浏览器可能产生新身份。身份凭证有效期为 365 天。单次回复最多 1024 Token，同时仅允许一个生成请求。</p>
   <button :disabled="busy||!valid||!dirty" type="submit">{{ busy?'保存中…':'保存游客配置' }}</button>
  </fieldset></form>
 <ChatDialog ref="dialog" /></section>
</template>
<style scoped>
.guest-form{background:white;border:1px solid var(--line,#dce3dc);border-radius:16px;padding:24px}.guest-form fieldset{border:0;padding:0;margin:0;min-width:0}.guest-grid{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:18px;margin-top:24px}.guest-form .check-label{margin:14px 0}.guest-form .fineprint{line-height:1.8}.guest-form h3{margin-top:26px}@media(max-width:768px){.guest-grid{grid-template-columns:1fr}}
</style>
