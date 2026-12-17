package org.example.workbench;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={"spring.profiles.active=local","spring.datasource.url=jdbc:h2:mem:provider;MODE=PostgreSQL;DB_CLOSE_DELAY=-1","app.origin=http://127.0.0.1:5173","app.max-user-per-minute=1000","app.max-ip-per-minute=1000","app.max-login-per-minute=1000","app.ai-timeout-seconds=1","app.stream-heartbeat-seconds=1","app.max-concurrent=2","app.provider-key-file=target/provider-test.key"})
class ProviderConfigurationTest extends AcceptanceTest {
    @org.springframework.beans.factory.annotation.Autowired ProviderConfiguration provider;
    @org.springframework.beans.factory.annotation.Autowired Settings settings;
    @Test void cancellingStalledHttpStreamTerminatesWorker() throws Exception {
        var server=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
        var release=new java.util.concurrent.CountDownLatch(1);
        var received=new java.util.concurrent.CountDownLatch(1);
        server.createContext("/responses",exchange->{
            try {
                exchange.getRequestBody().readAllBytes();
                exchange.getResponseHeaders().set("Content-Type","text/event-stream");
                exchange.sendResponseHeaders(200,0);
                exchange.getResponseBody().write("data: {\"type\":\"response.output_text.delta\",\"delta\":\"partial\"}\n\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                exchange.getResponseBody().flush();
                release.await(10,java.util.concurrent.TimeUnit.SECONDS);
            } catch(InterruptedException e) { Thread.currentThread().interrupt(); }
            finally { exchange.close(); }
        });
        server.start();
        var worker=ModelWorkers.single("cancel-test");
        try {
            var version=new java.util.HashMap<String,Object>(Map.of("_provider",new ProviderConfiguration.Snapshot("responses","http://127.0.0.1:"+server.getAddress().getPort(),"test-model","sk-test",1),"prompt","test","modelConfig","{\"model\":\"test-model\"}"));
            var task=ModelWorkers.submit(worker,new ModelGateway(settings,json),version,new ChatController.Question(java.util.UUID.randomUUID(),null,null,"test",java.util.List.of(),null),text->received.countDown());
            assertTrue(received.await(5,java.util.concurrent.TimeUnit.SECONDS),"Must reach a real HTTP response-body read");
            long cancelledAt=System.nanoTime();
            task.cancel(true);worker.shutdownNow();
            assertTrue(worker.awaitTermination(2,java.util.concurrent.TimeUnit.SECONDS),"Cancellation must stop the blocking HTTP reader before the server closes");
            assertTrue(System.nanoTime()-cancelledAt<java.util.concurrent.TimeUnit.SECONDS.toNanos(3),"Closing the response body must not block cancellation until the server timeout");
        } finally { release.countDown();worker.shutdownNow();server.stop(0); }
    }
    @Test void seedUpgradesOnlyExactOriginalPromptsAndPreservesCustomRules() {
        for(var preset:AgentPresets.all()) for(boolean customized:new boolean[]{false,true}) {
            store.tx.execute(status->{
                status.setRollbackOnly();
                var aid=java.util.UUID.randomUUID();var vid=java.util.UUID.randomUUID();
                String prompt=Store.LEGACY_PROMPTS.get(preset.name())+(customized?"\n公司制度：出库必须双人复核。":"");
                db.update("insert into agents(id,owner_org_id,created_by,name,description,visibility,status) values(?,?,?,?,?,'demo_all','enabled')",aid,Store.ORG,Store.MAINTAINER,preset.name(),preset.description());
                db.update("insert into agent_versions(id,agent_id,owner_org_id,version,name,description,enabled_snapshot,prompt,model_config,created_by) values(?,?,?,1,?,?,true,?,?,?)",vid,aid,Store.ORG,preset.name(),preset.description(),prompt,store.config("test-model"),Store.MAINTAINER);
                db.update("update agents set current_version_id=? where id=?",vid,aid);
                store.seed();
                var updated=db.queryForMap("select a.current_version_id,a.source_url,v.prompt from agents a join agent_versions v on a.current_version_id=v.id where a.id=?",aid);
                if(customized) {
                    assertEquals(vid,updated.get("current_version_id"));assertEquals(prompt,updated.get("prompt"));assertNull(updated.get("source_url"));
                } else {
                    assertNotEquals(vid,updated.get("current_version_id"));assertEquals(preset.prompt(),updated.get("prompt"));assertEquals(preset.sourceUrl(),updated.get("source_url"));
                    store.seed();assertEquals(updated.get("current_version_id"),db.queryForObject("select current_version_id from agents where id=?",java.util.UUID.class,aid));
                }
                return null;
            });
        }
    }
    @Test void administratorCanSaveProviderWithoutDisclosingSecret() throws Exception {
        assertEquals(403,call("GET","/api/admin/provider",null,false).statusCode());
        admin();
        var current=body(call("GET","/api/admin/provider",null,false));
        var config=Map.of("mode","responses","endpoint","https://example.com/v1/responses","model","test-model","apiKey","sk-synthetic-test-secret","revision",current.path("revision").asLong());
        assertEquals(403,call("PUT","/api/admin/provider",config,false).statusCode());
        var saved=call("PUT","/api/admin/provider",config,true);
        assertEquals(200,saved.statusCode(),saved.body());
        assertFalse(saved.body().contains("sk-synthetic"));
        assertTrue(body(saved).path("keyConfigured").asBoolean());
        assertEquals(409,call("PUT","/api/admin/provider",config,true).statusCode());
        var session=body(call("GET","/api/session",null,false));
        assertEquals("responses",session.path("providerMode").asText());
        assertEquals("test-model",session.path("models").get(0).asText());
        for(var a:body(call("GET","/api/agents",null,false))) assertEquals("test-model",a.path("model").asText());
        String encrypted=db.queryForObject("select encrypted_key from ai_provider_config where id=1",String.class);
        assertFalse(encrypted.contains("sk-synthetic"));
        var retained=call("PUT","/api/admin/provider",Map.of("mode","responses","endpoint","https://example.com/v1/responses","model","test-model","apiKey","","revision",body(saved).path("revision").asLong()),true);
        assertEquals(200,retained.statusCode());
        assertEquals(encrypted,db.queryForObject("select encrypted_key from ai_provider_config where id=1",String.class));
        var recovered=new ProviderConfiguration(db,provider.env).current();
        assertEquals("sk-synthetic-test-secret",recovered.key);
        assertEquals("test-model",recovered.model);
        assertEquals("https://example.com/v1/responses",recovered.endpoint);
        assertEquals(400,call("PUT","/api/admin/provider",Map.of("mode","responses","endpoint","http://example.com/v1/responses","model","test-model","apiKey","","revision",body(retained).path("revision").asLong()),true).statusCode());
        // Restore the baseline for the inherited acceptance scenarios.
        assertEquals(200,call("PUT","/api/admin/provider",Map.of("mode","responses","endpoint","https://fixture.invalid/v1/responses","model","test-model","apiKey","","revision",body(retained).path("revision").asLong()),true).statusCode());
    }
    @Test void gatewayUsesCapturedConfigurationAndStreamsOverHttp() throws Exception {
        var upstream=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
        var authorization=new java.util.concurrent.atomic.AtomicReference<String>();
        var payload=new java.util.concurrent.atomic.AtomicReference<String>();
        upstream.createContext("/responses",exchange->{
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            payload.set(new String(exchange.getRequestBody().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
            byte[] wire=("data: {\"type\":\"response.output_text.delta\",\"delta\":\"wire response\"}\n\n"+
                "data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\"}}\n\n").getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type","text/event-stream");
            exchange.sendResponseHeaders(200,wire.length);exchange.getResponseBody().write(wire);exchange.close();
        });
        upstream.start();
        try {
            // Only the isolated transport fixture uses HTTP. The admin API requires HTTPS.
            var snapshot=new ProviderConfiguration.Snapshot("responses","http://127.0.0.1:"+upstream.getAddress().getPort(),"wire-model","sk-wire-test",10);
            var version=new java.util.HashMap<String,Object>();
            version.put("_provider",snapshot);version.put("prompt","test prompt");version.put("modelConfig","{\"model\":\"wire-model\"}");
            StringBuilder result=new StringBuilder();
            new ModelGateway(settings,json).generate(version,new ChatController.Question(java.util.UUID.randomUUID(),null,null,"test input",java.util.List.of(),null),result::append);
            assertEquals("wire response",result.toString());
            assertEquals("Bearer sk-wire-test",authorization.get());
            assertEquals("wire-model",json.readTree(payload.get()).path("model").asText());
            assertFalse(payload.get().contains("sk-wire-test"));
            assertFalse(json.readTree(payload.get()).path("store").asBoolean());
        } finally { upstream.stop(0); }
    }
    @Test void agentEditWaitsForProviderTransactionAndRevalidatesModel() throws Exception {
        admin();
        var locked=new java.util.concurrent.CountDownLatch(1);
        var release=new java.util.concurrent.CountDownLatch(1);
        var original=db.queryForMap("select mode,model from ai_provider_config where id=1");
        var writer=java.util.concurrent.CompletableFuture.runAsync(()->store.transaction(()->{
            db.queryForObject("select revision from ai_provider_config where id=1 for update",Long.class);
            locked.countDown();
            try { assertTrue(release.await(5,java.util.concurrent.TimeUnit.SECONDS)); }
            catch(InterruptedException e) { throw new RuntimeException(e); }
            db.update("update ai_provider_config set mode='responses',model='changed-model' where id=1");
            return null;
        }));
        assertTrue(locked.await(5,java.util.concurrent.TimeUnit.SECONDS));
        var edit=java.util.concurrent.CompletableFuture.supplyAsync(()->{
            try { return call("POST","/api/admin/agents/"+agent.get("id").asText()+"/versions",Map.of("name","Concurrency test","description","","prompt","test","model","test-model","enabled",true),true).statusCode(); }
            catch(Exception e) { throw new RuntimeException(e); }
        });
        try {
            assertThrows(java.util.concurrent.TimeoutException.class,()->edit.get(200,java.util.concurrent.TimeUnit.MILLISECONDS));
            release.countDown();writer.get(5,java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(400,edit.get(5,java.util.concurrent.TimeUnit.SECONDS));
        } finally {
            release.countDown();writer.join();
            db.update("update ai_provider_config set mode=?,model=? where id=1",original.get("mode"),original.get("model"));
        }
    }
    @Test void backupsAreEncryptedRetainedByIdentityAndReordered() throws Exception {
        admin();
        long revision=body(call("GET","/api/admin/provider",null,false)).path("revision").asLong();
        var request=new java.util.HashMap<String,Object>(Map.of("mode","responses","endpoint","https://fixture.invalid/v1/responses","model","test-model","apiKey","sk-main","revision",revision));
        request.put("backups",java.util.List.of(Map.of("endpoint","https://backup1.invalid/v1/responses","apiKey","sk-backup-one"),Map.of("endpoint","https://backup2.invalid/v1/responses","apiKey","sk-backup-two")));
        var response=call("PUT","/api/admin/provider",request,true);
        assertEquals(200,response.statusCode(),response.body());assertFalse(response.body().contains("sk-backup"));
        var first=body(response);String one=first.path("backups").get(0).path("id").asText(),two=first.path("backups").get(1).path("id").asText();
        request.put("revision",first.path("revision").asLong());
        request.put("backups",java.util.List.of(Map.of("id",two,"endpoint","https://backup2.invalid/v1/responses","apiKey",""),Map.of("id",one,"endpoint","https://backup1.invalid/v1/responses","apiKey","")));
        var reordered=call("PUT","/api/admin/provider",request,true);assertEquals(200,reordered.statusCode());
        var recovered=new ProviderConfiguration(db,provider.env).current();
        assertEquals(two,recovered.backups.get(0).id);assertEquals("sk-backup-two",recovered.backups.get(0).key);
        assertEquals("sk-backup-one",recovered.backups.get(1).key);
        request.put("revision",body(reordered).path("revision").asLong());request.put("backups",java.util.List.of());
        assertEquals(200,call("PUT","/api/admin/provider",request,true).statusCode());assertEquals(0,provider.current().backups.size());
    }
    @Test void fallbackUsesSecondKeyButNeverMixesPartialResponses() throws Exception {
        var server=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
        var backupCalls=new java.util.concurrent.atomic.AtomicInteger();
        var status=new java.util.concurrent.atomic.AtomicInteger(503);
        server.createContext("/primary",exchange->{
            exchange.getRequestBody().readAllBytes();
            if(status.get()!=200) { exchange.sendResponseHeaders(status.get(),-1);exchange.close();return; }
            byte[] wire="data: {\"type\":\"response.output_text.delta\",\"delta\":\"partial\"}\n\n".getBytes();
            exchange.getResponseHeaders().set("Content-Type","text/event-stream");exchange.sendResponseHeaders(200,wire.length);exchange.getResponseBody().write(wire);exchange.close();
        });
        server.createContext("/backup",exchange->{
            backupCalls.incrementAndGet();assertEquals("Bearer sk-secondary",exchange.getRequestHeaders().getFirst("Authorization"));exchange.getRequestBody().readAllBytes();
            byte[] wire="data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\"}}\n\n".getBytes();
            exchange.getResponseHeaders().set("Content-Type","text/event-stream");exchange.sendResponseHeaders(200,wire.length);exchange.getResponseBody().write(wire);exchange.close();
        });
        server.start();
        try {
            String base="http://127.0.0.1:"+server.getAddress().getPort();
            var snapshot=new ProviderConfiguration.Snapshot("responses",base+"/primary","test-model","sk-primary",1,java.util.List.of(new ProviderConfiguration.Route("backup",base+"/backup","sk-secondary")));
            var version=new java.util.HashMap<String,Object>(Map.of("_provider",snapshot,"prompt","test","modelConfig","{\"model\":\"test-model\"}"));
            var selected=new java.util.ArrayList<String>();version.put("_routeObserver",(ModelGateway.RouteObserver)(route,attempts)->selected.add(route));
            var gateway=new ModelGateway(settings,json);var question=new ChatController.Question(java.util.UUID.randomUUID(),null,null,"test",java.util.List.of(),null);
            for(int code:new int[]{503,401,429}) { status.set(code);gateway.generate(version,question,text->{}); }
            assertEquals(3,backupCalls.get());assertEquals(java.util.List.of("primary","backup","primary","backup","primary","backup"),selected);
            status.set(200);StringBuilder partial=new StringBuilder();
            assertThrows(ModelGateway.Failure.class,()->gateway.generate(version,question,partial::append));
            assertEquals("partial",partial.toString());assertEquals(3,backupCalls.get());
            var empty=new java.util.HashMap<String,Object>(version);empty.put("_provider",new ProviderConfiguration.Snapshot("responses","","","",0));
            assertEquals("PROVIDER_CONFIGURATION_REQUIRED",assertThrows(ApiError.class,()->gateway.generate(empty,question,text->{})).code);
        } finally { server.stop(0); }
    }
    @Test void staleProviderTestCannotDispatchAndResultIsBoundToSavedRevision()throws Exception {
        admin();var config=body(call("GET","/api/admin/provider",null,false));long revision=config.path("revision").asLong();
        assertEquals(409,call("POST","/api/admin/provider/test?revision="+(revision+100),Map.of(),true).statusCode());
        var response=call("POST","/api/admin/provider/test?revision="+revision,Map.of(),true);
        assertEquals(200,response.statusCode(),response.body());assertFalse(body(response).path("testedAt").asText().isBlank());
        var tests=body(call("GET","/api/admin/provider",null,false)).path("tests");
        assertEquals(revision,tests.get(0).path("revision").asLong());assertTrue(tests.get(0).path("ok").asBoolean());
    }
}
