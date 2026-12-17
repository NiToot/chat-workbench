package org.example.workbench;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import java.io.*;
import java.security.*;
import java.time.Instant;
import java.util.*;

@Component
class Security extends OncePerRequestFilter {
    final Settings settings;final WechatAuth auth;final GuestTrial trial;final Map<String,long[]> attempts=new HashMap<>();
    Security(Settings settings,WechatAuth auth,GuestTrial trial){this.settings=settings;this.auth=auth;this.trial=trial;}
    static String token(){return UUID.randomUUID().toString()+UUID.randomUUID();}
    static String csrf(HttpSession s){if(s.getAttribute("csrf")==null)s.setAttribute("csrf",token());return (String)s.getAttribute("csrf");}
    // Captured from verified credentials for this request, never re-read mutable session fields for authorization.
    record Identity(UUID user,String method){}
    static Identity identity(HttpServletRequest r){return r.getAttribute("verifiedIdentity") instanceof Identity value?value:new Identity(null,null);}
    static void identify(HttpServletRequest r,UUID user,String method){r.setAttribute("verifiedIdentity",new Identity(user,method));}
    static UUID user(HttpServletRequest r){var id=identity(r);if(id.user()!=null&&"guest".equals(id.method()))return id.user();return wechatUser(r);}
    static UUID wechatUser(HttpServletRequest r){var id=identity(r);ApiError.require(id.user()!=null&&id.method()!=null&&Set.of("mobile_oauth","desktop_qr").contains(id.method()),401,"WECHAT_LOGIN_REQUIRED");return id.user();}
    static boolean isAdmin(HttpSession s){if(s==null)return false;Object until=s.getAttribute("adminUntil");boolean active=until instanceof Long t&&t>Instant.now().getEpochSecond();if(!active)s.removeAttribute("adminUntil");return active;}
    static void admin(HttpServletRequest r){ApiError.require(isAdmin(r.getSession(false)),403,"ADMIN_REQUIRED");}
    static boolean password(String value,String hash){return value!=null&&value.length()<=128&&new BCryptPasswordEncoder().matches(value,hash);}
    synchronized boolean rate(String key,int limit){
        long minute=Instant.now().getEpochSecond()/60;
        attempts.entrySet().removeIf(e->e.getValue()[0]<minute);
        if(attempts.size()>10000&&!attempts.containsKey(key))return false;
        long[] counter=attempts.computeIfAbsent(key,k->new long[]{minute,0});return ++counter[1]<=limit;
    }
    @Override protected void doFilterInternal(HttpServletRequest r,HttpServletResponse p,FilterChain chain)throws IOException,ServletException {
        p.setHeader("X-Content-Type-Options","nosniff");p.setHeader("Referrer-Policy","no-referrer");p.setHeader("X-Frame-Options","DENY");
        p.setHeader("Content-Security-Policy","default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'");
        p.setHeader("Cache-Control","no-store");p.setHeader("Permissions-Policy","camera=(), microphone=(), geolocation=()");
        if(!r.getRequestURI().startsWith("/api/")){chain.doFilter(r,p);return;}
        auth.restore(r);
        trial.restore(r);
        if(r.getRequestURI().startsWith("/api/auth/")&&!rate("wechat:"+r.getRemoteAddr(),settings.env.getProperty("app.max-auth-per-minute",Integer.class,120))){reject(p,429,"RATE_LIMITED");return;}
        if(r.getRequestURI().equals("/api/session")&&r.getMethod().equals("GET")&&!rate("session:"+r.getRemoteAddr(),120)){reject(p,429,"RATE_LIMITED");return;}
        boolean mutate=!Set.of("GET","HEAD","OPTIONS").contains(r.getMethod());
        if(mutate){
            if(!settings.text("origin").equals(r.getHeader("Origin"))){reject(p,403,"ORIGIN_REJECTED");return;}
            HttpSession session=r.getSession(false);
            String supplied=r.getHeader("X-CSRF-Token");
            if(session==null||supplied==null||!MessageDigest.isEqual(csrf(session).getBytes(java.nio.charset.StandardCharsets.UTF_8),supplied.getBytes(java.nio.charset.StandardCharsets.UTF_8))){reject(p,403,"CSRF_REJECTED");return;}
            if(r.getContentLengthLong()>262144){reject(p,413,"REQUEST_TOO_LARGE");return;}
            if(r.getContentType()==null||!r.getContentType().toLowerCase(Locale.ROOT).startsWith("application/json")){reject(p,415,"JSON_REQUIRED");return;}
            boolean login=r.getRequestURI().equals("/api/session")||r.getRequestURI().equals("/api/admin/login")||r.getRequestURI().equals("/api/auth/guest")||r.getRequestURI().equals("/api/auth/wechat/start")||r.getRequestURI().equals("/api/auth/qr");
            int limit=login?settings.env.getProperty("app.max-login-per-minute",Integer.class,10):settings.number("max-ip-per-minute");
            if(!rate("ip:"+r.getRemoteAddr()+":"+(login?"login":"api"),limit)){reject(p,429,"RATE_LIMITED");return;}
        }
        chain.doFilter(new HttpServletRequestWrapper(r){@Override public ServletInputStream getInputStream()throws IOException {
            var in=super.getInputStream();return new ServletInputStream(){int read;
                @Override public int read()throws IOException{int v=in.read();if(v>=0&&++read>262144)throw new IOException("REQUEST_TOO_LARGE");return v;}
                @Override public boolean isFinished(){return in.isFinished();}@Override public boolean isReady(){return in.isReady();}@Override public void setReadListener(ReadListener l){in.setReadListener(l);}
            };
        }},p);
    }
    void reject(HttpServletResponse r,int status,String code)throws IOException{r.setStatus(status);r.setContentType("application/json");r.getWriter().write("{\"code\":\""+code+"\"}");}
}
