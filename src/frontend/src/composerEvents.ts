/** Shared Enter handling for hardware keyboards and mobile beforeinput events.
 * IME confirmation must never be interpreted as a submission. Unknown/noncancelable
 * mobile input is left intact; the explicit Send button remains available.
 */
export function createComposerEvents(submit:()=>void) {
  let composing=false, compositionEndedAt=-Infinity;
  let allowLineBreak=false, sentByKey=false, confirmingIme=false;
  const lineBreak=(event:InputEvent)=>event.inputType==='insertLineBreak' || event.inputType==='insertParagraph';
  const imeActive=(event:KeyboardEvent|InputEvent)=>composing || event.isComposing || confirmingIme
    // Some Safari versions end composition before delivering its confirming Enter.
    || event.timeStamp-compositionEndedAt>=0 && event.timeStamp-compositionEndedAt<100;
  return {
    isComposing:()=>composing,
    compositionStart() { composing=true; confirmingIme=false; },
    compositionEnd(event:CompositionEvent) { composing=false; compositionEndedAt=event.timeStamp; },
    keydown(event:KeyboardEvent) {
      if(event.key!=='Enter') { allowLineBreak=false; sentByKey=false; confirmingIme=false; return; }
      if(event.keyCode===229) confirmingIme=true;
      if(imeActive(event)) return;
      allowLineBreak=event.shiftKey || event.altKey;
      if(allowLineBreak) return;
      event.preventDefault();
      sentByKey=true;
      if(!event.repeat) submit();
    },
    keyup(event:KeyboardEvent) {
      if(event.key==='Enter') {allowLineBreak=false;sentByKey=false;confirmingIme=false;}
    },
    beforeinput(event:InputEvent) {
      if(!lineBreak(event) || !event.cancelable || imeActive(event) || allowLineBreak) return;
      event.preventDefault();
      if(!sentByKey) submit();
    },
    input(event:Event) {
      const input=event as InputEvent;
      if(!lineBreak(input) && !composing && !input.isComposing) {sentByKey=false;confirmingIme=false;}
    },
    blur() {composing=false;allowLineBreak=false;sentByKey=false;confirmingIme=false;},
  };
}
