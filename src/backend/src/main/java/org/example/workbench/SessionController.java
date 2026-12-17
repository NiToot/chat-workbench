package org.example.workbench;

import jakarta.servlet.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.ResponseCookie;
import java.util.*;

@RestController
class SessionController {
    final Store store;final Settings settings;final WechatAuth auth;final GuestTrial trial;
    SessionController(Store store,Settings settings,WechatAuth auth,GuestTrial trial){this.store=store;this.settings=settings;this.auth=auth;this.trial=trial;}
    record Login(String accessCode){} record AdminLogin(String password){}
    @GetMapping("/api/session") Map<String,Object> session(HttpServletRequest r){HttpSession s=r.getSession();var result=new LinkedHashMap<String,Object>();result.put("authenticated",Security.identity(r).user()!=null);result.put("userId",Security.identity(r).user());result.put("authMethod",Security.identity(r).method());result.put("wechatConfigured",auth.client.configured());result.put("appScope",settings.text("scope"));result.put("csrfToken",Security.csrf(s));result.put("admin",Security.isAdmin(s));result.put("providerMode",settings.mode());result.put("models",settings.models());result.put("trial",trial.snapshot(r));return result;}

    @PostMapping("/api/session") Map<String,Object> login(@RequestBody Login data){throw new ApiError(403,"WECHAT_LOGIN_REQUIRED");}
    @PostMapping("/api/logout") Map<String,Object> logout(HttpServletRequest r,HttpServletResponse response){trial.logout(r,response);auth.logout(r,response);return Map.of("ok",true);}
    @PostMapping("/api/admin/login") Map<String,Object> adminLogin(@RequestBody AdminLogin data,HttpServletRequest r){ApiError.require(Security.password(data.password(),settings.text("admin-hash")),401,"INVALID_CREDENTIALS");r.getSession();r.changeSessionId();r.getSession().setAttribute("adminUntil",java.time.Instant.now().getEpochSecond()+1800);r.getSession().setAttribute("csrf",Security.token());return session(r);}
    @PostMapping("/api/admin/logout") Map<String,Object> adminLogout(HttpServletRequest r){Security.admin(r);r.getSession().removeAttribute("adminUntil");r.changeSessionId();r.getSession().setAttribute("csrf",Security.token());return Map.of("ok",true);}
    @GetMapping("/api/health") Map<String,Object> health(){store.db.queryForObject("select 1",Integer.class);return Map.of("status","ok","providerMode",settings.mode());}
}
