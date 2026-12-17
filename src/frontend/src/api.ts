import type { Message, Session } from './types';

export class ApiError extends Error {
  constructor(public code: string, public status: number, public requestId?: string, public requestStatus?: string) { super(code); }
}
const knownErrors: Record<string,string> = {
  READ_TIMEOUT:'读取超时，请重新尝试。已有记录和配置不会被清空。',
  TRIAL_DISABLED:'游客体验已暂停，已有记录仍可查看。', TRIAL_QUOTA_EXHAUSTED:'游客体验次数已用完，请使用微信登录继续。', TRIAL_REQUEST_IN_PROGRESS:'当前游客已有请求正在处理，请稍后刷新额度。', TRIAL_RATE_LIMITED:'游客请求过于频繁，请稍等一分钟再试。', TRIAL_DAILY_LIMIT:'今日游客体验名额已满，请稍后再来。', TRIAL_AGENT_UNAVAILABLE:'此助手或历史版本未开放游客体验，请选择可用助手并新建会话。', INVALID_TRIAL_CONFIGURATION:'请检查游客额度、请求上限和助手选择。', TRIAL_CONFIGURATION_CHANGED:'配置已被其他管理员修改，请重新读取后再保存。', ALREADY_WECHAT_USER:'当前已使用微信登录，无需切换为游客。',
  WECHAT_LOGIN_REQUIRED:'请先使用微信登录。', WECHAT_NOT_CONFIGURED:'微信登录暂时不可用，请稍后重试。', WECHAT_AUTH_FAILED:'微信授权未完成，请重新授权。', WECHAT_STATE_INVALID:'本次授权已失效，请重新发起微信登录。', WECHAT_UNAVAILABLE:'暂时无法连接微信，请稍后重试。', QR_EXPIRED:'二维码已过期，请在电脑刷新后重新扫码。', QR_ALREADY_USED:'此登录申请已处理，请重新扫码。', QR_NOT_APPROVED:'尚未完成手机确认，或此二维码不属于当前浏览器。', LOGIN_REQUIRED:'登录已失效，请重新登录。', CSRF_REJECTED:'登录状态已更新，请刷新页面后再试。', ORIGIN_REJECTED:'访问地址与服务器配置不一致，请联系管理员。',
  PROVIDER_CONFIGURATION_REQUIRED:'请先在后台配置真实 API 地址、SK 和模型，然后刷新角色并新建会话。', TOO_MANY_PROVIDER_BACKUPS:'最多配置四个备用接口。', INVALID_PROVIDER_BACKUP:'备用接口已变更，请重新读取配置后再保存。', PROVIDER_ROUTE_NOT_FOUND:'该接口已移除，请重新读取配置。',

  INVALID_CREDENTIALS:'管理员密码不正确，请核对登录信息。',
  INVALID_PROVIDER_CONFIGURATION:'请检查模型名称，需填写平台实际可用的模型 ID。', INVALID_PROVIDER_ENDPOINT:'请填写有效的 HTTPS 基础地址或 Responses 完整接口地址，不含查询参数。', INVALID_PROVIDER_KEY:'SK 格式无效，请检查空格、换行及长度。', PROVIDER_KEY_REQUIRED:'首次启用真实模型时必须填写 SK。', PROVIDER_CONFIGURATION_CHANGED:'配置已被其他管理员更新，请重新读取配置后再保存。', PROVIDER_SECRET_STORAGE_FAILED:'无法读取或保存加密密钥，请检查服务器密钥文件与权限。', PROVIDER_REAL_MODE_REQUIRED:'请先保存真实模型配置。', UPSTREAM_MODEL_UNAVAILABLE:'该模型不存在，或当前 SK 分组没有该模型的可用通道。请从平台模型列表复制模型 ID 后重新保存。', UPSTREAM_AUTH:'模型平台鉴权失败，请检查 SK 与模型权限。', UPSTREAM_RATE_LIMITED:'模型平台请求受到限流，请稍后再试。', UPSTREAM_REJECTED:'模型平台拒绝请求，请检查接口地址、模型和账户权限。', UPSTREAM_CONNECT_FAILED:'无法建立模型平台连接，自动重连仍失败，请检查服务器网络或配置备用接口。', UPSTREAM_CONNECT_TIMEOUT:'连接模型平台超时，自动重连仍失败，请稍后再试或配置备用接口。', UPSTREAM_TLS_FAILED:'模型平台 HTTPS 握手失败，请检查服务器网络、系统时间及平台证书。', UPSTREAM_UNAVAILABLE:'模型服务暂时不可用，请稍后再试或检查平台状态。', UPSTREAM_PROTOCOL:'接口响应与 Responses 流式协议不匹配。', UPSTREAM_FAILED:'模型平台返回生成失败。', UPSTREAM_INTERRUPTED:'模型平台响应中断，请检查接口协议和网络。', UPSTREAM_TIMEOUT:'连接测试超时，请检查模型服务状态。',

  UNAUTHORIZED:'登录状态已失效，请重新登录。', FORBIDDEN:'没有此操作权限，请检查管理员登录。', CSRF_INVALID:'安全令牌已更新，请刷新页面后再试。', INVALID_ACCESS_CODE:'访问码不正确。', INVALID_PASSWORD:'管理员密码不正确。', RATE_LIMITED:'请求过于频繁，请稍后再试。', BUDGET_EXCEEDED:'调用额度已用完，请联系管理员。', AGENT_UNAVAILABLE:'此 Agent 或版本已停用，历史仍可只读查看。', VERSION_UNAVAILABLE:'此版本无法继续生成，请新建会话。', DUPLICATE_REQUEST:'此提交已受理，不会重放回复或重复生成。', INVALID_REQUEST:'请求未通过校验，请检查输入。', PROVIDER_UNAVAILABLE:'模型服务暂时不可用。', PROVIDER_ERROR:'模型服务返回失败。', TIMEOUT:'请求超时，结果可能未知，请查询状态后决定是否另行重试。'
};
export function errorText(error: unknown): string {
  if (error instanceof ApiError) return knownErrors[error.code] || `操作失败（${/^[A-Z_]{1,60}$/.test(error.code) ? error.code : 'REQUEST_FAILED'}）。`;
  if (error instanceof Error && error.name === 'AbortError') return '生成已停止；后端请求可能仍在处理，请查询状态。';
  return error instanceof Error ? error.message : '操作失败，请稍后重试。';
}
export async function api<T>(path: string, session?: Session | null, method = 'GET', body?: unknown, signal?:AbortSignal): Promise<T> {
  // Only reads get this deadline. Mutations and generation must never be replayed on timeout.
  const read=method==='GET',controller=read?new AbortController():undefined;
  let timedOut=false;
  const cancel=()=>controller?.abort();
  if(signal?.aborted)cancel();else signal?.addEventListener('abort',cancel,{once:true});
  const timer=read?setTimeout(()=>{timedOut=true;controller!.abort();},12000):undefined;
  try {
    const response = await fetch(path,{method,credentials:'same-origin',signal:controller?.signal||signal,headers:{Accept:'application/json',...(body === undefined ? {} : {'Content-Type':'application/json'}),...(method === 'GET' ? {} : {'X-CSRF-Token':session?.csrfToken || ''})},body:body === undefined ? undefined : JSON.stringify(body)});
    if (!response.ok) throw await responseError(response);
    if (response.status === 204) return undefined as T;
    return await response.json() as T;
  } catch(error) {if(timedOut&&!signal?.aborted)throw new ApiError('READ_TIMEOUT',408);throw error;}
  finally {clearTimeout(timer);signal?.removeEventListener('abort',cancel);}
}
export async function responseError(response: Response): Promise<ApiError> {
  let b: any = {}; try { b = await response.json(); } catch {}
  return new ApiError(typeof b.code === 'string' ? b.code : 'REQUEST_FAILED',response.status,typeof b.requestId === 'string' ? b.requestId : undefined,typeof b.status === 'string' ? b.status : undefined);
}
export function contextFor(messages: Message[]): {role:'user'|'assistant';content:string}[] {
  const pairs: {role:'user'|'assistant';content:string}[][] = [];
  let length = 0, count = 0;
  for (let i=messages.length-2;i>=0;i-=2) {
    const a=messages[i],z=messages[i+1];
    if (a.role !== 'user' || z.role !== 'assistant' || a.clientRequestId !== z.clientRequestId || a.status !== 'succeeded' || z.status !== 'succeeded') continue;
    if (a.content.length > 8000 || z.content.length > 8000 || count+2 > 20 || length+a.content.length+z.content.length > 32000) break;
    length+=a.content.length+z.content.length; count+=2; pairs.unshift([{role:'user',content:a.content},{role:'assistant',content:z.content}]);
  }
  return pairs.flat();
}
export async function consumeSse(stream: ReadableStream<Uint8Array>, onEvent: (event: string,data: Record<string,unknown>) => Promise<void>): Promise<void> {
  const reader=stream.getReader(),decoder=new TextDecoder('utf-8',{fatal:true});
  let buffer='',ended=false;
  try {
    while (true) {
      const {value,done}=await reader.read();
      buffer+=decoder.decode(value,{stream:!done});
      if (buffer.length > 262144) throw new Error('流式数据超限，已停止。');
      let match: RegExpExecArray | null;
      while ((match=/\r?\n\r?\n/.exec(buffer))) {
        const packet=buffer.slice(0,match.index); buffer=buffer.slice(match.index+match[0].length);
        let event='message'; const data: string[]=[];
        for (const line of packet.split(/\r?\n/)) { if (line.startsWith('event:')) event=line.slice(6).trim(); else if(line.startsWith('data:')) data.push(line.slice(5).trimStart()); }
        if (!data.length) continue;
        if (ended || !['accepted','delta','completed','failed'].includes(event)) throw new Error('流式协议不匹配，已停止。');
        let parsed: unknown; try { parsed=JSON.parse(data.join('\n')); } catch { throw new Error('流式协议不匹配，已停止。'); }
        if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) throw new Error('流式协议不匹配，已停止。');
        await onEvent(event,parsed as Record<string,unknown>);
        ended=event === 'completed' || event === 'failed';
      }
      if(done) break;
    }
    if(!ended) throw new Error('连接中断，仅保留本机已保存的部分回复；不会自动重试。');
  } finally { await reader.cancel().catch(()=>{}); reader.releaseLock(); }
}

