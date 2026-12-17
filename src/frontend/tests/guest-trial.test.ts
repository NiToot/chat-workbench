import {describe,it,expect} from 'vitest';
import {failureText} from '../src/chatExperience';
describe('guest limits are not reported as model failure',()=>{
 it.each([
  ['TRIAL_RATE_LIMITED','一分钟'],['TRIAL_DAILY_LIMIT','今日'],['TRIAL_DISABLED','暂停'],['TRIAL_QUOTA_EXHAUSTED','次数'],['TRIAL_AGENT_UNAVAILABLE','助手'],['TRIAL_REQUEST_IN_PROGRESS','处理']
 ])('renders %s with an actionable explanation',(errorCode,expected)=>{
  const text=failureText({status:'rejected',errorCode,content:''});expect(text).toContain(expected);expect(text).not.toContain('AI 服务暂时不可用');
 });
});
