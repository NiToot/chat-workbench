package org.example.workbench;

import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Import;
import java.net.*;
import java.net.http.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={"spring.profiles.active=local","spring.datasource.url=jdbc:h2:mem:acceptance;MODE=PostgreSQL;DB_CLOSE_DELAY=-1","app.origin=http://127.0.0.1:5173","app.max-user-per-minute=1000","app.max-ip-per-minute=1000","app.max-login-per-minute=1000","app.max-auth-per-minute=10000","app.ai-timeout-seconds=1","app.stream-heartbeat-seconds=1","app.max-concurrent=2","app.max-daily-requests=1000","app.max-user-daily-requests=1000"})
@Import({AcceptanceTest.Faults.class,TestWechatConfiguration.class})
class AcceptanceTest {
    @TestConfiguration static class Faults {
        static final java.util.concurrent.atomic.AtomicInteger waiting=new java.util.concurrent.atomic.AtomicInteger();
        @Bean @Primary ModelGateway faultGateway(Settings settings,ObjectMapper json){return new ModelGateway(settings,json){@Override Result generate(Map<String,Object> v,ChatController.Question q,Delta d)throws Exception {
            if(q.question().equals("test-reasoning-wait")){((Runnable)v.get("_connected")).run();Thread.sleep(2200);d.accept("ready");return new Result(null,null,null,null);}
            if(q.question().equals("test-upstream-read-error"))throw new java.io.IOException("DO_NOT_LOG_SECRET_OR_PROMPT");
            if(q.question().equals("test-timeout-only")) {
                waiting.incrementAndGet();
                try { Thread.sleep(20000); } finally { waiting.decrementAndGet(); }
            }
            if(q.question().equals("test-active-stream")){for(int i=0;i<6;i++){d.accept("part ");Thread.sleep(250);}return new Result(null,null,null,null);}
            if(q.question().equals("test-failure-only"))throw new Failure("UPSTREAM_FAILED","failed");
            d.accept("Test transport fixture");return new Result(null,null,null,null);
        }};}
    }
    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired ModelGateway gateway;
    @Autowired Store store;
    @Autowired StatisticsController statistics;
    static final String ACCESS="test-access-not-production", ADMIN="test-admin-not-production";
    static final BCryptPasswordEncoder encoder=new BCryptPasswordEncoder(4);
    static final java.util.concurrent.atomic.AtomicInteger daily=new java.util.concurrent.atomic.AtomicInteger(1000),userDaily=new java.util.concurrent.atomic.AtomicInteger(1000);
    static final java.util.concurrent.atomic.AtomicBoolean enabled=new java.util.concurrent.atomic.AtomicBoolean(true);
    @DynamicPropertySource static void secrets(DynamicPropertyRegistry r){r.add("app.ai-mode",()->"responses");r.add("app.ai-model",()->"test-model");r.add("app.ai-endpoint",()->"https://fixture.invalid/v1/responses");r.add("app.ai-key",()->"sk-test-fixture");r.add("app.access-hash",()->encoder.encode(ACCESS));r.add("app.admin-hash",()->encoder.encode(ADMIN));r.add("app.max-daily-requests",daily::get);r.add("app.max-user-daily-requests",userDaily::get);r.add("app.chat-enabled",enabled::get);}
    @AfterEach void resetLimits(){daily.set(1000);userDaily.set(1000);enabled.set(true);}
    @Test void timeoutReleasesWorkersAndConcurrentSlots() throws Exception {
        var clients=java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var first=clients.submit(()->call("POST","/api/chat/stream",question(UUID.randomUUID(),"test-timeout-only"),true));
            var second=clients.submit(()->call("POST","/api/chat/stream",question(UUID.randomUUID(),"test-timeout-only"),true));
            long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(3);
            while(Faults.waiting.get()<2 && System.nanoTime()<deadline) Thread.sleep(5);
            assertEquals(2,Faults.waiting.get(),"Both concurrent requests must enter the upstream");
            assertEquals(429,call("POST","/api/chat/stream",question(UUID.randomUUID(),"over capacity"),true).statusCode());
            assertTrue(first.get(5,java.util.concurrent.TimeUnit.SECONDS).body().contains("UPSTREAM_TIMEOUT"));
            assertTrue(second.get(5,java.util.concurrent.TimeUnit.SECONDS).body().contains("UPSTREAM_TIMEOUT"));
            deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(2);
            while(Faults.waiting.get()!=0 && System.nanoTime()<deadline) Thread.sleep(5);
            assertEquals(0,Faults.waiting.get(),"Timed-out upstream tasks must actually exit");
            var next=call("POST","/api/chat/stream",question(UUID.randomUUID(),"after timeout"),true);
            assertEquals(200,next.statusCode());assertTrue(next.body().contains("event:completed"));
        } finally { clients.shutdownNow(); }
    }
    HttpClient client; String csrf; JsonNode agent;
    @BeforeEach void start() throws Exception {
        client=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();
        // The first servlet request loads classes on Windows; this is setup, not a response-time assertion.
        csrf=body(call("GET","/api/session",null,false,java.time.Duration.ofSeconds(30))).get("csrfToken").asText();
        String authorize=body(call("POST","/api/auth/wechat/start",Map.of(),true)).path("authorizeUrl").asText();
        String state=authorize.split("state=")[1].split("#")[0];
        assertEquals(303,call("GET","/api/auth/wechat/callback?state="+state+"&code="+UUID.randomUUID(),null,false).statusCode());
        csrf=body(call("GET","/api/session",null,false)).get("csrfToken").asText();
        agent=body(call("GET","/api/agents",null,false)).get(0);
    }
    HttpResponse<String> call(String method,String path,Object data,boolean token) throws Exception {
        return call(method,path,data,token,java.time.Duration.ofSeconds(5));
    }
    HttpResponse<String> call(String method,String path,Object data,boolean token,java.time.Duration timeout) throws Exception {
        var b=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).timeout(timeout).header("Origin","http://127.0.0.1:5173");
        if(token)b.header("X-CSRF-Token",csrf);
        if(data==null)b.method(method,HttpRequest.BodyPublishers.noBody());
        else b.header("Content-Type","application/json").method(method,HttpRequest.BodyPublishers.ofString(json.writeValueAsString(data)));
        return client.send(b.build(),HttpResponse.BodyHandlers.ofString());
    }
    JsonNode body(HttpResponse<String> r)throws Exception{return json.readTree(r.body());}
    Map<String,Object> question(UUID id,String text){return new LinkedHashMap<>(Map.of("clientRequestId",id.toString(),"agentId",agent.get("id").asText(),"agentVersionId",agent.get("currentVersionId").asText(),"question",text,"context",List.of()));}
    void admin()throws Exception{assertEquals(200,call("POST","/api/admin/login",Map.of("password",ADMIN),true).statusCode());csrf=body(call("GET","/api/session",null,false)).get("csrfToken").asText();}
    @Test void fourAgentsAndNoPromptDisclosure(){assertNotNull(agent.get("currentVersionId"));assertNull(agent.get("prompt"));assertEquals(4,db.queryForObject("select count(*) from agents",Integer.class));}
    @Test void waitingForModelKeepsBrowserStreamAlive()throws Exception {
        var response=call("POST","/api/chat/stream",question(UUID.randomUUID(),"test-reasoning-wait"),true);
        assertTrue(response.body().contains(":keepalive"),"The browser stream must stay active while the model is thinking");
        assertTrue(response.body().contains("event:completed"));
    }
    @Test void upstreamReadFailureIsNotMislabelledAsBrowserDisconnect()throws Exception {
        var response=call("POST","/api/chat/stream",question(UUID.randomUUID(),"test-upstream-read-error"),true);
        assertTrue(response.body().contains("UPSTREAM_INTERRUPTED"));
        assertFalse(response.body().contains("DO_NOT_LOG_SECRET_OR_PROMPT"));
    }
    @Test void csrfAndAdminAreRequired()throws Exception{assertEquals(403,call("POST","/api/chat/stream",question(UUID.randomUUID(),"test"),false).statusCode());assertEquals(403,call("GET","/api/admin/agents",null,false).statusCode());}
    @Test void streamAndDeduplicationAndNoStoredBody()throws Exception{
        UUID id=UUID.randomUUID();String marker="private-marker-"+UUID.randomUUID();
        var first=call("POST","/api/chat/stream",question(id,marker),true);
        assertEquals(200,first.statusCode());assertTrue(first.body().contains("event:delta"));assertTrue(first.body().contains("event:completed"));
        assertEquals(409,call("POST","/api/chat/stream",question(id,"different text"),true).statusCode());
        assertEquals(1,db.queryForObject("select count(*) from model_requests where client_request_id=?",Integer.class,id));
        for(var table:List.of("users","model_requests","organization_memberships")){
            for(var row:db.queryForList("select * from "+table)) assertFalse(row.values().toString().contains(marker));
        }
        var meta=db.queryForMap("select * from model_requests where client_request_id=?",id);
        assertEquals("succeeded",meta.get("STATUS"));assertNull(meta.get("INPUT_TOKENS"));
    }
    @Test void rejectsUnknownFieldsRolesAndSize()throws Exception{
        var q=question(UUID.randomUUID(),"test");q.put("model","evil");assertEquals(400,call("POST","/api/chat/stream",q,true).statusCode());
        q=question(UUID.randomUUID(),"test");q.put("context",List.of(Map.of("role","system","content","override")));assertEquals(400,call("POST","/api/chat/stream",q,true).statusCode());
        assertEquals(400,call("POST","/api/chat/stream",question(UUID.randomUUID(),"x".repeat(4001)),true).statusCode());
    }
    @Test void requestMetadataIsOwned()throws Exception{
        UUID id=UUID.randomUUID();call("POST","/api/chat/stream",question(id,"ownership"),true);
        UUID serverId=db.queryForObject("select id from model_requests where client_request_id=?",UUID.class,id);
        assertEquals(200,call("GET","/api/model-requests/"+serverId,null,false).statusCode());
        call("POST","/api/logout",Map.of(),true);start();
        assertEquals(404,call("GET","/api/model-requests/"+serverId,null,false).statusCode());
    }
    @Test void versionFreezeAndDisabledStopsNewGeneration()throws Exception{
        admin();String aid=agent.get("id").asText();String old=agent.get("currentVersionId").asText();
        var config=Map.of("name","Version test","description","Test configuration","prompt","Only test prompt","model","test-model","enabled",true);
        assertEquals(200,call("POST","/api/admin/agents/"+aid+"/versions",config,true).statusCode());
        assertTrue(body(call("GET","/api/agents/"+aid+"/versions/"+old,null,false)).get("available").asBoolean());
        assertEquals(200,call("PATCH","/api/admin/agents/"+aid+"/status",Map.of("enabled",false),true).statusCode());
        assertEquals(409,call("POST","/api/chat/stream",question(UUID.randomUUID(),"disabled"),true).statusCode());
        call("PATCH","/api/admin/agents/"+aid+"/status",Map.of("enabled",true),true);
    }
    @Test void membershipAndMetadataSchema()throws Exception{
        Integer users=db.queryForObject("select count(*) from users u where not exists(select 1 from organization_memberships m where m.user_id=u.id)",Integer.class);assertEquals(0,users);
        var columns=db.queryForList("select column_name from information_schema.columns where table_name='MODEL_REQUESTS'",String.class);
        for(String forbidden:List.of("QUESTION","CONTENT","PROMPT","SUMMARY","TITLE","PAYLOAD","ERROR_MESSAGE"))assertFalse(columns.contains(forbidden));
        assertEquals(8,db.queryForObject("select count(*) from information_schema.tables where table_schema='PUBLIC' and table_name in ('ORGANIZATIONS','ORGANIZATION_MEMBERSHIPS','ROLES','PERMISSIONS','MEMBER_ROLES','ROLE_PERMISSIONS','AGENT_ACCESS_RULES','DATA_SCOPE_GRANTS')",Integer.class));
    }
    @Test void adminStatsOnlyMetadata()throws Exception{admin();assertEquals(200,call("GET","/api/admin/model-stats",null,false).statusCode());var r=call("GET","/api/admin/model-requests",null,false);assertEquals(200,r.statusCode());assertFalse(r.body().contains("Only test prompt"));assertEquals(400,call("POST","/api/admin/agents",Map.of("name","bad","description","","prompt","x","model","arbitrary-model","enabled",true),true).statusCode());}
    @Test void securityHeadersAndNoServerHistory()throws Exception{var r=call("GET","/api/agents",null,false);assertTrue(r.headers().firstValue("Content-Security-Policy").isPresent());assertEquals("no-store",r.headers().firstValue("Cache-Control").orElse(""));assertEquals(404,call("GET","/api/conversations",null,false).statusCode());}
    @Test void timeoutReturnsUnknownPromptlyWithoutRetry()throws Exception{UUID id=UUID.randomUUID();long started=System.nanoTime();var r=call("POST","/api/chat/stream",question(id,"test-timeout-only"),true);assertTrue(r.body().contains("UPSTREAM_TIMEOUT"));assertTrue(java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started)<4000);assertEquals("unknown",db.queryForObject("select status from model_requests where client_request_id=?",String.class,id));assertEquals(1,db.queryForObject("select count(*) from model_requests where client_request_id=?",Integer.class,id));}
    @Test void failureIsWhitelisted()throws Exception{UUID id=UUID.randomUUID();var r=call("POST","/api/chat/stream",question(id,"test-failure-only"),true);assertTrue(r.body().contains("UPSTREAM_FAILED"));assertEquals("failed",db.queryForObject("select status from model_requests where client_request_id=?",String.class,id));}
    @Test void nullRoleIsBadInput()throws Exception{var q=question(UUID.randomUUID(),"test");var c=new HashMap<String,Object>();c.put("role",null);c.put("content","test");q.put("context",List.of(c));assertEquals(400,call("POST","/api/chat/stream",q,true).statusCode());}
    @Test void wechatIdentitySurvivesSessionCookieLoss()throws Exception{String user=body(call("GET","/api/session",null,false)).get("userId").asText();CookieManager cm=(CookieManager)client.cookieHandler().orElseThrow();for(var c:new ArrayList<>(cm.getCookieStore().getCookies()))if(c.getName().equals("JSESSIONID"))cm.getCookieStore().remove(null,c);var next=body(call("GET","/api/session",null,false));assertTrue(next.get("authenticated").asBoolean());assertEquals(user,next.get("userId").asText());assertFalse(next.get("admin").asBoolean());}
    @Test void dispatchCapsAndKillSwitchPreventCalls()throws Exception{int before=db.queryForObject("select count(*) from model_requests",Integer.class);enabled.set(false);assertEquals(503,call("POST","/api/chat/stream",question(UUID.randomUUID(),"disabled"),true).statusCode());assertEquals(before,db.queryForObject("select count(*) from model_requests",Integer.class));enabled.set(true);daily.set(before+1);assertEquals(200,call("POST","/api/chat/stream",question(UUID.randomUUID(),"allowed"),true).statusCode());assertEquals(429,call("POST","/api/chat/stream",question(UUID.randomUUID(),"blocked"),true).statusCode());assertEquals(before+1,db.queryForObject("select count(*) from model_requests",Integer.class));}
    @Test void userDailyCapPreventsSecondDispatch()throws Exception{userDaily.set(1);assertEquals(200,call("POST","/api/chat/stream",question(UUID.randomUUID(),"allowed"),true).statusCode());assertEquals(429,call("POST","/api/chat/stream",question(UUID.randomUUID(),"blocked"),true).statusCode());}
    @Test void originAndRememberCredentialProtection()throws Exception{var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/logout")).header("Origin","https://untrusted.example").header("Content-Type","application/json").header("X-CSRF-Token",csrf).POST(HttpRequest.BodyPublishers.ofString("{}")).build();assertEquals(403,client.send(request,HttpResponse.BodyHandlers.ofString()).statusCode());String user=body(call("GET","/api/session",null,false)).get("userId").asText();String token=((CookieManager)client.cookieHandler().orElseThrow()).getCookieStore().getCookies().stream().filter(c->c.getName().equals("WB_WX")).findFirst().orElseThrow().getValue();String hash=db.queryForObject("select token_hash from wechat_device_sessions where user_id=?",String.class,UUID.fromString(user));assertTrue(hash!=null&&!hash.equals(token)&&hash.equals(Store.digest(token)));call("POST","/api/logout",Map.of(),true);assertEquals(0,db.queryForObject("select count(*) from wechat_device_sessions where user_id=?",Integer.class,UUID.fromString(user)));}
    @Test void crossOrganizationAndVersionForeignKeysAreReal()throws Exception{UUID other=UUID.randomUUID(),role=UUID.randomUUID();db.update("insert into organizations(id,name,type,status,auth_mode) values(?,'other','enterprise','active','enforced')",other);db.update("insert into roles(id,org_id,code,name,status) values(?,?,'test','test','active')",role,other);UUID user=UUID.fromString(body(call("GET","/api/session",null,false)).get("userId").asText());UUID membership=db.queryForObject("select id from organization_memberships where user_id=? and org_id=?",UUID.class,user,Store.ORG);assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->db.update("insert into member_roles(id,org_id,membership_id,role_id) values(?,?,?,?)",UUID.randomUUID(),Store.ORG,membership,role));UUID wrongVersion=db.queryForObject("select id from agent_versions where agent_id<>? limit 1",UUID.class,UUID.fromString(agent.get("id").asText()));var q=question(UUID.randomUUID(),"wrong version");q.put("agentVersionId",wrongVersion.toString());assertEquals(404,call("POST","/api/chat/stream",q,true).statusCode());}
    @Test void simultaneousDuplicateIsDispatchedOnce()throws Exception{UUID id=UUID.randomUUID();var q=question(id,"same submit");var pool=java.util.concurrent.Executors.newFixedThreadPool(2);try{var first=pool.submit(()->call("POST","/api/chat/stream",q,true));var second=pool.submit(()->call("POST","/api/chat/stream",q,true));List<Integer> codes=new ArrayList<>(List.of(first.get().statusCode(),second.get().statusCode()));Collections.sort(codes);assertEquals(List.of(200,409),codes);assertEquals(1,db.queryForObject("select count(*) from model_requests where client_request_id=?",Integer.class,id));}finally{pool.shutdownNow();}}
    @Test void outboundModelAndPromptComeFromFrozenVersion()throws Exception{var v=Map.<String,Object>of("prompt","authoritative-test","modelConfig",json.writeValueAsString(Map.of("model","frozen-test-model")));var q=new ChatController.Question(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),"test",List.of(new ChatController.Context("user","previous question"),new ChatController.Context("assistant","previous answer")),null);var payload=gateway.payload(v,q);assertEquals("frozen-test-model",payload.get("model"));assertEquals("authoritative-test",payload.get("instructions"));assertEquals(false,payload.get("store"));assertEquals(3,((List<?>)payload.get("input")).size());assertFalse(payload.containsKey("Authorization"));}
    @Test void missingUsageIsVisibleInAggregates()throws Exception{UUID id=UUID.randomUUID();call("POST","/api/chat/stream",question(id,"known usage"),true);db.update("update model_requests set input_tokens=17,output_tokens=3 where client_request_id=?",id);call("POST","/api/chat/stream",question(UUID.randomUUID(),"missing usage"),true);admin();var stats=body(call("GET","/api/admin/model-stats",null,false));assertTrue(stats.get("inputTokens").asLong()>=17);assertTrue(stats.get("inputUsageMissingCount").asLong()>=1);assertTrue(stats.get("outputUsageMissingCount").asLong()>=1);}
    @Test void restartMarksUnfinishedUnknownWithoutResend()throws Exception{UUID id=UUID.randomUUID();call("POST","/api/chat/stream",question(id,"restart metadata"),true);db.update("update model_requests set status='dispatched',finished_at=null where client_request_id=?",id);store.seed();assertEquals("unknown",db.queryForObject("select status from model_requests where client_request_id=?",String.class,id));assertEquals("SERVER_RESTARTED",db.queryForObject("select error_code from model_requests where client_request_id=?",String.class,id));assertEquals(1,db.queryForObject("select count(*) from model_requests where client_request_id=?",Integer.class,id));}
    @Test void nullablePermissionSubjectsCannotBypassUniqueness()throws Exception{UUID aid=UUID.fromString(agent.get("id").asText());db.update("insert into agent_access_rules(id,org_id,agent_id,subject_kind,effect) values(?,?,?,'all_members','allow')",UUID.randomUUID(),Store.ORG,aid);assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->db.update("insert into agent_access_rules(id,org_id,agent_id,subject_kind,effect) values(?,?,?,'all_members','deny')",UUID.randomUUID(),Store.ORG,aid));}
    @Test void metadataStatisticsHaveUtcDayAgentAndModelDimensions()throws Exception{UUID id=UUID.randomUUID();call("POST","/api/chat/stream",question(id,"dimension test"),true);admin();var request=new org.springframework.mock.web.MockHttpServletRequest();request.getSession().setAttribute("adminUntil",java.time.Instant.now().getEpochSecond()+1800);assertTrue(statistics.stats(request).containsKey("byDay"));var stats=body(call("GET","/api/admin/model-stats",null,false));assertTrue(stats.has("breakdownSince"));assertTrue(stats.get("byDay").isArray()&&stats.get("byDay").size()>0);assertTrue(stats.get("byAgent").isArray()&&stats.get("byAgent").size()>0);assertTrue(stats.get("byModel").isArray()&&stats.get("byModel").size()>0);assertEquals(java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString(),stats.get("byDay").get(0).get("date").asText());}
    @Test void activeStreamCanOutliveConnectionBudget()throws Exception{
        var response=call("POST","/api/chat/stream",question(UUID.randomUUID(),"test-active-stream"),true);
        assertTrue(response.body().contains("event:completed"),response.body());assertFalse(response.body().contains("UPSTREAM_TIMEOUT"));
    }
}
