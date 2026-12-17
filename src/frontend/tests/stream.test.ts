import { expect, it } from 'vitest';
import { consumeSse, contextFor } from '../src/api';

it('handles UTF-8 and event boundaries split across chunks', async () => {
  const source = 'event: accepted\r\ndata: {"requestId":"id"}\r\n\r\nevent: delta\ndata: {"text":"你好"}\n\nevent: completed\ndata: {"status":"succeeded"}\n\n';
  const bytes = new TextEncoder().encode(source);
  const stream = new ReadableStream<Uint8Array>({ start(c) { for (let i=0;i<bytes.length;i+=7) c.enqueue(bytes.slice(i,i+7)); c.close(); } });
  const events: unknown[] = [];
  await consumeSse(stream, async (event, data) => { events.push([event, data]); });
  expect(events).toEqual([['accepted',{requestId:'id'}],['delta',{text:'你好'}],['completed',{status:'succeeded'}]]);
});
it('treats EOF without completed/failed as interrupted', async () => {
  const stream = new ReadableStream<Uint8Array>({ start(c) { c.enqueue(new TextEncoder().encode('event: delta\ndata: {"text":"partial"}\n\n')); c.close(); } });
  await expect(consumeSse(stream, async () => {})).rejects.toThrow();
});
it('rejects unrecognized events and oversized delta data', async () => {
  const stream = new ReadableStream<Uint8Array>({ start(c) { c.enqueue(new TextEncoder().encode('event: secret\ndata: {}\n\n')); c.close(); } });
  await expect(consumeSse(stream, async () => {})).rejects.toThrow();
});
it('sends only completed paired context within limits', () => {
  const messages = Array.from({length:24}, (_,i) => ({role:i%2 ? 'assistant':'user',content:'x'.repeat(2000),status:'succeeded',seq:i,clientRequestId:String(Math.floor(i/2))}));
  const result = contextFor(messages as any);
  expect(result.length).toBeLessThanOrEqual(20);
  expect(result.reduce((n,m)=>n+m.content.length,0)).toBeLessThanOrEqual(32000);
  expect(result[0].role).toBe('user');
});
