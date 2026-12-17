package org.example.workbench;

import jakarta.servlet.http.*;
import org.springframework.stereotype.Component;
import org.springframework.http.ResponseCookie;
import java.time.*;
import java.util.*;
import java.security.SecureRandom;

@Component
class WechatAuth {
    final Store store; final WechatClient client;
    WechatAuth(Store store,WechatClient client){this.store=store;this.client=client;}
    static String token(){byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);return HexFormat.of().formatHex(bytes);}
    static String cookie(HttpServletRequest r,String name){if(r.getCookies()!=null)for(var c:r.getCookies())if(c.getName().equals(name))return c.getValue();return "";}
    void cookie(HttpServletResponse p,String name,String value,String path,String sameSite,long age){p.addHeader("Set-Cookie",ResponseCookie.from(name,value).path(path).httpOnly(true).secure(store.settings.env.getProperty("server.servlet.session.cookie.secure",Boolean.class,false)).sameSite(sameSite).maxAge(age).build().toString());}
    String browser(HttpServletRequest r){var s=r.getSession();if(s.getAttribute("qrBrowser")==null)s.setAttribute("qrBrowser",token());return Store.digest((String)s.getAttribute("qrBrowser"));}
    void requireConfigured(){ApiError.require(client.configured(),503,"WECHAT_NOT_CONFIGURED");}
    void cleanup(){store.db.update("delete from wechat_oauth_transactions where expires_at<CURRENT_TIMESTAMP");store.db.update("delete from wechat_login_requests where expires_at<CURRENT_TIMESTAMP");store.db.update("delete from wechat_device_sessions where expires_at<CURRENT_TIMESTAMP or last_seen_at<?",OffsetDateTime.now(ZoneOffset.UTC).minusDays(1));}
    synchronized UUID identity(String openid){
        var found=store.rows("select user_id from user_identities where appid=? and openid=?",client.appid(),openid);
        if(!found.isEmpty()){UUID id=(UUID)found.get(0).get("userId");store.requireActive(id);return id;}
        try {return store.transaction(()->{UUID id=UUID.randomUUID();store.db.update("insert into users(id,status,identity_kind) values(?,'active','wechat')",id);store.db.update("insert into user_identities(id,user_id,provider,appid,openid) values(?,?,'wechat',?,?)",UUID.randomUUID(),id,client.appid(),openid);store.db.update("insert into organization_memberships(id,org_id,user_id,status) values(?,?,?,'active')",UUID.randomUUID(),Store.ORG,id);return id;});}
        catch(org.springframework.dao.DuplicateKeyException e){var id=(UUID)store.one("select user_id from user_identities where appid=? and openid=?",client.appid(),openid).get("userId");store.requireActive(id);return id;}
    }
    void establish(HttpServletRequest r,HttpServletResponse p,UUID user,String method){
        store.requireActive(user);String value=token();String hash=Store.digest(value);
        store.db.update("insert into wechat_device_sessions(token_hash,user_id,auth_method,expires_at) values(?,?,?,?)",hash,user,method,OffsetDateTime.now(ZoneOffset.UTC).plusDays(7));
        r.getSession();r.changeSessionId();var s=r.getSession();s.setAttribute("user",user);s.setAttribute("wechatDevice",hash);s.setAttribute("authMethod",method);s.setAttribute("csrf",Security.token());
        s.removeAttribute("guestDevice");cookie(p,"WB_GUEST_ACTIVE","0","/","Lax",365L*86400);
        Security.identify(r,user,method);
        cookie(p,"WB_WX",value,"/","Strict",7*86400);cookie(p,"WB_ID","","/","Strict",0);
    }
    void restore(HttpServletRequest r){
        Security.identify(r,null,null);
        var s=r.getSession(false);String raw=cookie(r,"WB_WX");String hash=raw.matches("[a-f0-9]{64}")?Store.digest(raw):s!=null?(String)s.getAttribute("wechatDevice"):null;
        var found=hash==null||!client.configured()?List.<Map<String,Object>>of():store.rows("select d.user_id,d.auth_method from wechat_device_sessions d join users u on u.id=d.user_id where d.token_hash=? and d.expires_at>CURRENT_TIMESTAMP and d.last_seen_at>? and u.status='active' and u.identity_kind='wechat' and exists(select 1 from user_identities i where i.user_id=u.id and i.appid=?)",hash,OffsetDateTime.now(ZoneOffset.UTC).minusDays(1),client.appid());
        if(found.isEmpty()){if(s!=null){s.removeAttribute("wechatDevice");if(!"guest".equals(s.getAttribute("authMethod"))){s.removeAttribute("user");s.removeAttribute("authMethod");}}return;}
        UUID user=(UUID)found.get(0).get("userId");s=r.getSession();
        Security.identify(r,user,(String)found.get(0).get("authMethod"));
        if(!user.equals(s.getAttribute("user"))){r.changeSessionId();s.setAttribute("csrf",Security.token());}
        s.setAttribute("user",user);s.setAttribute("wechatDevice",hash);s.setAttribute("authMethod",found.get(0).get("authMethod"));
        store.db.update("update wechat_device_sessions set last_seen_at=CURRENT_TIMESTAMP where token_hash=?",hash);
    }
    void logout(HttpServletRequest r,HttpServletResponse p){var s=r.getSession(false);if(s!=null){var hash=s.getAttribute("wechatDevice");if(hash!=null)store.db.update("delete from wechat_device_sessions where token_hash=?",hash);s.removeAttribute("user");s.removeAttribute("wechatDevice");s.removeAttribute("authMethod");s.removeAttribute("qrBrowser");r.changeSessionId();s.setAttribute("csrf",Security.token());}cookie(p,"WB_WX","","/","Strict",0);cookie(p,"WB_ID","","/","Strict",0);}
    Map<String,Object> createQr(HttpServletRequest r){
        requireConfigured();cleanup();String binding=browser(r);store.db.update("update wechat_login_requests set status='cancelled' where browser_hash=? and status in ('pending','authorized','approved')",binding);
        UUID id=UUID.randomUUID();String scan=token();String check=String.format("%06d",new SecureRandom().nextInt(1000000));var expiry=OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(2);
        String ua=Optional.ofNullable(r.getHeader("User-Agent")).orElse("");String device=ua.contains("Windows")?"Windows 浏览器":ua.contains("Mac")?"Mac 浏览器":"网页浏览器";
        store.db.update("insert into wechat_login_requests(id,scan_hash,browser_hash,check_code,device_label,status,expires_at) values(?,?,?,?,?,'pending',?)",id,Store.digest(scan),binding,check,device,expiry);
        return Map.of("id",id,"scanUrl",client.origin()+"/wechat/confirm?ticket="+scan,"checkCode",check,"expiresAt",expiry.toString());
    }
    Map<String,Object> qr(String ticket){ApiError.require(ticket!=null&&ticket.matches("[a-f0-9]{64}"),400,"QR_EXPIRED");var rows=store.rows("select * from wechat_login_requests where scan_hash=? and expires_at>CURRENT_TIMESTAMP",Store.digest(ticket));ApiError.require(!rows.isEmpty(),410,"QR_EXPIRED");return rows.get(0);}
    Map<String,Object> phoneInfo(String ticket){var q=qr(ticket);return Map.of("status",q.get("status"),"checkCode",q.get("checkCode"),"device",q.get("deviceLabel"),"expiresAt",q.get("expiresAt").toString(),"domain",URIHost());}
    String URIHost(){return java.net.URI.create(client.origin()).getHost();}
    String start(HttpServletRequest r,HttpServletResponse p,String ticket){
        requireConfigured();cleanup();UUID qr=null;
        if(ticket!=null&&!ticket.isEmpty()){var q=qr(ticket);ApiError.require("pending".equals(q.get("status")),409,"QR_ALREADY_USED");qr=(UUID)q.get("id");}
        String state=token(),binding=token();store.db.update("insert into wechat_oauth_transactions(state_hash,browser_hash,qr_id,expires_at) values(?,?,?,?)",Store.digest(state),Store.digest(binding),qr,OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(5));
        cookie(p,"WB_OAUTH",binding,"/api/auth/wechat","Lax",300);return client.authorize(state);
    }
    String callback(HttpServletRequest r,HttpServletResponse p,String state,String code){
        requireConfigured();String binding=cookie(r,"WB_OAUTH");ApiError.require(state!=null&&state.matches("[a-f0-9]{64}")&&binding.matches("[a-f0-9]{64}"),400,"WECHAT_STATE_INVALID");
        String hash=Store.digest(state);var rows=store.rows("select qr_id from wechat_oauth_transactions where state_hash=? and browser_hash=? and used=false and expires_at>CURRENT_TIMESTAMP",hash,Store.digest(binding));
        ApiError.require(!rows.isEmpty()&&store.db.update("update wechat_oauth_transactions set used=true where state_hash=? and used=false and expires_at>CURRENT_TIMESTAMP",hash)==1,400,"WECHAT_STATE_INVALID");
        UUID qrId=(UUID)rows.get(0).get("qrId");UUID user=identity(client.exchange(code));
        if(qrId!=null){ApiError.require(store.db.update("update wechat_login_requests set status='authorized',user_id=? where id=? and status='pending' and expires_at>CURRENT_TIMESTAMP",user,qrId)==1,410,"QR_EXPIRED");}
        establish(r,p,user,"mobile_oauth");cookie(p,"WB_OAUTH","","/api/auth/wechat","Lax",0);
        if(qrId!=null){r.getSession().setAttribute("qrApproval",qrId.toString());return "/wechat/confirm";}
        return "/chat";
    }
    Map<String,Object> pendingPhone(HttpServletRequest r){Object id=r.getSession().getAttribute("qrApproval");ApiError.require(id!=null,410,"QR_EXPIRED");var q=store.one("select * from wechat_login_requests where id=? and user_id=? and expires_at>CURRENT_TIMESTAMP",UUID.fromString(id.toString()),Security.wechatUser(r));return Map.of("status",q.get("status"),"checkCode",q.get("checkCode"),"device",q.get("deviceLabel"),"domain",URIHost(),"expiresAt",q.get("expiresAt").toString());}
    void decide(HttpServletRequest r,boolean approve){var s=r.getSession();Object id=s.getAttribute("qrApproval");ApiError.require(id!=null,410,"QR_EXPIRED");UUID user=Security.wechatUser(r);ApiError.require(store.db.update("update wechat_login_requests set status=? where id=? and user_id=? and status='authorized' and expires_at>CURRENT_TIMESTAMP",approve?"approved":"cancelled",UUID.fromString(id.toString()),user)==1,409,"QR_ALREADY_USED");s.removeAttribute("qrApproval");}
    Map<String,Object> status(HttpServletRequest r,UUID id){var rows=store.rows("select status,expires_at from wechat_login_requests where id=? and browser_hash=? and expires_at>CURRENT_TIMESTAMP",id,browser(r));ApiError.require(!rows.isEmpty(),410,"QR_EXPIRED");return rows.get(0);}
    void consume(HttpServletRequest r,HttpServletResponse p,UUID id){
        requireConfigured();String owner=browser(r);UUID user=store.transaction(()->{var rows=store.rows("select user_id from wechat_login_requests where id=? and browser_hash=? and status='approved' and expires_at>CURRENT_TIMESTAMP for update",id,owner);ApiError.require(!rows.isEmpty(),409,"QR_NOT_APPROVED");UUID uid=(UUID)rows.get(0).get("userId");store.requireActive(uid);ApiError.require(store.db.update("update wechat_login_requests set status='consumed' where id=? and status='approved'",id)==1,409,"QR_ALREADY_USED");return uid;});
        establish(r,p,user,"desktop_qr");
    }
}
