<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue';
import { api, errorText } from './api';
import type { Session } from './types';
import ChatView from './ChatView.vue';
import AdminView from './AdminView.vue';
import WechatLogin from './WechatLogin.vue';
import PrivacyNotice from './PrivacyNotice.vue';

const overlayOpen=ref(false);
const session=ref<Session|null>(null), loading=ref(true), error=ref(''), signingOut=ref(false);
const isAdmin=location.pathname.startsWith('/admin'),isPrivacy=location.pathname==='/privacy',isPhoneConfirm=location.pathname==='/wechat/confirm';
const wechatEntry=new URLSearchParams(location.search).get('login')==='wechat';
let identityChannel:BroadcastChannel|undefined,sessionGeneration=0;
async function refreshSession(preserveView=false) {
  const generation=++sessionGeneration;
  if(!preserveView || !session.value) {session.value=null; loading.value=true;}
  try { const received=await api<Session>('/api/session'); if(generation===sessionGeneration) {session.value=received;error.value='';} }
  catch(e) { if(generation===sessionGeneration) {session.value=null;error.value=errorText(e);} }
  finally { if(generation===sessionGeneration) loading.value=false; }
}
async function sessionChanged() { identityChannel?.postMessage('changed'); await refreshSession(); }
async function logout() {
  if(signingOut.value)return;signingOut.value=true;error.value='';
  try { await api('/api/logout',session.value,'POST',{}); await sessionChanged(); }
  catch(e) { error.value=errorText(e); }
  finally {signingOut.value=false;}
}
function checkVisibleIdentity() { if(document.visibilityState==='visible') void refreshSession(true); }
onMounted(()=>{
  if(typeof BroadcastChannel!=='undefined') {identityChannel=new BroadcastChannel('workbench-identity');identityChannel.onmessage=()=>{void refreshSession();};}
  document.addEventListener('visibilitychange',checkVisibleIdentity);void refreshSession();
});
onBeforeUnmount(()=>{identityChannel?.close();document.removeEventListener('visibilitychange',checkVisibleIdentity);});
</script>

<template>
  <header class="site-header" :inert="overlayOpen">
    <a class="brand" href="/chat"><img class="brand-logo" src="/logo.svg" alt="" width="60" height="52"><span>智聊工作台<small>AI 工作助手</small></span></a>
    <nav aria-label="主导航"><a :aria-current="!isAdmin ? 'page':undefined" href="/chat">工作台</a><a v-if="isAdmin" aria-current="page" href="/admin">管理</a><button v-if="session?.authenticated && !isAdmin" class="text-button" :disabled="signingOut" @click="logout">退出</button></nav>
  </header>
  <p v-if="error && session?.authenticated" class="banner error" role="alert">{{ error }}</p>
  <PrivacyNotice v-if="isPrivacy" />
  <main v-else-if="loading" class="login-card" aria-live="polite"><p>正在确认身份…</p></main>
  <main v-else-if="!session" class="login-card"><h1>暂时无法连接</h1><p class="error" role="alert">{{ error }}</p><button @click="refreshSession()">重新连接</button></main>
  <AdminView v-else-if="isAdmin" :key="`${session.appScope}:${session.userId || ''}:${session.admin}`" :session="session" @session-change="sessionChanged" />
  <WechatLogin v-else-if="isPhoneConfirm" :session="session" @session-change="sessionChanged" />
  <WechatLogin v-else-if="wechatEntry && session.authMethod==='guest'" :session="session" @session-change="sessionChanged" />
  <ChatView v-else-if="session.authenticated && session.userId" :key="`${session.appScope}:${session.userId}`" :session="session" @identity-change="sessionChanged" @overlay-change="overlayOpen=$event" />
  <WechatLogin v-else :session="session" @session-change="sessionChanged" />
</template>
