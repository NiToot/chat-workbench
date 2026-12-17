<script setup lang="ts">
import {computed,nextTick,onBeforeUnmount,ref,useId} from 'vue';

type Options={title:string;message:string;confirmLabel?:string;danger?:boolean;inputValue?:string};
const uid=useId();
const dialog=ref<HTMLDialogElement>(),input=ref<HTMLInputElement>(),cancel=ref<HTMLButtonElement>();
const options=ref<Options>({title:'',message:''}),value=ref('');
const hasInput=computed(()=>options.value.inputValue!==undefined);
let resolveAnswer:((answer:string|null)=>void)|undefined,composing=false,compositionEnded=-Infinity;
let returnTarget:HTMLElement|null=null;
function position(){
 const viewport=window.visualViewport;
 dialog.value?.style.setProperty('--dialog-top',`${(viewport?.offsetTop||0)+(viewport?.height||innerHeight)/2}px`);
 dialog.value?.style.setProperty('--dialog-left',`${(viewport?.offsetLeft||0)+(viewport?.width||innerWidth)/2}px`);
 dialog.value?.style.setProperty('--dialog-height',`${viewport?.height||innerHeight}px`);
}
async function ask(settings:Options):Promise<string|null>{
 if(resolveAnswer)return null;
 options.value=settings;value.value=settings.inputValue||'';composing=false;compositionEnded=-Infinity;
 returnTarget=document.activeElement instanceof HTMLElement?document.activeElement:null;
 const answer=new Promise<string|null>(resolve=>{resolveAnswer=resolve;});
 await nextTick();
 if(!resolveAnswer)return null;
 position();dialog.value?.showModal();
 window.visualViewport?.addEventListener('resize',position);window.visualViewport?.addEventListener('scroll',position);window.addEventListener('resize',position);
 if(hasInput.value){input.value?.focus();input.value?.select();}else cancel.value?.focus();
 return answer;
}
function finish(answer:string|null){
 dialog.value?.close();
 window.visualViewport?.removeEventListener('resize',position);window.visualViewport?.removeEventListener('scroll',position);window.removeEventListener('resize',position);
 if(returnTarget?.isConnected)returnTarget.focus({preventScroll:true});
 const resolve=resolveAnswer;resolveAnswer=undefined;resolve?.(answer);
}
function submit(){if(!composing&&(!hasInput.value||value.value.trim()))finish(hasInput.value?value.value.trim():'');}
function endComposition(){composing=false;compositionEnded=performance.now();}
function guardEnter(event:KeyboardEvent){
 if(event.key==='Enter'&&(composing||event.isComposing||event.keyCode===229||performance.now()-compositionEnded<100)){event.preventDefault();event.stopPropagation();}
}
function backdrop(event:MouseEvent){
 if(event.target!==dialog.value)return;
 const box=dialog.value.getBoundingClientRect();
 if(event.clientX<box.left||event.clientX>box.right||event.clientY<box.top||event.clientY>box.bottom)finish(null);
}
onBeforeUnmount(()=>finish(null));
defineExpose({ask});
</script>

<template>
 <Teleport to="body">
  <dialog ref="dialog" class="chat-dialog" :aria-labelledby="'chat-dialog-title-'+uid" :aria-describedby="'chat-dialog-description-'+uid" @cancel.prevent="finish(null)" @click="backdrop" @keydown.capture="guardEnter" @keydown.esc.stop>
   <form @submit.prevent="submit">
    <div class="dialog-heading"><h2 :id="'chat-dialog-title-'+uid">{{ options.title }}</h2><button type="button" class="text-button dialog-close" aria-label="关闭弹窗" @click="finish(null)">×</button></div>
    <p :id="'chat-dialog-description-'+uid">{{ options.message }}</p>
    <label v-if="hasInput" class="dialog-field">会话名称<input ref="input" v-model="value" maxlength="100" autocomplete="off" @compositionstart="composing=true" @compositionend="endComposition"><small>{{ value.length }} / 100</small></label>
    <div class="dialog-actions"><button ref="cancel" type="button" class="secondary" @click="finish(null)">取消</button><button type="submit" :class="{'dialog-danger':options.danger}" :disabled="hasInput && !value.trim()">{{ options.confirmLabel||'确认' }}</button></div>
   </form>
  </dialog>
 </Teleport>
</template>

<style scoped>
.chat-dialog{position:fixed;inset:auto;top:var(--dialog-top,50%);left:var(--dialog-left,50%);transform:translate(-50%,-50%);margin:0;width:calc(100% - 32px);max-width:440px;max-height:calc(var(--dialog-height,100dvh) - 32px);overflow:auto;padding:24px;border:1px solid var(--line);border-radius:18px;background:#fff;color:#24342e;box-shadow:0 20px 80px #15291f33;overscroll-behavior:contain}
.chat-dialog::backdrop{background:#15291f66}
.dialog-heading{display:flex;align-items:center;justify-content:space-between;gap:16px;margin-bottom:12px}.dialog-heading h2{margin:0;font-size:20px}.dialog-close{width:44px;height:44px;font-size:26px;padding:0;margin:-10px -10px -10px 0;flex:none}
.chat-dialog p{font-size:14px;line-height:1.8;color:#627268;white-space:pre-line;overflow-wrap:anywhere;margin-bottom:20px}.dialog-field input{margin-top:8px;font-size:16px}.dialog-field small{display:block;text-align:right;margin-top:6px;font-weight:400}
.dialog-actions{display:flex;justify-content:flex-end;gap:10px;margin-top:24px}.dialog-actions button{min-width:88px;min-height:44px;font-size:14px}.dialog-danger{background:#a54036}
@media(max-width:480px){.chat-dialog{padding:20px;border-radius:16px}.dialog-actions button{flex:1}.dialog-heading h2{font-size:19px}}
</style>
