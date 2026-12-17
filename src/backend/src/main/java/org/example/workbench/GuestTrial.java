package org.example.workbench;

import jakarta.servlet.http.*;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import java.time.*;
import java.util.*;

/** Guest identity and cumulative quota. No WeChat identity or admin authority is created here. */
@Component
class GuestTrial {
    static final long COOKIE_SECONDS=365L*86400;
    final Store store;
    GuestTrial(Store store){this.store=store;}
    record Config(Boolean enabled,Integer limit,Integer perMinute,Integer dailyLimit,List<UUID> allowedAgentIds,Long revision){}
    Map<String,Object> configRow(boolean lock){return store.one("select * from guest_trial_config where id=1"+(lock?" for update":""));}
    int number(Map<String,Object> c,String key){return ((Number)c.get(key)).intValue();}
    Map<String,Object> configuration(){return store.transaction(()->{var c=configRow(true);return Map.of("enabled",c.get("enabled"),"limit",c.get("roundLimit"),"perMinute",c.get("perMinute"),"dailyLimit",c.get("dailyLimit"),"revision",c.get("revision"),"allowedAgentIds",store.db.queryForList("select agent_id from guest_allowed_agents order by agent_id",UUID.class));});}
    Map<String,Object> configure(Config input){
        ApiError.require(input.enabled()!=null&&input.limit()!=null&&input.limit()>=1&&input.limit()<=1000&&input.perMinute()!=null&&input.perMinute()>=1&&input.perMinute()<=10000&&input.dailyLimit()!=null&&input.dailyLimit()>=1&&input.dailyLimit()<=1000000&&input.allowedAgentIds()!=null&&input.allowedAgentIds().size()<=200&&input.allowedAgentIds().stream().allMatch(Objects::nonNull)&&input.revision()!=null,400,"INVALID_TRIAL_CONFIGURATION");
        return store.transaction(()->{
            var c=configRow(true);ApiError.require(((Number)c.get("revision")).longValue()==input.revision(),409,"TRIAL_CONFIGURATION_CHANGED");
            var ids=new HashSet<>(input.allowedAgentIds());
            for(UUID id:ids)ApiError.require(store.db.queryForObject("select count(*) from agents where id=? and owner_org_id=?",Integer.class,id,Store.ORG)==1,400,"INVALID_TRIAL_CONFIGURATION");
            store.db.update("update guest_trial_config set enabled=?,round_limit=?,per_minute=?,daily_limit=?,revision=revision+1 where id=1",input.enabled(),input.limit(),input.perMinute(),input.dailyLimit());
            store.db.update("delete from guest_allowed_agents");for(UUID id:ids)store.db.update("insert into guest_allowed_agents(agent_id) values(?)",id);
            return configuration();
        });
    }
    static boolean isGuest(HttpServletRequest r){return Security.identity(r).user()!=null&&"guest".equals(Security.identity(r).method());}
    void cookie(HttpServletResponse p,String name,String value){p.addHeader("Set-Cookie",ResponseCookie.from(name,value).path("/").httpOnly(true).secure(store.settings.env.getProperty("server.servlet.session.cookie.secure",Boolean.class,false)).sameSite("Lax").maxAge(COOKIE_SECONDS).build().toString());}
    UUID lookup(String raw){if(!raw.matches("[a-f0-9]{64}"))return null;var found=store.rows("select user_id from guest_identities where token_hash=? and expires_at>CURRENT_TIMESTAMP",Store.digest(raw));return found.isEmpty()?null:(UUID)found.get(0).get("userId");}
    void enter(HttpServletRequest r,HttpServletResponse p){
        ApiError.require(Security.identity(r).user()==null||isGuest(r),409,"ALREADY_WECHAT_USER");
        String old=WechatAuth.cookie(r,"WB_GUEST");UUID existing=lookup(old);String token=existing==null?WechatAuth.token():old;
        UUID id=store.transaction(()->{ApiError.require(Boolean.TRUE.equals(configRow(true).get("enabled")),403,"TRIAL_DISABLED");
            if(existing!=null){store.requireActive(existing);return existing;}
            UUID created=store.newUser();store.db.update("insert into guest_identities(user_id,token_hash,expires_at) values(?,?,?)",created,Store.digest(token),OffsetDateTime.now(ZoneOffset.UTC).plusDays(365));return created;
        });
        r.changeSessionId();var s=r.getSession();s.setAttribute("user",id);s.setAttribute("authMethod","guest");s.setAttribute("guestDevice",Store.digest(token));s.removeAttribute("wechatDevice");s.setAttribute("csrf",Security.token());
        cookie(p,"WB_GUEST",token);cookie(p,"WB_GUEST_ACTIVE","1");
        Security.identify(r,id,"guest");
    }
    void restore(HttpServletRequest r){
        var s=r.getSession(false);if(Security.identity(r).user()!=null){if(s!=null)s.removeAttribute("guestDevice");return;}
        String raw=WechatAuth.cookie(r,"WB_GUEST");UUID id="1".equals(WechatAuth.cookie(r,"WB_GUEST_ACTIVE"))?lookup(raw):null;
        if(id==null||store.db.queryForObject("select count(*) from users u join organization_memberships m on m.user_id=u.id where u.id=? and u.status='active' and u.identity_kind='anonymous' and m.org_id=? and m.status='active'",Integer.class,id,Store.ORG)!=1){if(s!=null){s.removeAttribute("guestDevice");if("guest".equals(s.getAttribute("authMethod"))){s.removeAttribute("user");s.removeAttribute("authMethod");}}return;}
        s=r.getSession();s.setAttribute("user",id);s.setAttribute("authMethod","guest");s.setAttribute("guestDevice",Store.digest(raw));
        Security.identify(r,id,"guest");
    }
    void logout(HttpServletRequest r,HttpServletResponse p){var s=r.getSession(false);if(s!=null)s.removeAttribute("guestDevice");cookie(p,"WB_GUEST_ACTIVE","0");}
    Map<String,Object> snapshot(HttpServletRequest r){
        var c=configRow(false);int used=0,reserved=0,held=0;
        if(isGuest(r)){
            UUID user=Security.user(r);reconcile(user);
            for(var row:store.rows("select state,count(*) as n from guest_trial_requests where user_id=? group by state",user)){
                int n=((Number)row.get("n")).intValue();switch((String)row.get("state")){case "charged"->used=n;case "reserved"->reserved=n;case "held"->held=n;default->{}}
            }
        }
        boolean enabled=Boolean.TRUE.equals(c.get("enabled"));int limit=number(c,"roundLimit"),remaining=Math.max(0,limit-used-reserved-held);
        return Map.of("enabled",enabled,"limit",limit,"used",used,"reserved",reserved,"held",held,"remaining",remaining,"canChat",enabled&&remaining>0&&reserved==0);
    }
    boolean allowed(UUID aid){return store.db.queryForObject("select count(*) from guest_allowed_agents where agent_id=?",Integer.class,aid)==1;}
    void requireAgent(UUID aid,UUID vid){ApiError.require(store.db.queryForObject("select count(*) from guest_allowed_agents g join agents a on a.id=g.agent_id where a.id=? and a.current_version_id=? and a.status='enabled' and a.owner_org_id=?",Integer.class,aid,vid,Store.ORG)==1,403,"TRIAL_AGENT_UNAVAILABLE");}
    // Caller holds the organization lock and inserts the request in this same transaction.
    void reserve(UUID user,UUID request,UUID aid,UUID vid){
        var c=configRow(true);ApiError.require(Boolean.TRUE.equals(c.get("enabled")),403,"TRIAL_DISABLED");requireAgent(aid,vid);
        store.one("select user_id from guest_identities where user_id=? for update",user);reconcile(user);
        int held=store.db.queryForObject("select count(*) from guest_trial_requests where user_id=? and state<>'released'",Integer.class,user);
        ApiError.require(held<number(c,"roundLimit"),429,"TRIAL_QUOTA_EXHAUSTED");
        ApiError.require(store.db.queryForObject("select count(*) from guest_trial_requests where user_id=? and state='reserved'",Integer.class,user)==0,429,"TRIAL_REQUEST_IN_PROGRESS");
        ApiError.require(store.db.queryForObject("select count(*) from guest_trial_requests where user_id=? and created_at>?",Integer.class,user,OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(1))<number(c,"perMinute"),429,"TRIAL_RATE_LIMITED");
        ApiError.require(store.db.queryForObject("select count(*) from guest_trial_requests where created_at>=?",Integer.class,LocalDate.now(ZoneOffset.UTC).atStartOfDay().atOffset(ZoneOffset.UTC))<number(c,"dailyLimit"),429,"TRIAL_DAILY_LIMIT");
        store.db.update("insert into guest_trial_requests(request_id,user_id,state) values(?,?,'reserved')",request,user);
    }
    void output(UUID request){store.db.update("update guest_trial_requests set output_started=true,state=case when state in ('released','held') then 'charged' else state end,updated_at=CURRENT_TIMESTAMP where request_id=? and output_started=false",request);}
    void settle(UUID request){store.db.update("update guest_trial_requests set state=case when output_started=true or (select status from model_requests where id=request_id)='succeeded' then 'charged' when (select status from model_requests where id=request_id)='failed' then 'released' else 'held' end,updated_at=CURRENT_TIMESTAMP where request_id=? and state in ('reserved','held')",request);}
    void reconcile(UUID user){for(var row:store.rows("select g.request_id from guest_trial_requests g join model_requests m on m.id=g.request_id where g.user_id=? and g.state in ('reserved','held') and m.status in ('succeeded','failed','unknown','rejected')",user))settle((UUID)row.get("requestId"));}
}
