export const requestStates:Record<string,string>={accepted:'已受理',dispatched:'已派发',streaming:'回复中',succeeded:'已完成',failed:'失败',timeout:'已超时',unknown:'结果待核对',interrupted:'已中断',rejected:'未受理'};
export const statusLabel=(value:unknown)=>requestStates[String(value)]||'未识别状态';
export function metadataValue(field:string,value:unknown):string {
 if(value===null||value===undefined||value==='')return '未提供';
 if(field==='status')return statusLabel(value);
 if(field==='provider'&&value==='responses')return 'Responses';
 if(field==='providerRoute'||field==='attemptedRoutes')return String(value).replace(/\bprimary\b/g,'主用接口');
 if(field==='receivedAt'||field==='createdAt'){
  const date=new Date(String(value));return Number.isNaN(date.getTime())?String(value):date.toLocaleString('zh-CN',{timeZone:'Asia/Shanghai',hour12:false})+'（北京时间）';
 }
 return String(value);
}
