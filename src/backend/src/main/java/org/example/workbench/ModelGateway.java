package org.example.workbench;

import com.fasterxml.jackson.databind.*;
import org.springframework.stereotype.Component;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

@Component
class ModelGateway {
    interface RouteObserver { void selected(String route,String attempts); }
    interface Delta {void accept(String value)throws IOException;}
    record Result(String providerRequestId,Long inputTokens,Long outputTokens,Long cachedTokens){}
    static class Failure extends Exception {final String code,status;Failure(String code,String status){super(code,null,false,false);this.code=code;this.status=status;}}
    final Settings settings;final ObjectMapper json;
    final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();
    ModelGateway(Settings settings,ObjectMapper json){this.settings=settings;this.json=json;}
    Result generate(Map<String,Object> version,ChatController.Question q,Delta delta)throws Exception {
        var provider=version.get("_provider") instanceof ProviderConfiguration.Snapshot snapshot?snapshot:settings.provider.current();
        ApiError.require(provider.configured(),503,"PROVIDER_CONFIGURATION_REQUIRED");
        var attempts=new ArrayList<String>();
        var routes=provider.routes();
        for(int index=0;index<routes.size();index++) {
            if(Thread.currentThread().isInterrupted()) throw new InterruptedException();
            var route=routes.get(index);attempts.add(route.id);
            if(version.get("_routeObserver") instanceof RouteObserver observer) observer.selected(route.id,String.join(",",attempts));
            var req=HttpRequest.newBuilder(URI.create(ProviderConfiguration.requestEndpoint(route.endpoint))).timeout(Duration.ofSeconds(settings.number("ai-timeout-seconds")))
                .header("Authorization","Bearer "+route.key).header("Content-Type","application/json").header("Accept","text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload(version,q)))).build();
            HttpResponse<InputStream> response;
            try {
                response=UpstreamConnection.send(()->http.send(req,HttpResponse.BodyHandlers.ofInputStream()));
            } catch(java.net.ConnectException | HttpConnectTimeoutException | javax.net.ssl.SSLHandshakeException e) {
                if(index+1==routes.size())throw new Failure(UpstreamConnection.code(e),"failed");
                continue;
            }
            var cancellation=version.get("_cancellation") instanceof ModelWorkers.Cancellation scope?scope:null;
            try(var body=response.body()) {
                if(cancellation!=null) cancellation.attach(body);
                int status=response.statusCode();
                if(version.get("_httpStatus") instanceof java.util.function.IntConsumer observer)observer.accept(status);
                if(status!=200) {
                    boolean retry=status==401 || status==403 || status==429 || status>=500;
                    if(retry && index+1<routes.size()) continue;
                    throw httpFailure(status,body,json);
                }
                if(!response.headers().firstValue("Content-Type").orElse("").toLowerCase(Locale.ROOT).startsWith("text/event-stream")) throw new Failure("UPSTREAM_PROTOCOL","unknown");
                if(version.get("_connected") instanceof Runnable connected)connected.run();
                // Once a successful response starts, propagate interruptions rather than mixing providers' output.
                return parse(new InputStreamReader(body,StandardCharsets.UTF_8),json,delta,version.get("_connected") instanceof Runnable progress?progress:()->{});
            } finally { if(cancellation!=null) cancellation.detach(response.body()); }
        }
        throw new Failure("UPSTREAM_UNAVAILABLE","failed");
    }
    static Failure httpFailure(int status,InputStream body,ObjectMapper json) {
        // Inspect only a bounded error code; never expose the upstream message or body (may contain secrets).
        if(status!=401 && status!=403 && status!=429) {
            try {
                var error=json.readTree(body.readNBytes(8192));
                if(error!=null && "model_not_found".equals(error.path("error").path("code").asText()))
                    return new Failure("UPSTREAM_MODEL_UNAVAILABLE","failed");
            } catch(Exception ignored) { /* Non-JSON or incomplete errors retain the HTTP status classification. */ }
        }
        return new Failure(status==401||status==403?"UPSTREAM_AUTH":status==429?"UPSTREAM_RATE_LIMITED":status>=400&&status<500?"UPSTREAM_REJECTED":"UPSTREAM_UNAVAILABLE",status>=400&&status<500?"failed":"unknown");
    }
    Map<String,Object> payload(Map<String,Object> version,ChatController.Question q)throws IOException {
        String model=json.readTree((String)version.get("modelConfig")).path("model").asText();
        List<Map<String,String>> input=new ArrayList<>();for(var c:q.context())input.add(Map.of("role",c.role(),"content",c.content()));input.add(Map.of("role","user","content",q.question()));
        return Map.of("model",model,"instructions",version.get("prompt"),"input",input,"stream",true,"store",false,"max_output_tokens",Boolean.TRUE.equals(version.get("_test"))?32:Boolean.TRUE.equals(version.get("_guest"))?Math.min(1024,settings.number("max-output-tokens")):settings.number("max-output-tokens"));
    }
    static String line(Reader reader)throws IOException,Failure {var b=new StringBuilder();for(int c;(c=reader.read())!=-1;){if(c=='\n')return b.toString();if(c!='\r')b.append((char)c);if(b.length()>65536)throw new Failure("UPSTREAM_PROTOCOL","unknown");}return b.isEmpty()?null:b.toString();}
    static Result parse(Reader reader,ObjectMapper json,Delta delta)throws Exception {
        return parse(reader,json,delta,()->{});
    }
    static Result parse(Reader reader,ObjectMapper json,Delta delta,Runnable progress)throws Exception {
        StringBuilder data=new StringBuilder();int total=0,frames=0;
        for(String row;(row=line(reader))!=null;){
            if(!row.isEmpty()){
                if(row.startsWith("data:")){if(!data.isEmpty())data.append('\n');data.append(row.substring(5).stripLeading());if(data.length()>65536)throw new Failure("UPSTREAM_PROTOCOL","unknown");}
                continue;
            }
            if(data.isEmpty())continue;if(++frames>20000)throw new Failure("UPSTREAM_PROTOCOL","unknown");
            JsonNode event;try{event=json.readTree(data.toString());}catch(Exception e){throw new Failure("UPSTREAM_PROTOCOL","unknown");}data.setLength(0);
            progress.run();
            String type=event.path("type").asText();
            if(type.equals("response.output_text.delta")){
                ApiError.require(event.path("delta").isTextual(),502,"UPSTREAM_PROTOCOL");String text=event.get("delta").asText();total+=text.length();if(total>32768)throw new Failure("OUTPUT_LIMIT","unknown");delta.accept(text);
            }else if(type.equals("response.completed")){
                JsonNode response=event.path("response");if(!response.path("status").asText().equals("completed"))throw new Failure("UPSTREAM_PROTOCOL","unknown");
                JsonNode usage=response.path("usage");String id=response.path("id").asText("");if(!id.matches("[A-Za-z0-9_-]{1,200}"))id=null;
                return new Result(id,count(usage.path("input_tokens")),count(usage.path("output_tokens")),count(usage.path("input_tokens_details").path("cached_tokens")));
            }else if(type.equals("error")||type.equals("response.failed"))throw new Failure("UPSTREAM_FAILED","failed");
            else if(type.equals("response.incomplete"))throw new Failure("UPSTREAM_INCOMPLETE","unknown");
        }
        throw new Failure("UPSTREAM_INTERRUPTED","unknown");
    }
    static Long count(JsonNode n){return n.isIntegralNumber()&&n.canConvertToLong()&&n.longValue()>=0?n.longValue():null;}
}
