<script setup lang="ts">
import {computed,onMounted,onBeforeUnmount,ref} from 'vue';
import QRCode from 'qrcode';
import {api,ApiError,errorText} from './api';
import {loginEnvironment} from './authEnvironment';
import type {Session} from './types';
const props=defineProps<{session:Session}>(),emit=defineEmits<{(event:'session-change'):void}>();
const mode=loginEnvironment(navigator.userAgent,navigator.maxTouchPoints),scan=location.pathname==='/wechat/confirm';
const ticket=new URLSearchParams(location.search).get('ticket');
const error=ref(''),busy=ref(false),qr=ref(''),phase=ref(''),checkCode=ref(''),remaining=ref(0),copied=ref(false);
const phone=ref<{status:string;checkCode:string;device:string;domain:string}>();
let timer:ReturnType<typeof setTimeout>|undefined,clock:ReturnType<typeof setInterval>|undefined,alive=true,generation=0;
const controller=new AbortController();
const states:Record<string,string>={pending:'等待微信扫码',authorized:'请在手机上确认登录',approved:'正在完成登录',consumed:'已登录',cancelled:'已取消登录',expired:'二维码已过期'};
const status=computed(()=>states[phase.value]||phase.value);
async function retryLogin(){
 if(busy.value)return;busy.value=true;error.value='';
 try{const current=await api<Session>('/api/session');if(!alive)return;if(current.wechatConfigured)emit('session-change');else error.value='微信登录暂时不可用，请稍后重试。';}
 catch(e){if(alive)error.value=errorText(e);}finally{busy.value=false;}
}
async function authorize(){
 if(busy.value)return;busy.value=true;error.value='';
 try {const result=await api<{authorizeUrl:string}>('/api/auth/wechat/start',props.session,'POST',ticket?{ticket}:{},controller.signal);
  const url=new URL(result.authorizeUrl);if(url.origin!=='https://open.weixin.qq.com'||url.pathname!=='/connect/oauth2/authorize')throw new Error('授权地址无效，请联系管理员。');
  location.assign(url.href);
 }catch(e){if(alive)error.value=errorText(e);}finally{busy.value=false;}
}
async function enterGuest(){
 if(busy.value)return;busy.value=true;error.value='';
 try{await api('/api/auth/guest',props.session,'POST',{},controller.signal);emit('session-change');}
 catch(e){if(alive)error.value=errorText(e);}finally{busy.value=false;}
}
async function createQr(){
 if(busy.value)return;const current=++generation;busy.value=true;error.value='';qr.value='';phase.value='';clearTimeout(timer);clearInterval(clock);
 try {const result=await api<{id:string;scanUrl:string;expiresAt:string;checkCode:string}>('/api/auth/qr',props.session,'POST',{},controller.signal);
  if(!alive||current!==generation)return;
  qr.value=await QRCode.toDataURL(result.scanUrl,{width:240,margin:4,errorCorrectionLevel:'M'});checkCode.value=result.checkCode;phase.value='pending';
  const expiry=Date.parse(result.expiresAt);const tick=()=>{remaining.value=Math.max(0,Math.ceil((expiry-Date.now())/1000));if(!remaining.value){phase.value='expired';qr.value='';clearTimeout(timer);clearInterval(clock);}};tick();clock=setInterval(tick,1000);
  const poll=async()=>{try{if(!alive||current!==generation||!remaining.value)return;const data=await api<{status:string}>(`/api/auth/qr/${result.id}`,props.session,'GET',undefined,controller.signal);if(!alive||current!==generation)return;phase.value=data.status;
   if(data.status==='approved'){await api(`/api/auth/qr/${result.id}/consume`,props.session,'POST',{},controller.signal);if(alive)emit('session-change');clearInterval(clock);return;}
   if(['cancelled','consumed'].includes(data.status)){qr.value='';clearInterval(clock);return;}
   timer=setTimeout(poll,2000);
  }catch(e){if(!alive)return;error.value=errorText(e);phase.value=e instanceof ApiError&&e.code==='QR_EXPIRED'?'expired':'连接失败';qr.value='';clearInterval(clock);}};
  timer=setTimeout(poll,500);
 }catch(e){if(alive)error.value=errorText(e);}finally{busy.value=false;}
}
async function decide(approve:boolean){busy.value=true;error.value='';try{await api('/api/auth/phone',props.session,'POST',{approve},controller.signal);phase.value=approve?'confirmed':'cancelled';}catch(e){error.value=errorText(e);}finally{busy.value=false;}}
async function copyLink(){try{await navigator.clipboard.writeText(location.origin+'/chat');copied.value=true;}catch{error.value='无法自动复制，请复制浏览器地址后在微信中打开。';}}
onMounted(async()=>{
 const authError=new URLSearchParams(location.search).get('wechatError');if(authError){error.value=errorText(new ApiError(authError,401));history.replaceState(null,'',location.pathname);}
 if(!props.session.wechatConfigured)return;
 if(scan){if(mode!=='wechat-mobile')return;try{phone.value=await api(`/api/auth/phone${ticket?'?ticket='+encodeURIComponent(ticket):''}`,props.session,'GET',undefined,controller.signal);}catch(e){error.value=errorText(e);}return;}
 if(mode==='desktop')await createQr();
});
onBeforeUnmount(()=>{alive=false;++generation;controller.abort();clearTimeout(timer);clearInterval(clock);});
</script>
<template>
 <main class="login-card wechat-login">
  <p class="eyebrow">智聊工作台 · AI 工作助手</p>
  <template v-if="!session.wechatConfigured"><h1>{{ session.trial?.enabled&&!scan?'开始 AI 工作对话':'暂时无法登录' }}</h1><p>协助整理思路、核对资料和处理日常工作问题。</p><p class="muted">{{ session.trial?.enabled&&!scan?'微信登录暂时不可用，你可以先使用游客体验。':'微信登录暂时不可用，请稍后重试。' }}</p></template>
  <template v-else-if="scan">
   <template v-if="mode!=='wechat-mobile'"><h1>请使用手机微信扫码</h1><p>在手机微信中完成授权并确认登录电脑。</p></template>
   <template v-else-if="phase==='confirmed'"><h1>已确认登录</h1><p>请返回电脑继续使用。</p><a href="/chat">继续在手机使用</a></template>
   <template v-else-if="phase==='cancelled'"><h1>已取消登录</h1><p>电脑不会获得本次登录权限。</p></template>
   <template v-else><h1>确认登录电脑</h1><div v-if="phone"><p>{{ phone.domain }} · {{ phone.device }}</p><p>请核对电脑上的校验码：<strong class="check-code">{{ phone.checkCode }}</strong></p><p class="muted">仅确认你本人正在使用的电脑，请勿确认他人转发的二维码。</p>
    <button v-if="ticket" :disabled="busy || phone.status!=='pending'" @click="authorize">同意并使用微信登录</button>
    <div v-else class="inline-actions"><button class="secondary" :disabled="busy" @click="decide(false)">取消</button><button :disabled="busy || phone.status!=='authorized'" @click="decide(true)">确认登录这台电脑</button></div></div></template>
  </template>
  <template v-else-if="mode==='wechat-mobile'"><h1>用微信登录，开始工作对话。</h1><p>登录用于识别你的账号，仅获取微信身份标识。</p><button :disabled="busy" @click="authorize">{{ busy?'正在前往微信…':'同意并使用微信登录' }}</button></template>
  <template v-else-if="mode==='external-mobile'"><h1>请在微信中打开</h1><p>复制链接后，在微信中打开并登录。</p><button @click="copyLink">{{ copied?'已复制链接':'复制入口链接' }}</button></template>
  <template v-else><h1>微信扫码登录</h1><p>使用微信扫一扫，在手机上确认登录。</p><img v-if="qr" class="login-qr" :src="qr" width="240" height="240" alt="微信登录二维码"><p v-if="qr">校验码 <strong class="check-code">{{ checkCode }}</strong> · {{ remaining }} 秒有效</p><p role="status">{{ busy?'正在生成二维码…':status }}</p><button v-if="!qr" :disabled="busy" @click="createQr">刷新二维码</button></template>
  <template v-if="!scan && session.trial?.enabled && session.authMethod!=='guest'"><button :disabled="busy" @click="enterGuest">先体验 {{ session.trial.limit }} 轮</button><p class="fineprint">同一游客身份跨会话累计计次，刷新或删除聊天不会恢复额度。游客仅可使用开放的助手。</p></template>
  <button v-if="!session.wechatConfigured" class="secondary" :disabled="busy" @click="retryLogin">{{ busy?'正在重试…':'重试微信登录' }}</button>
  <p v-if="!scan && session.authMethod==='guest'" class="fineprint">游客草稿与记录会保留在当前浏览器，与微信账号分开保存。如需带入微信账号，请先备份聊天，登录后通过“恢复备份”明确选择复制。<a href="/chat">返回游客对话</a></p>
  <p v-if="error" class="error" role="alert">{{ error }}</p>
  <p class="fineprint">聊天记录保存在当前设备，不会自动同步到其他设备。<a href="/privacy" target="_blank" rel="noopener">隐私与记录保存说明</a></p>
 </main>
</template>
<style scoped>
.wechat-login{max-width:480px}.wechat-login>button{width:100%;margin-top:14px}.login-qr{display:block;margin:12px auto;border-radius:12px;background:white}.check-code{letter-spacing:3px}.wechat-login p{line-height:1.7}.wechat-login .inline-actions{justify-content:center}.wechat-login .fineprint{margin-top:24px}
</style>
