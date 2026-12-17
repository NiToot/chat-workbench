import type {Agent,Message,Partition} from './types';
type DraftStorage=Pick<Storage,'getItem'|'setItem'|'removeItem'>;
export class DraftStore {
 private memory=new Map<string,string>();private storage:DraftStorage|null;
 constructor(private owner:Partition,storage?:DraftStorage|null){try{this.storage=storage===undefined?globalThis.localStorage:storage;}catch{this.storage=null;}}
 private key(target:string){return 'workbench-draft:'+JSON.stringify([this.owner.appScope,this.owner.userId,target]);}
 read(target:string){if(this.memory.has(target))return this.memory.get(target)!;try{return (this.storage?.getItem(this.key(target))||'').slice(0,4000);}catch{return '';}}
 write(target:string,text:string){if(!target)return true;this.memory.set(target,text);try{if(!this.storage)return false;if(text)this.storage.setItem(this.key(target),text.slice(0,4000));else this.storage.removeItem(this.key(target));return true;}catch{return false;}}
}
const purposes:Record<string,string>={'仓管助手':'协助盘点、收发存核对和库存差异分析。','开发助手':'协助代码分析、接口设计和故障排查。','物流助手':'协助运输异常分析和交付问题梳理。','财务助手':'协助单据核对、对账和财务问题整理。','技术文档助手':'协助编写操作说明、接口文档和项目文档。'};
export function purposeFor(a:Pick<Agent,'name'|'description'>){
 if(purposes[a.name]&&/基于|开源|github\.com|来源/.test(a.description))return purposes[a.name];
 return a.description.replace(/(?:基础配置)?来源[：:].*$/s,'').replace(/https?:\/\/\S+/g,'').trim()||purposes[a.name]||'协助整理问题，提供清晰的分析与建议。';
}
export function starterQuestions(name:string){
 const prompts:Record<string,string[]>={'仓管助手':['帮我列一份盘点核对清单','如何分析账实不符的原因？'],'开发助手':['帮我梳理接口报错的排查步骤','审查这段代码可能存在的问题：'],'物流助手':['帮我整理运输延误的排查清单','如何向客户说明交付异常？'],'财务助手':['帮我整理月末对账检查项','核对报销单据时应注意什么？'],'技术文档助手':['帮我把以下步骤整理成操作指南：','帮我编写接口文档模板']};return prompts[name]||['你能协助我处理哪些问题？','帮我分析以下问题：'];
}
export function historyGroup(c:{pinned?:boolean;updatedAt:string}){if(c.pinned)return '置顶';const day=new Date(c.updatedAt).toDateString(),today=new Date(),yesterday=new Date();yesterday.setDate(today.getDate()-1);return day===today.toDateString()?'今天':day===yesterday.toDateString()?'昨天':'更早';}
export function failureText(m:Pick<Message,'status'> & Partial<Pick<Message,'content'|'errorCode'>>){
 if(m.content)return '回复中断，以下内容尚未完成。你可以保留已收到的内容，稍后重新尝试。';
 const trialErrors:Record<string,string>={TRIAL_RATE_LIMITED:'游客请求过于频繁，请稍等一分钟再试。本次未扣轮次。',TRIAL_DAILY_LIMIT:'今日游客体验名额已满，请稍后再来。本次未扣轮次。',TRIAL_DISABLED:'游客体验已暂停，已有记录仍可查看。本次未扣轮次。',TRIAL_QUOTA_EXHAUSTED:'游客体验次数已用完，已有记录仍可查看或备份。',TRIAL_AGENT_UNAVAILABLE:'此助手或历史版本未开放游客体验，请选择可用助手并新建会话。',TRIAL_REQUEST_IN_PROGRESS:'当前游客已有请求正在处理，请稍后刷新额度。本次未扣轮次。'};
 if(m.status==='rejected'&&m.errorCode&&trialErrors[m.errorCode])return trialErrors[m.errorCode];
 if(m.errorCode==='UPSTREAM_TIMEOUT')return '抱歉，模型响应超时，暂未收到完整回复。结果仍待核对，请先查询服务器状态；不会自动重复发送。';
 if(m.errorCode==='CLIENT_DISCONNECTED')return '浏览器与服务器的回复连接已断开。请查询服务器状态，确认结果后再决定是否重试。';
 if(m.errorCode==='UPSTREAM_INTERRUPTED')return '模型服务的回复传输中断，暂未获得完整结果。请先查询服务器状态，避免重复发送。';
 if(m.errorCode==='GENERATION_INTERRUPTED')return '回复处理出现异常，暂未获得完整结果。请查询服务器状态，并将请求标识提供给管理员排查。';
 if(m.errorCode==='REPLY_NOT_STORED')return '服务器已完成生成，但本机未完整收到回复；状态查询无法恢复正文，重新发送会产生新请求。';
 if(['unknown','timeout','interrupted'].includes(m.status))return '连接中断，暂时无法确认本次结果。请先查看请求状态，避免重复发送。';
 if(m.errorCode==='UPSTREAM_RATE_LIMITED'||m.errorCode==='RATE_LIMITED')return '当前使用人数较多，请稍后再试。';
 if(['WECHAT_LOGIN_REQUIRED','LOGIN_REQUIRED','CSRF_REJECTED'].includes(m.errorCode||''))return '登录状态已更新，请重新登录后继续。';
 if(m.errorCode==='BUDGET_EXCEEDED')return '当前可用额度已用完，请联系管理员。';
 return '抱歉，AI 服务暂时不可用，本次未获得回复。你可以稍后重试。';
}
export async function copyText(text:string){if(!navigator.clipboard?.writeText)throw new Error('当前浏览器无法自动复制，请长按选择文字复制。');await navigator.clipboard.writeText(text);}
