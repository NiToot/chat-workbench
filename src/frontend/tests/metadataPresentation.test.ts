import {expect,it} from 'vitest';
import {statusLabel,metadataValue} from '../src/metadataPresentation';
it('translates states without changing protocol values or hiding unknown states',()=>{
 expect(statusLabel('succeeded')).toBe('已完成');expect(statusLabel('unknown')).toBe('结果待核对');
 expect(statusLabel('new-state')).toBe('未识别状态');
 expect(metadataValue('providerRoute','primary')).toBe('主用接口');
 expect(metadataValue('inputTokens',null)).toBe('未提供');expect(metadataValue('inputTokens',0)).toBe('0');
 expect(metadataValue('model','gpt-example')).toBe('gpt-example');
});
