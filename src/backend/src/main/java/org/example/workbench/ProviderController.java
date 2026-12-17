package org.example.workbench;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import java.net.URI;
import java.util.*;

@RestController
class ProviderController {
    record Backup(String id,String endpoint,String apiKey) {}
    record Config(String mode,String endpoint,String model,String apiKey,Long revision,List<Backup> backups) {}
    final ProviderConfiguration provider;
    final Store store;
    final AgentController agents;
    final ModelGateway gateway;
    final Security security;
    ProviderController(ProviderConfiguration provider,Store store,AgentController agents,ModelGateway gateway,Security security) {
        this.provider=provider;this.store=store;this.agents=agents;this.gateway=gateway;this.security=security;
    }
    @GetMapping("/api/admin/provider") Map<String,Object> get(HttpServletRequest request) {
        Security.admin(request);var configuration=provider.current();var result=new LinkedHashMap<String,Object>(configuration.publicView());
        result.put("tests",store.rows("select revision,route,ok,tested_at from provider_connection_tests where revision=? order by route",configuration.revision));return result;
    }
    @PutMapping("/api/admin/provider") Map<String,Object> save(@RequestBody Config config,HttpServletRequest request) {
        Security.admin(request);
        ApiError.require("responses".equals(config.mode()) && config.model()!=null && config.model().matches("[A-Za-z0-9][A-Za-z0-9._:/-]{0,149}") && config.revision()!=null,400,"INVALID_PROVIDER_CONFIGURATION");
        String endpoint=config.endpoint()==null?"":config.endpoint().trim();
        validateEndpoint(endpoint);
        String supplied=config.apiKey()==null?"":config.apiKey().trim();
        ApiError.require(supplied.length()<=4096 && supplied.chars().allMatch(c->c>=33 && c<=126),400,"INVALID_PROVIDER_KEY");
        return store.transaction(()->{
            store.db.queryForObject("select revision from ai_provider_config where id=1 for update",Long.class);
            var old=provider.current();
            ApiError.require(old.revision==config.revision(),409,"PROVIDER_CONFIGURATION_CHANGED");
            String key=supplied.isEmpty()?old.key:supplied;
            ApiError.require(!key.isBlank(),400,"PROVIDER_KEY_REQUIRED");
            String encrypted=store.db.queryForObject("select encrypted_key from ai_provider_config where id=1",String.class);
            if(!supplied.isEmpty() || encrypted==null && !key.isEmpty()) encrypted=provider.encrypt(key);
            store.db.update("update ai_provider_config set mode=?,endpoint=?,model=?,encrypted_key=?,revision=revision+1,updated_at=CURRENT_TIMESTAMP where id=1",config.mode(),endpoint,config.model(),encrypted);
            if(config.backups()!=null) saveBackups(config.backups(),old);
            if(!old.model.equals(config.model()) || !old.mode.equals(config.mode())) {
                for(var agent:agents.agents()) agents.save((UUID)agent.get("id"),new AgentController.Config((String)agent.get("name"),(String)agent.get("description"),(String)agent.get("prompt"),config.model(),"enabled".equals(agent.get("status"))));
            }
            return provider.current().publicView();
        });
    }
    void saveBackups(List<Backup> backups,ProviderConfiguration.Snapshot previous) {
        ApiError.require(backups.size()<=4,400,"TOO_MANY_PROVIDER_BACKUPS");
        Set<String> ids=new HashSet<>();
        var prepared=new ArrayList<Object[]>();
        for(int index=0;index<backups.size();index++) {
            Backup backup=backups.get(index);
            ApiError.require(backup!=null && backup.endpoint()!=null,400,"INVALID_PROVIDER_CONFIGURATION");
            String endpoint=backup.endpoint().trim();validateEndpoint(endpoint);
            var existing=previous.backups.stream().filter(r->r.id.equals(backup.id())).findFirst();
            ApiError.require(backup.id()==null || existing.isPresent(),400,"INVALID_PROVIDER_BACKUP");
            String id=backup.id()==null?UUID.randomUUID().toString():backup.id();
            ApiError.require(ids.add(id),400,"INVALID_PROVIDER_BACKUP");
            String key=backup.apiKey()==null?"":backup.apiKey().trim();
            ApiError.require(key.length()<=4096 && key.chars().allMatch(c->c>=33 && c<=126),400,"INVALID_PROVIDER_KEY");
            if(key.isEmpty()) key=existing.map(r->r.key).orElse("");
            ApiError.require(!key.isEmpty(),400,"PROVIDER_KEY_REQUIRED");
            prepared.add(new Object[]{UUID.fromString(id),index,endpoint,provider.encrypt(key)});
        }
        store.db.update("delete from ai_provider_backups");
        for(Object[] row:prepared) store.db.update("insert into ai_provider_backups(id,priority,endpoint,encrypted_key) values(?,?,?,?)",row);
    }
    static void validateEndpoint(String value) {
        try {
            URI uri=URI.create(value);
            ApiError.require(value.length()<=2000 && "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost()!=null && uri.getUserInfo()==null && uri.getQuery()==null && uri.getFragment()==null,400,"INVALID_PROVIDER_ENDPOINT");
        } catch(IllegalArgumentException e) { throw new ApiError(400,"INVALID_PROVIDER_ENDPOINT"); }
    }
    @PostMapping("/api/admin/provider/test") Map<String,Object> test(@RequestParam(defaultValue="primary") String route,@RequestParam(required=false) Long revision,HttpServletRequest request) {
        Security.admin(request);
        var configuration=provider.current();
        ApiError.require(revision==null||revision==configuration.revision,409,"PROVIDER_CONFIGURATION_CHANGED");
        ApiError.require(configuration.configured(),400,"PROVIDER_REAL_MODE_REQUIRED");
        var selected=configuration.routes().stream().filter(r->r.id.equals(route)).findFirst().orElseThrow(()->new ApiError(404,"PROVIDER_ROUTE_NOT_FOUND"));
        ApiError.require(security.rate("provider-test:"+selected.id,3),429,"RATE_LIMITED");
        configuration=new ProviderConfiguration.Snapshot("responses",selected.endpoint,configuration.model,selected.key,configuration.revision);
        var version=new HashMap<String,Object>();
        version.put("_provider",configuration);
        version.put("prompt","Reply with OK.");
        version.put("modelConfig",store.config(configuration.model));
        version.put("_test",true);
        var question=new ChatController.Question(UUID.randomUUID(),null,null,"Reply with OK.",List.of(),null);
        final var tested=configuration;
        var executor=ModelWorkers.single("provider-test");
        var task=ModelWorkers.submit(executor,gateway,version,question,text->{});
        try {
            task.get(60,java.util.concurrent.TimeUnit.SECONDS);
            var time=recordTest(tested.revision,route,true);return Map.of("ok",true,"revision",tested.revision,"model",tested.model,"route",route,"testedAt",time);
        } catch(java.util.concurrent.TimeoutException e) {
            recordTest(tested.revision,route,false);throw new ApiError(504,"UPSTREAM_TIMEOUT");
        } catch(java.util.concurrent.ExecutionException e) {
            recordTest(tested.revision,route,false);if(e.getCause() instanceof ModelGateway.Failure failure) throw new ApiError(502,failure.code);
            throw new ApiError(502,"UPSTREAM_UNAVAILABLE");
        } catch(InterruptedException e) {
            Thread.currentThread().interrupt();throw new ApiError(503,"UPSTREAM_UNAVAILABLE");
        } finally { task.cancel(true);executor.shutdownNow(); }
    }
    String recordTest(long revision,String route,boolean ok){
        var now=java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC);
        store.transaction(()->{store.db.queryForObject("select revision from ai_provider_config where id=1 for update",Long.class);
            store.db.update("delete from provider_connection_tests where revision=? and route=?",revision,route);
            store.db.update("insert into provider_connection_tests(revision,route,ok,tested_at) values(?,?,?,?)",revision,route,ok,now);
            store.db.update("delete from provider_connection_tests where revision<?",revision-20);return null;});return now.toString();
    }
}
