package org.example.workbench;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
class StatisticsController {
    final Store store;final Settings settings;
    StatisticsController(Store store,Settings settings){this.store=store;this.settings=settings;}
    @GetMapping("/api/admin/users") List<Map<String,Object>> users(HttpServletRequest r){Security.admin(r);return store.rows("select u.id,u.status,u.identity_kind,u.created_at,max(m.received_at) last_seen_at,count(m.id) request_count from users u join organization_memberships s on u.id=s.user_id left join model_requests m on m.user_id=u.id and m.provider='responses' where s.org_id=? group by u.id,u.status,u.identity_kind,u.created_at order by u.created_at desc limit 200",Store.ORG);}
    @GetMapping("/api/admin/model-stats") Map<String,Object> stats(HttpServletRequest r){
        Security.admin(r);
        var result=store.one("""
            select count(*) total,
            sum(case when dispatched_at is not null then 1 else 0 end) dispatched,
            sum(case when status='succeeded' then 1 else 0 end) succeeded,
            sum(case when status='failed' then 1 else 0 end) failed,
            sum(case when status in ('unknown','timeout','interrupted') then 1 else 0 end) unknown_count,
            sum(input_tokens) input_tokens,sum(output_tokens) output_tokens,
            sum(case when dispatched_at is not null and input_tokens is null then 1 else 0 end) input_usage_missing_count,
            sum(case when dispatched_at is not null and output_tokens is null then 1 else 0 end) output_usage_missing_count
            from model_requests where provider='responses' and org_id=?
            """,Store.ORG);
        var since=java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusDays(29).atStartOfDay().atOffset(java.time.ZoneOffset.UTC);
        result.put("breakdownSince",since);
        result.put("byDay",store.rows("select cast(cast(received_at at time zone 'UTC' as date) as varchar) date,count(*) total from model_requests where provider='responses' and org_id=? and received_at>=? group by cast(cast(received_at at time zone 'UTC' as date) as varchar) order by date desc",Store.ORG,since));
        result.put("byAgent",store.rows("select a.id agent_id,a.name,count(*) total from model_requests m join agents a on m.agent_id=a.id where m.provider='responses' and m.org_id=? and m.received_at>=? group by a.id,a.name order by total desc",Store.ORG,since));
        result.put("byModel",store.rows("select provider,model,count(*) total from model_requests where provider='responses' and org_id=? and received_at>=? group by provider,model order by total desc",Store.ORG,since));
        result.put("unknown",result.remove("unknownCount"));result.put("providerMode",settings.mode());return result;
    }
    @GetMapping("/api/admin/model-requests") Map<String,Object> requests(@RequestParam(defaultValue="0") int page,@RequestParam(required=false) String status,@RequestParam(required=false) UUID agentId,HttpServletRequest r){Security.admin(r);ApiError.require(page>=0&&page<=10000,400,"INVALID_PAGE");List<Object> args=new ArrayList<>(List.of(Store.ORG));String where=" where provider='responses' and org_id=?";if(status!=null&&!status.isBlank()){ApiError.require(Set.of("accepted","dispatched","streaming","succeeded","failed","unknown","timeout","interrupted","rejected").contains(status),400,"INVALID_STATUS");where+=" and status=?";args.add(status);}if(agentId!=null){where+=" and agent_id=?";args.add(agentId);}long total=store.db.queryForObject("select count(*) from model_requests"+where,Long.class,args.toArray());List<Object> paged=new ArrayList<>(args);paged.add(page*50);var items=store.rows("select "+ChatController.META+" from model_requests"+where+" order by received_at desc,id limit 50 offset ?",paged.toArray());return Map.of("items",items,"page",page,"size",50,"total",total);}
    @GetMapping("/api/admin/model-requests/{id}") Map<String,Object> request(@PathVariable UUID id,HttpServletRequest r){Security.admin(r);return store.one("select "+ChatController.META+" from model_requests where provider='responses' and id=? and org_id=?",id,Store.ORG);}
}
