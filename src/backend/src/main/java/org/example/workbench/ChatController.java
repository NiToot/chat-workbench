package org.example.workbench;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

@RestController
class ChatController {
    private static final org.slf4j.Logger log=org.slf4j.LoggerFactory.getLogger(ChatController.class);
    record Context(String role,String content){}
    record Question(UUID clientRequestId,UUID agentId,UUID agentVersionId,String question,List<Context> context,UUID retryOfId){}
    final Store store;final Settings settings;final AgentController agents;final Security security;final ModelGateway gateway;final ObjectMapper json;
    final Semaphore slots;
    ChatController(Store store,Settings settings,AgentController agents,Security security,ModelGateway gateway,ObjectMapper json){this.store=store;this.settings=settings;this.agents=agents;this.security=security;this.gateway=gateway;this.json=json;slots=new Semaphore(settings.number("max-concurrent"));}
    void validate(Question q){
        ApiError.require(q.clientRequestId()!=null&&q.agentId()!=null&&q.agentVersionId()!=null&&q.question()!=null&&!q.question().isBlank()&&q.question().length()<=4000&&q.context()!=null&&q.context().size()<=20,400,"INVALID_INPUT");
        int total=0;for(Context c:q.context()){ApiError.require(c!=null&&c.role()!=null&&Set.of("user","assistant").contains(c.role())&&c.content()!=null&&c.content().length()<=8000,400,"INVALID_CONTEXT");total+=c.content().length();}ApiError.require(total<=32000,400,"CONTEXT_TOO_LARGE");
    }
    static final String META="id,client_request_id,org_id,user_id,agent_id,agent_version_id,provider,model,provider_request_id,retry_of_id,status,received_at,dispatched_at,finished_at,latency_ms,input_tokens,output_tokens,cached_tokens,error_code,provider_route,attempted_routes";
    @PostMapping(value="/api/chat/stream",produces=MediaType.TEXT_EVENT_STREAM_VALUE)
    ResponseEntity<StreamingResponseBody> chat(@RequestBody Question q,HttpServletRequest r){
        UUID user=Security.user(r);store.requireActive(user);validate(q);boolean guest=GuestTrial.isGuest(r);
        if(guest){ApiError.require(Boolean.TRUE.equals(security.trial.configRow(false).get("enabled")),403,"TRIAL_DISABLED");security.trial.requireAgent(q.agentId(),q.agentVersionId());}
        var duplicate=store.rows("select id,status from model_requests where user_id=? and client_request_id=?",user,q.clientRequestId());
        if(!duplicate.isEmpty())throw new ApiError(409,"DUPLICATE_REQUEST",Map.of("requestId",duplicate.get(0).get("id"),"status",duplicate.get(0).get("status")));
        ApiError.require(settings.flag("chat-enabled"),503,"CHAT_DISABLED");
        ApiError.require(security.rate("user:"+user,settings.number("max-user-per-minute")),429,"RATE_LIMITED");
        ApiError.require(settings.provider.current().configured(),503,"PROVIDER_CONFIGURATION_REQUIRED");
        Map<String,Object> version=agents.version(q.agentId(),q.agentVersionId());ApiError.require(Boolean.TRUE.equals(version.get("available")),409,"AGENT_UNAVAILABLE");
        var provider=settings.provider.current();
        ApiError.require(provider.model.equals(store.model(version)),409,"AGENT_UNAVAILABLE");
        version.put("_provider",provider);
        if(guest)version.put("_guest",true);
        ApiError.require(slots.tryAcquire(),429,"CONCURRENT_LIMIT");
        UUID requestId=UUID.randomUUID();
        try{store.transaction(()->{
            var org=store.one("select auth_mode,status from organizations where id=? for update",Store.ORG);ApiError.require("demo_open".equals(org.get("authMode"))&&"active".equals(org.get("status")),403,"SPACE_UNAVAILABLE");
            var existing=store.rows("select id from model_requests where user_id=? and client_request_id=?",user,q.clientRequestId());ApiError.require(existing.isEmpty(),409,"DUPLICATE_REQUEST");
            OffsetDateTime today=LocalDate.now(ZoneOffset.UTC).atStartOfDay().atOffset(ZoneOffset.UTC);
            ApiError.require(store.db.queryForObject("select count(*) from model_requests where org_id=? and received_at>=? and status<>'rejected'",Integer.class,Store.ORG,today)<settings.number("max-daily-requests"),429,"DAILY_LIMIT");
            ApiError.require(store.db.queryForObject("select count(*) from model_requests where user_id=? and received_at>=? and status<>'rejected'",Integer.class,user,today)<settings.number("max-user-daily-requests"),429,"USER_DAILY_LIMIT");
            if(q.retryOfId()!=null)store.one("select id from model_requests where id=? and user_id=? and org_id=?",q.retryOfId(),user,Store.ORG);
            store.db.update("insert into model_requests(id,client_request_id,org_id,user_id,agent_id,agent_version_id,provider,model,retry_of_id,status) values(?,?,?,?,?,?,?,?,?,'accepted')",requestId,q.clientRequestId(),Store.ORG,user,q.agentId(),q.agentVersionId(),provider.mode,store.model(version),q.retryOfId());
            if(guest)security.trial.reserve(user,requestId,q.agentId(),q.agentVersionId());return null;
        });}catch(RuntimeException e){slots.release();throw e;}
        version.put("_routeObserver",(ModelGateway.RouteObserver)(route,attempts)->store.db.update("update model_requests set provider_route=?,attempted_routes=? where id=?",route,attempts,requestId));
        StreamingResponseBody stream=out->{long start=System.nanoTime();boolean dispatched=false;Future<ModelGateway.Result> task=null;
            var firstResponse=new java.util.concurrent.atomic.AtomicLong(-1);
            var firstText=new java.util.concurrent.atomic.AtomicLong(-1);
            var upstreamStatus=new java.util.concurrent.atomic.AtomicInteger();
            version.put("_httpStatus",(java.util.function.IntConsumer)upstreamStatus::set);
            try{
                event(out,"accepted",Map.of("requestId",requestId));
                store.db.update("update model_requests set status='dispatched',dispatched_at=CURRENT_TIMESTAMP,updated_at=CURRENT_TIMESTAMP where id=?",requestId);dispatched=true;
                ExecutorService worker=ModelWorkers.single("chat");
                try{
                    var connected=new java.util.concurrent.atomic.AtomicBoolean(false);
                    var activity=new java.util.concurrent.atomic.AtomicLong(System.nanoTime());
                    Runnable progress=()->{connected.set(true);activity.set(System.nanoTime());firstResponse.compareAndSet(-1,elapsed(start));};version.put("_connected",progress);
                    var outputStarted=new java.util.concurrent.atomic.AtomicBoolean(false);
                    task=ModelWorkers.submit(worker,gateway,version,q,text->{progress.run();firstText.compareAndSet(-1,elapsed(start));if(guest&&!text.isBlank()&&outputStarted.compareAndSet(false,true))security.trial.output(requestId);event(out,"delta",Map.of("text",text));});
                    ModelGateway.Result result;
                    long lastHeartbeat=System.nanoTime();
                    long heartbeatEvery=TimeUnit.SECONDS.toNanos(Math.max(1,settings.number("stream-heartbeat-seconds")));
                    while(true){
                        long now=System.nanoTime();long remaining=connected.get()?TimeUnit.SECONDS.toNanos(settings.number("ai-stream-idle-seconds"))-(now-activity.get()):TimeUnit.SECONDS.toNanos(settings.number("ai-timeout-seconds"))-(now-start);
                        remaining=Math.min(remaining,TimeUnit.MINUTES.toNanos(10)-(now-start));
                        if(remaining<=0)throw new TimeoutException();
                        try{result=task.get(Math.min(remaining,TimeUnit.SECONDS.toNanos(1)),TimeUnit.NANOSECONDS);break;}
                        catch(TimeoutException waiting){
                            if(System.nanoTime()-lastHeartbeat>=heartbeatEvery){heartbeat(out);lastHeartbeat=System.nanoTime();}
                        }
                    }
                    store.db.update("update model_requests set status='succeeded',provider_request_id=?,input_tokens=?,output_tokens=?,cached_tokens=?,finished_at=CURRENT_TIMESTAMP,latency_ms=?,updated_at=CURRENT_TIMESTAMP where id=?",result.providerRequestId(),result.inputTokens(),result.outputTokens(),result.cachedTokens(),elapsed(start),requestId);
                    if(guest)security.trial.settle(requestId);
                    var done=new LinkedHashMap<String,Object>();done.put("requestId",requestId);done.put("status","succeeded");done.put("inputTokens",result.inputTokens());done.put("outputTokens",result.outputTokens());event(out,"completed",done);
                }finally{if(task!=null&&!task.isDone())task.cancel(true);worker.shutdownNow();}
            }catch(Exception e){
                if(task!=null)task.cancel(true);
                Throwable cause=e instanceof ExecutionException?e.getCause():e;
                String code=failureCode(cause);
                String status=cause instanceof ModelGateway.Failure f?f.status:dispatched?"unknown":"failed";
                // Never log exception messages, headers, prompts or upstream response bodies.
                log.warn("chat_failed request={} code={} stage={} elapsedMs={} firstResponseMs={} firstTextMs={} upstreamHttp={} exceptionTypes={}",requestId,code,cause instanceof ClientStreamException?"client_write":firstResponse.get()<0?"upstream_headers":"upstream_stream",elapsed(start),firstResponse.get(),firstText.get(),upstreamStatus.get(),safeExceptionTypes(cause));
                store.db.update("update model_requests set status=?,error_code=?,finished_at=CURRENT_TIMESTAMP,latency_ms=?,updated_at=CURRENT_TIMESTAMP where id=? and status<>'succeeded'",status,code,elapsed(start),requestId);
                if(guest)security.trial.settle(requestId);
                try{event(out,"failed",Map.of("requestId",requestId,"status",status,"code",code));}catch(IOException ignored){}
            }finally{slots.release();}
        };
        return ResponseEntity.ok().header("X-Accel-Buffering","no").contentType(MediaType.TEXT_EVENT_STREAM).body(stream);
    }
    static long elapsed(long start){return TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);}
    static String failureCode(Throwable cause){return cause instanceof ModelGateway.Failure f?f.code:cause instanceof ClientStreamException?"CLIENT_DISCONNECTED":cause instanceof TimeoutException||cause instanceof java.net.http.HttpTimeoutException?"UPSTREAM_TIMEOUT":cause instanceof IOException?"UPSTREAM_INTERRUPTED":"GENERATION_INTERRUPTED";}
    static String safeExceptionTypes(Throwable cause){var names=new ArrayList<String>();for(int i=0;cause!=null&&i<4;i++,cause=cause.getCause())names.add(cause.getClass().getSimpleName());return String.join(">",names);}
    static class ClientStreamException extends IOException {ClientStreamException(Throwable cause){super("CLIENT_DISCONNECTED",cause);}}
    static void writeFrame(OutputStream out,byte[] frame)throws IOException {
        synchronized(out){try{out.write(frame);out.flush();}catch(IOException|RuntimeException e){throw new ClientStreamException(e);}}
    }
    void event(OutputStream out,String type,Object data)throws IOException {writeFrame(out,("event:"+type+"\ndata:"+json.writeValueAsString(data)+"\n\n").getBytes(StandardCharsets.UTF_8));}
    void heartbeat(OutputStream out)throws IOException {writeFrame(out,":keepalive\n\n".getBytes(StandardCharsets.UTF_8));}
    @GetMapping("/api/model-requests/{id}") Map<String,Object> status(@PathVariable UUID id,HttpServletRequest r){UUID user=Security.user(r);store.requireActive(user);return store.one("select "+META+" from model_requests where id=? and user_id=? and org_id=?",id,user,Store.ORG);}
}
