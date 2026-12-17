import { describe, expect, it } from 'vitest';
import { createComposerEvents } from '../src/composerEvents';

function key(overrides:Partial<KeyboardEvent>={},at=1000) {
  const event=new Event('keydown',{cancelable:true});
  Object.defineProperties(event,Object.fromEntries(Object.entries({key:'Enter',keyCode:13,isComposing:false,repeat:false,shiftKey:false,altKey:false,timeStamp:at,...overrides}).map(([k,value])=>[k,{value}])));
  return event as KeyboardEvent;
}
function input(overrides:Partial<InputEvent>={},at=1000) {
  const event=new Event('beforeinput',{cancelable:overrides.cancelable ?? true});
  Object.defineProperties(event,Object.fromEntries(Object.entries({inputType:'insertLineBreak',isComposing:false,timeStamp:at,...overrides}).map(([k,value])=>[k,{value}])));
  return event as InputEvent;
}
function fixture() {let count=0;return {events:createComposerEvents(()=>count++),count:()=>count};}

describe('chat input submission boundaries',()=>{
  it('submits once when keydown and beforeinput describe the same Enter',()=>{
    const f=fixture(),e=key();f.events.keydown(e);f.events.beforeinput(input());
    expect(f.count()).toBe(1);expect(e.defaultPrevented).toBe(true);
  });
  it('preserves Shift+Enter even when beforeinput follows it',()=>{
    const f=fixture(),e=key({shiftKey:true}),i=input();f.events.keydown(e);f.events.beforeinput(i);
    expect(f.count()).toBe(0);expect(e.defaultPrevented || i.defaultPrevented).toBe(false);
    f.events.keyup(key());f.events.keydown(key());expect(f.count()).toBe(1);
  });
  it('does not consume the IME confirmation or submit it',()=>{
    const f=fixture(),e=key({isComposing:true});f.events.compositionStart();f.events.keydown(e);f.events.beforeinput(input({isComposing:true}));
    expect(f.count()).toBe(0);expect(e.defaultPrevented).toBe(false);
  });
  it('guards Safari compositionend before Enter, including a following mobile input event',()=>{
    const f=fixture();f.events.compositionStart();f.events.compositionEnd(key({},1000) as unknown as CompositionEvent);
    f.events.keydown(key({},1001));f.events.beforeinput(input({},1002));expect(f.count()).toBe(0);
    f.events.keyup(key());f.events.keydown(key({},1200));expect(f.count()).toBe(1);
  });
  it('guards legacy 229 even when isComposing is false and composition events are absent',()=>{
    const f=fixture();f.events.keydown(key({keyCode:229}));f.events.beforeinput(input());expect(f.count()).toBe(0);
    f.events.keyup(key());f.events.keydown(key());expect(f.count()).toBe(1);
  });
  it('supports a mobile newline event without any keydown',()=>{
    const f=fixture(),e=input();f.events.beforeinput(e);expect(f.count()).toBe(1);expect(e.defaultPrevented).toBe(true);
  });
  it('leaves noncancelable and ambiguous input intact',()=>{
    const f=fixture(),e=input({cancelable:false});f.events.beforeinput(e);f.events.beforeinput(input({inputType:'insertFromPaste',data:'a\nb'}));
    f.events.beforeinput(input({inputType:'insertText',data:'\n'}));expect(f.count()).toBe(0);expect(e.defaultPrevented).toBe(false);
  });
  it('does not submit a held key or its corresponding beforeinput',()=>{
    const f=fixture();f.events.keydown(key({repeat:true}));f.events.beforeinput(input());expect(f.count()).toBe(0);
  });
  it('clears stale key state when mobile input starts a new message without keyup',()=>{
    const f=fixture();f.events.keydown(key());f.events.input(input({inputType:'insertText',data:'新'}));f.events.beforeinput(input());expect(f.count()).toBe(2);
  });
});
