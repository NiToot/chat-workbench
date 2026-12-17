<script lang="ts">
import { defineComponent, h, ref } from 'vue';
import MarkdownRender, { setCustomComponents } from 'markstream-vue';
import 'markstream-vue/index.px.css';

// Model output must not initiate third-party image requests. Keep the alt text.
setCustomComponents('workbench-chat', {
  // Upstream's default PreCodeNode constructs a lookbehind RegExp, unsupported
  // by older iOS engines. Plain Vue text nodes also avoid heavy preview runtimes.
  code_block: defineComponent({
    inheritAttrs:false,
    props:['node'],
    setup(props) {const copied=ref('复制代码');return ()=>h('div',{class:'code-container'},[
      h('button',{class:'copy-code',type:'button',onClick:async()=>{try{await navigator.clipboard.writeText(String(props.node?.code??''));copied.value='已复制';}catch{copied.value='复制失败，请长按选择';}}},copied.value),
      h('pre',{class:'chat-code-block',tabindex:0,'aria-label':'代码'},[h('code',String(props.node?.code??''))]),
    ]);},
  }),
  image: defineComponent({
    inheritAttrs:false,
    props:['node'],
    setup(props) {return ()=>h('span',{class:'markdown-image-note'},`[图片：${props.node?.alt || '未加载'}]`);},
  }),
});
</script>

<script setup lang="ts">
defineProps<{content:string;final:boolean}>();
</script>

<template>
  <div class="message-text message-markdown">
    <MarkdownRender
      :content="content" :final="final" custom-id="workbench-chat"
      mode="chat" html-policy="escape" :render-code-blocks-as-pre="true"
      :fade="false" :typewriter="false" :smooth-streaming="false"
      :parse-coalesce-ms="50" :max-live-nodes="0" :node-virtual="false"
    />
  </div>
</template>

<style>
.message-markdown.message-text {white-space:normal;max-width:100%;min-width:0;}
.message-markdown .markstream-vue {font-size:inherit;line-height:inherit;color:inherit;max-width:100%;}
.message-markdown :is(p,li,blockquote) {font-size:inherit;line-height:inherit;overflow-wrap:anywhere;}
.message-markdown strong {font-weight:700;}
.message-markdown :is(ul,ol) {padding-left:1.5em;}
.message-markdown :is(h1,h2,h3,h4,h5,h6) {line-height:1.5;overflow-wrap:anywhere;}
.message-markdown h1 {font-size:1.4em;}
.message-markdown h2 {font-size:1.25em;}
.message-markdown h3 {font-size:1.1em;}
.message-markdown pre {max-width:100%;overflow-x:auto;white-space:pre;overscroll-behavior-x:contain;}
.message-markdown pre code {white-space:pre;overflow-wrap:normal;word-break:normal;}
.message-markdown .chat-code-block {padding:12px;border:1px solid #d7e1d3;border-radius:8px;background:#f3f6f1;font:13px/1.65 Consolas,monospace;}
.message-markdown table {display:block;max-width:100%;overflow-x:auto;overscroll-behavior-x:contain;}
.message-markdown a {text-decoration:underline;overflow-wrap:anywhere;}
.code-container {position:relative;min-width:0;max-width:100%;}
.copy-code {font-size:12px;padding:6px 10px;min-height:32px;}
.markdown-image-note {color:#687964;font-size:.9em;}
</style>
