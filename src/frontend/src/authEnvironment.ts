export function loginEnvironment(ua:string,touchPoints=0):'wechat-mobile'|'desktop'|'external-mobile' {
  const mobile=/Android|iPhone|iPad|iPod/i.test(ua)||/Macintosh/i.test(ua)&&touchPoints>1;
  if(!mobile) return 'desktop';
  return /MicroMessenger/i.test(ua)?'wechat-mobile':'external-mobile';
}
