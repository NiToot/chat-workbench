<script setup lang="ts">
import {computed,nextTick,onBeforeUnmount,onMounted,ref,useId,watch} from 'vue';
const props=withDefaults(defineProps<{modelValue:string;options:{value:string;label:string}[];disabled?:boolean;id?:string;label?:string;menuLabel?:string;emptyLabel?:string}>(),{label:'当前助手',menuLabel:'选择助手',emptyLabel:'暂无可用选项'});
const emit=defineEmits<{(event:'change',value:string):void;(event:'update:modelValue',value:string):void}>();
const uid=useId(),triggerId=computed(()=>props.id||'picker-'+uid),menuId='options-'+uid;
const open=ref(false),active=ref(0),root=ref<HTMLElement>(),menu=ref<HTMLElement>(),trigger=ref<HTMLButtonElement>();
const selectedLabel=computed(()=>props.options.find(o=>o.value===props.modelValue)?.label||props.emptyLabel);
const position=ref<Record<string,string>>({});
function place(){
 if(!open.value||!trigger.value)return;
 const b=trigger.value.getBoundingClientRect(),v=window.visualViewport,l=v?.offsetLeft||0,t=v?.offsetTop||0,w=v?.width||innerWidth,bottom=t+(v?.height||innerHeight);
 const below=bottom-b.bottom-16,above=b.top-t-16,up=below<Math.min(240,props.options.length*44+12)&&above>below;
 const height=Math.max(44,Math.min(320,up?above:below)),width=Math.min(Math.max(b.width,220),w-24);
 position.value={left:Math.max(l+12,Math.min(b.left,l+w-width-12))+'px',width:width+'px',maxHeight:height+'px',top:(up?b.top-8:b.bottom+8)+'px',transform:up?'translateY(-100%)':'none'};
}
async function reveal(){if(props.disabled||!props.options.length)return;trigger.value?.focus({preventScroll:true});active.value=Math.max(0,props.options.findIndex(o=>o.value===props.modelValue));open.value=true;place();await scrollActive();}
async function scrollActive(){await nextTick();menu.value?.children[active.value]?.scrollIntoView({block:'nearest'});}
function close(){open.value=false;}
function choose(index:number){const option=props.options[index];if(!option||props.disabled)return;close();emit('update:modelValue',option.value);emit('change',option.value);trigger.value?.focus({preventScroll:true});}
function keydown(event:KeyboardEvent){
 if(event.key==='Escape'&&open.value){event.preventDefault();event.stopPropagation();close();return;}
 if(event.key==='Tab'){close();return;}
 if(['ArrowDown','ArrowUp','Home','End','Enter',' '].includes(event.key)){
  event.preventDefault();if(!open.value){void reveal();return;}
  if(event.key==='Enter'||event.key===' '){choose(active.value);return;}
  active.value=event.key==='Home'?0:event.key==='End'?props.options.length-1:(active.value+(event.key==='ArrowDown'?1:-1)+props.options.length)%props.options.length;void scrollActive();
 }
}
function outside(event:Event){if(!root.value?.contains(event.target as Node)&&!menu.value?.contains(event.target as Node))close();}
watch(()=>[props.disabled,props.modelValue,props.options],close);
onMounted(()=>{document.addEventListener('pointerdown',outside);document.addEventListener('focusin',outside);window.addEventListener('resize',place);document.addEventListener('scroll',place,true);window.visualViewport?.addEventListener('resize',place);});
onBeforeUnmount(()=>{document.removeEventListener('pointerdown',outside);document.removeEventListener('focusin',outside);window.removeEventListener('resize',place);document.removeEventListener('scroll',place,true);window.visualViewport?.removeEventListener('resize',place);});
</script>
<template>
 <div ref="root" class="assistant-picker">
  <button :id="triggerId" ref="trigger" type="button" class="assistant-trigger" role="combobox" :aria-label="label" aria-haspopup="listbox" :aria-controls="menuId" :aria-expanded="open" :aria-activedescendant="open?menuId+'-'+active:undefined" :disabled="disabled||!options.length" @click="open?close():reveal()" @keydown="keydown"><span>{{ selectedLabel }}</span><svg width="16" height="16" viewBox="0 0 16 16" aria-hidden="true" :class="{rotated:open}"><path d="m4 6 4 4 4-4" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" /></svg></button>
  <Teleport to="body"><div v-if="open" :id="menuId" ref="menu" role="listbox" :aria-label="menuLabel" class="assistant-options" :style="position">
   <button v-for="(option,index) in options" :id="menuId+'-'+index" :key="option.value" type="button" role="option" :aria-selected="option.value===modelValue" :class="{highlighted:active===index}" tabindex="-1" @pointerdown.prevent @click="choose(index)"><span>{{ option.label }}</span><span v-if="option.value===modelValue" aria-hidden="true">✓</span></button>
  </div></Teleport>
 </div>
</template>
<style scoped>
.assistant-picker{position:relative;min-width:0}.assistant-trigger{display:flex;align-items:center;justify-content:space-between;gap:12px;width:100%;background:#fff;color:var(--green);border:1px solid #d7e1d3;border-radius:10px;font-size:14px;padding:8px 12px;min-height:44px;text-align:left}.assistant-trigger>span{overflow:hidden;white-space:nowrap;text-overflow:ellipsis}.assistant-trigger svg{flex:none;transition:transform .15s}.assistant-trigger svg.rotated{transform:rotate(180deg)}.assistant-trigger[aria-expanded=true]{border-color:#6b9879;background:#f6f9f2}.assistant-trigger:focus-visible{outline:2px solid #6b9879;outline-offset:2px}
.assistant-options{position:fixed;z-index:100;box-sizing:border-box;overflow:auto;padding:6px;background:#fff;border:1px solid #d7e1d3;border-radius:12px;box-shadow:0 10px 30px #203b2926;overscroll-behavior:contain}.assistant-options button{width:100%;min-height:44px;display:flex;align-items:center;justify-content:space-between;gap:12px;text-align:left;background:transparent;color:#405849;border-radius:7px;padding:10px 12px;font-size:14px;font-weight:400;overflow-wrap:anywhere}.assistant-options button[aria-selected=true]{color:var(--green);font-weight:650;background:#eef4eb}.assistant-options button.highlighted,.assistant-options button:hover{background:#e5eee1}
@media(max-width:768px){.assistant-trigger,.assistant-options button{font-size:15px}}
@media(prefers-reduced-motion:reduce){.assistant-trigger svg{transition:none}}
</style>
