package org.example.workbench;

import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.*;
import java.net.*;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={"spring.profiles.active=local","spring.datasource.url=jdbc:h2:mem:guesttrial;MODE=PostgreSQL;DB_CLOSE_DELAY=-1","app.origin=http://127.0.0.1:5173","app.max-ip-per-minute=10000","app.max-auth-per-minute=10000","app.max-login-per-minute=10000","app.max-user-per-minute=10000","app.max-daily-requests=100000","app.max-user-daily-requests=10000","app.ai-timeout-seconds=1"})
@Import({GuestTrialTest.Transport.class,TestWechatConfiguration.class})
class GuestTrialTest {
    @TestConfiguration static class Transport {
        @Bean @Primary ModelGateway testGateway(Settings s,ObjectMapper j){return new ModelGateway(s,j){@Override Result generate(Map<String,Object> v,ChatController.Question q,Delta d)throws Exception {
            if(q.question().equals("definite-failure"))throw new Failure("UPSTREAM_UNAVAILABLE","failed");
            if(q.question().equals("unknown"))throw new Failure("UPSTREAM_PROTOCOL","unknown");
            if(q.question().equals("slow"))Thread.sleep(350);
            d.accept("Automated transport fixture");
            if(q.question().equals("partial"))throw new Failure("UPSTREAM_FAILED","failed");
            return new Result(null,5L,5L,null);
        }};}
    }
    @DynamicPropertySource static void config(DynamicPropertyRegistry r){r.add("app.admin-hash",()->new BCryptPasswordEncoder(4).encode("guest-admin-test"));r.add("app.ai-model",()->"test-model");r.add("app.ai-endpoint",()->"https://fixture.invalid/responses");r.add("app.ai-key",()->"sk-test-only");}
    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired Store store;
    @Autowired Security security;
    @Autowired GuestTrial trial;
    @Autowired WechatAuth auth;
    Client admin,guest;String aid,vid;
    class Client {
        CookieManager cookies=new CookieManager(null,CookiePolicy.ACCEPT_ALL);
        HttpClient http=HttpClient.newBuilder().cookieHandler(cookies).build();String csrf;
        HttpResponse<String> call(String method,String path,Object data)throws Exception {
            var b=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).timeout(Duration.ofSeconds(30)).header("Origin","http://127.0.0.1:5173");
            if(csrf!=null)b.header("X-CSRF-Token",csrf);
            if(data==null)b.method(method,HttpRequest.BodyPublishers.noBody());else b.header("Content-Type","application/json").method(method,HttpRequest.BodyPublishers.ofString(json.writeValueAsString(data)));
            return http.send(b.build(),HttpResponse.BodyHandlers.ofString());
        }
        JsonNode session()throws Exception {var r=call("GET","/api/session",null);assertEquals(200,r.statusCode(),r.body());var n=json.readTree(r.body());csrf=n.path("csrfToken").asText();return n;}
        void enter()throws Exception {session();var r=call("POST","/api/auth/guest",Map.of());assertEquals(200,r.statusCode(),r.body());session();}
        HttpResponse<String> ask(UUID id,String text)throws Exception{return call("POST","/api/chat/stream",Map.of("clientRequestId",id,"agentId",aid,"agentVersionId",vid,"question",text,"context",List.of()));}
    }
    @BeforeEach void setup()throws Exception {
        admin=new Client();admin.session();assertEquals(200,admin.call("POST","/api/admin/login",Map.of("password","guest-admin-test")).statusCode());admin.session();
        var a=json.readTree(admin.call("GET","/api/admin/agents",null).body()).get(0);aid=a.path("id").asText();vid=a.path("currentVersionId").asText();
        configure(true,10,10000,10000,List.of(aid));guest=new Client();
    }
    void configure(boolean enabled,int limit,int perMinute,int daily,List<String> allowed)throws Exception {
        var current=admin.call("GET","/api/admin/guest-trial",null);assertEquals(200,current.statusCode(),current.body());
        long revision=json.readTree(current.body()).path("revision").asLong();
        var saved=admin.call("PUT","/api/admin/guest-trial",Map.of("enabled",enabled,"limit",limit,"perMinute",perMinute,"dailyLimit",daily,"allowedAgentIds",allowed,"revision",revision));assertEquals(200,saved.statusCode(),saved.body());
    }
    @Test void switchAndPermissions()throws Exception {
        configure(false,10,6,1000,List.of(aid));guest.session();assertEquals(403,guest.call("POST","/api/auth/guest",Map.of()).statusCode());
        configure(true,10,6,1000,List.of(aid));guest.enter();assertEquals("guest",guest.session().path("authMethod").asText());assertFalse(guest.session().path("admin").asBoolean());
        assertEquals(403,guest.call("GET","/api/admin/guest-trial",null).statusCode());assertEquals(403,guest.call("GET","/api/admin/agents",null).statusCode());
        assertEquals(403,guest.call("PUT","/api/admin/guest-trial",Map.of()).statusCode());
        assertEquals(403,guest.call("POST","/api/session",Map.of("accessCode","anything")).statusCode());
        configure(false,10,6,1000,List.of(aid));assertFalse(guest.session().path("trial").path("canChat").asBoolean());assertEquals(403,guest.ask(UUID.randomUUID(),"off").statusCode());
    }
    @Test void tenRoundsAndEleventhRejected()throws Exception {guest.enter();for(int i=0;i<10;i++){var r=guest.ask(UUID.randomUUID(),"round "+i);assertEquals(200,r.statusCode(),r.body());assertTrue(r.body().contains("event:completed"));}assertEquals(0,guest.session().path("trial").path("remaining").asInt());var last=guest.ask(UUID.randomUUID(),"eleven");assertEquals(429,last.statusCode());assertTrue(last.body().contains("TRIAL_QUOTA_EXHAUSTED"));}
    @Test void identityAndQuotaSurviveSessionLossAndLogout()throws Exception {
        guest.enter();String uid=guest.session().path("userId").asText();guest.ask(UUID.randomUUID(),"one");
        for(var c:new ArrayList<>(guest.cookies.getCookieStore().getCookies()))if(c.getName().equals("JSESSIONID"))guest.cookies.getCookieStore().remove(null,c);
        assertEquals(uid,guest.session().path("userId").asText());assertEquals(9,guest.session().path("trial").path("remaining").asInt());
        assertEquals(200,guest.call("POST","/api/logout",Map.of()).statusCode());assertFalse(guest.session().path("authenticated").asBoolean());guest.enter();assertEquals(uid,guest.session().path("userId").asText());assertEquals(9,guest.session().path("trial").path("remaining").asInt());
    }
    @Test void definiteFailureRefundPartialChargeUnknownHold()throws Exception {
        guest.enter();guest.ask(UUID.randomUUID(),"definite-failure");assertEquals(10,guest.session().path("trial").path("remaining").asInt());
        guest.ask(UUID.randomUUID(),"partial");assertEquals(1,guest.session().path("trial").path("used").asInt());
        guest.ask(UUID.randomUUID(),"unknown");var t=guest.session().path("trial");assertEquals(8,t.path("remaining").asInt());assertEquals(1,t.path("held").asInt());
    }
    @Test void duplicatesAndConcurrentFinalRoundCannotOverspend()throws Exception {
        configure(true,1,10000,10000,List.of(aid));guest.enter();var pool=Executors.newFixedThreadPool(2);UUID one=UUID.randomUUID();
        try {var first=pool.submit(()->guest.ask(one,"slow"));var second=pool.submit(()->guest.ask(UUID.randomUUID(),"slow"));var codes=new ArrayList<>(List.of(first.get().statusCode(),second.get().statusCode()));Collections.sort(codes);assertEquals(List.of(200,429),codes);}finally{pool.shutdownNow();}
        assertEquals(1,guest.session().path("trial").path("used").asInt());
        UUID accepted=db.queryForObject("select client_request_id from model_requests where user_id=?",UUID.class,UUID.fromString(guest.session().path("userId").asText()));assertEquals(409,guest.ask(accepted,"duplicate").statusCode());
    }
    @Test void changingLimitAndSwitchNeverResetUsage()throws Exception {guest.enter();guest.ask(UUID.randomUUID(),"one");configure(true,1,10000,10000,List.of(aid));assertEquals(0,guest.session().path("trial").path("remaining").asInt());configure(false,20,10000,10000,List.of(aid));configure(true,20,10000,10000,List.of(aid));assertEquals(19,guest.session().path("trial").path("remaining").asInt());}
    @Test void whitelistAndOwnershipEnforced()throws Exception {guest.enter();UUID id=UUID.randomUUID();guest.ask(id,"private");UUID server=db.queryForObject("select id from model_requests where client_request_id=?",UUID.class,id);var other=new Client();other.enter();assertEquals(404,other.call("GET","/api/model-requests/"+server,null).statusCode());configure(true,10,10000,10000,List.of());assertEquals("[]",guest.call("GET","/api/agents",null).body());assertEquals(403,guest.ask(UUID.randomUUID(),"blocked agent").statusCode());assertEquals(403,guest.call("GET","/api/agents/"+aid+"/versions/"+vid,null).statusCode());}
    @Test void failedAttemptsStillHitRateLimit()throws Exception {configure(true,10,1,10000,List.of(aid));guest.enter();guest.ask(UUID.randomUUID(),"definite-failure");var next=guest.ask(UUID.randomUUID(),"again");assertEquals(429,next.statusCode());assertTrue(next.body().contains("TRIAL_RATE_LIMITED"));assertEquals(10,guest.session().path("trial").path("remaining").asInt());}
    @Test void adminWithoutWechatIsNotChatUser()throws Exception {assertFalse(admin.session().path("authenticated").asBoolean());assertEquals(401,admin.ask(UUID.randomUUID(),"admin").statusCode());guest.enter();assertEquals(200,guest.call("POST","/api/admin/login",Map.of("password","guest-admin-test")).statusCode());guest.session();guest.call("POST","/api/admin/logout",Map.of());assertEquals("guest",guest.session().path("authMethod").asText());}
    @Test void csrfAndConfigRevisionProtected()throws Exception {guest.session();guest.csrf="wrong";assertEquals(403,guest.call("POST","/api/auth/guest",Map.of()).statusCode());assertEquals(409,admin.call("PUT","/api/admin/guest-trial",Map.of("enabled",true,"limit",10,"perMinute",6,"dailyLimit",1000,"allowedAgentIds",List.of(aid),"revision",-1)).statusCode());}
    @Test void restartedUnknownQuotaIsHeld()throws Exception {guest.enter();UUID id=UUID.randomUUID();guest.ask(id,"one");db.update("update model_requests set status='dispatched' where client_request_id=?",id);db.update("update guest_trial_requests set state='reserved',output_started=false where request_id=(select id from model_requests where client_request_id=?)",id);store.seed();var t=guest.session().path("trial");assertEquals(1,t.path("held").asInt());assertEquals(9,t.path("remaining").asInt());}
    @Test void verifiedRequestIdentityCannotChangeDuringConcurrentSessionMutation()throws Exception {
        guest.enter();UUID uid=UUID.fromString(guest.session().path("userId").asText());
        var request=new org.springframework.mock.web.MockHttpServletRequest("GET","/api/agents");
        request.setCookies(guest.cookies.getCookieStore().getCookies().stream().map(c->new jakarta.servlet.http.Cookie(c.getName(),c.getValue())).toArray(jakarta.servlet.http.Cookie[]::new));
        security.doFilter(request,new org.springframework.mock.web.MockHttpServletResponse(),(r,p)->{
            request.getSession().removeAttribute("user");request.getSession().removeAttribute("authMethod");request.getSession().removeAttribute("guestDevice");
            assertTrue(GuestTrial.isGuest(request),"Authenticated request must keep the guest quota boundary even if another request changes the session");assertEquals(uid,Security.user(request));
        });
    }
    @Test void latePartialOutputNeverLeavesRefundedQuota()throws Exception {guest.enter();UUID id=UUID.randomUUID();guest.ask(id,"definite-failure");UUID server=db.queryForObject("select id from model_requests where client_request_id=?",UUID.class,id);trial.output(server);assertEquals(1,guest.session().path("trial").path("used").asInt());}
    @Test void guestCannotApproveWechatPhoneEvenWithSessionMarker()throws Exception {guest.enter();var request=new org.springframework.mock.web.MockHttpServletRequest();request.getSession().setAttribute("user",UUID.fromString(guest.session().path("userId").asText()));request.getSession().setAttribute("authMethod","guest");request.getSession().setAttribute("guestDevice","any");request.getSession().setAttribute("qrApproval",UUID.randomUUID().toString());assertEquals(401,assertThrows(ApiError.class,()->auth.decide(request,true)).status);}
    @Test void guestUpgradeToWechatPreservesBothIdentitiesAndQuota()throws Exception {
        guest.enter();String original=guest.session().path("userId").asText();guest.ask(UUID.randomUUID(),"one");
        var start=json.readTree(guest.call("POST","/api/auth/wechat/start",Map.of()).body()).path("authorizeUrl").asText();String state=start.split("state=")[1].split("#")[0];
        assertEquals(303,guest.call("GET","/api/auth/wechat/callback?state="+state+"&code=guest-upgrade",null).statusCode());var wx=guest.session();assertEquals("mobile_oauth",wx.path("authMethod").asText());assertNotEquals(original,wx.path("userId").asText());assertFalse(wx.path("admin").asBoolean());
        assertEquals(409,guest.call("POST","/api/auth/guest",Map.of()).statusCode());guest.call("POST","/api/logout",Map.of());guest.enter();assertEquals(original,guest.session().path("userId").asText());assertEquals(9,guest.session().path("trial").path("remaining").asInt());
    }
    @Test void dailyBudgetIncludesRefundedRequests()throws Exception {int previous=db.queryForObject("select count(*) from guest_trial_requests where created_at>=?",Integer.class,LocalDate.now(ZoneOffset.UTC).atStartOfDay().atOffset(ZoneOffset.UTC));configure(true,10,10000,previous+1,List.of(aid));guest.enter();assertEquals(200,guest.ask(UUID.randomUUID(),"definite-failure").statusCode());var rejected=guest.ask(UUID.randomUUID(),"second");assertEquals(429,rejected.statusCode());assertTrue(rejected.body().contains("TRIAL_DAILY_LIMIT"));assertEquals(10,guest.session().path("trial").path("remaining").asInt());}
    @Test void cookieSecretIsHashedAndRevocationWorks()throws Exception {guest.enter();var cookie=guest.cookies.getCookieStore().getCookies().stream().filter(c->c.getName().equals("WB_GUEST")).findFirst().orElseThrow();assertTrue(cookie.isHttpOnly());UUID uid=UUID.fromString(guest.session().path("userId").asText());assertEquals(Store.digest(cookie.getValue()),db.queryForObject("select token_hash from guest_identities where user_id=?",String.class,uid));db.update("update users set status='disabled' where id=?",uid);assertFalse(guest.session().path("authenticated").asBoolean());assertEquals(401,guest.ask(UUID.randomUUID(),"blocked").statusCode());assertEquals(401,guest.call("POST","/api/auth/guest",Map.of()).statusCode());}
    @Test void invalidLimitsAreRejectedWithoutChangingConfig()throws Exception {for(int limit:List.of(0,-1,1001)){var current=json.readTree(admin.call("GET","/api/admin/guest-trial",null).body());assertEquals(400,admin.call("PUT","/api/admin/guest-trial",Map.of("enabled",true,"limit",limit,"perMinute",6,"dailyLimit",1000,"allowedAgentIds",List.of(aid),"revision",current.path("revision").asLong())).statusCode());}assertEquals(10,json.readTree(admin.call("GET","/api/admin/guest-trial",null).body()).path("limit").asInt());}
}
