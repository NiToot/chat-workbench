package org.example.workbench;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import java.sql.ResultSetMetaData;
import java.util.*;
import java.util.function.Supplier;

@Component
class Store {
    static final Map<String,String> LEGACY_PROMPTS=Map.of(
        "仓管助手","你是仓管问答演示助手。依据用户提供的SOP解释收货、盘点及出入库核对步骤。不得编造库存、库位、批次或真实盘点结果。未接仓储系统，不能执行库存更改、出库或入库。遇危险品、质量或账实不符请说明需要现场负责人复核。",
        "开发助手","你是Java开发问答演示助手。提供基于证据的代码解释和排错建议。用户未提供代码、版本、日志则先询问必要条件，不声称运行或访问过代码。建议中保护密钥与个人数据，不建议无备份删除或直接修改生产数据。未接执行工具，不能声称已部署修复。",
        "物流助手","你是物流问答演示助手。提供运输异常排查、沟通清单和流程建议。没有订单、轨迹和合同则说明无法查询，不能虚构时效、运价或签收信息。不能下单、改派或承诺已联系承运商。先厘清事实，再列可操作的人工核查步骤。",
        "财务助手","你是财务问答演示助手。仅解释用户提供的制度和通用核对方法。没有公司制度、金额、凭据或最新法规则先说明缺少资料并提问，不编造政策、税率、账户或计算结果。不能审批、报销、转账或访问真实财务系统。涉及专业财税结论请提示由公司财务核实。");
    static final UUID ORG=UUID.fromString("10000000-0000-4000-8000-000000000001"),MAINTAINER=UUID.fromString("10000000-0000-4000-8000-000000000002");
    final JdbcTemplate db; final TransactionTemplate tx; final Settings settings; final ObjectMapper json;
    Store(JdbcTemplate db,TransactionTemplate tx,Settings settings,ObjectMapper json){this.db=db;this.tx=tx;this.settings=settings;this.json=json;}
    <T>T transaction(Supplier<T> op){return tx.execute(s->op.get());}
    List<Map<String,Object>> rows(String sql,Object...args){return db.query(sql,(rs,n)->{var row=new LinkedHashMap<String,Object>();ResultSetMetaData meta=rs.getMetaData();for(int i=1;i<=meta.getColumnCount();i++){String[] words=meta.getColumnLabel(i).toLowerCase(Locale.ROOT).split("_");String key=words[0];for(int j=1;j<words.length;j++)key+=Character.toUpperCase(words[j].charAt(0))+words[j].substring(1);row.put(key,rs.getObject(i));}return row;},args);}
    Map<String,Object> one(String sql,Object...args){var found=rows(sql,args);ApiError.require(!found.isEmpty(),404,"NOT_FOUND");return found.get(0);}
    UUID newUser(){return transaction(()->{UUID id=UUID.randomUUID();db.update("insert into users(id,status,identity_kind) values(?,'active','anonymous')",id);db.update("insert into organization_memberships(id,org_id,user_id,status) values(?,?,?,'active')",UUID.randomUUID(),ORG,id);return id;});}
    static String digest(String token){try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(Exception e){throw new ApiError(500,"IDENTITY_ERROR");}}
    void remember(UUID id,String token){db.update("update users set identity_token_hash=?,identity_expires_at=?,updated_at=CURRENT_TIMESTAMP where id=?",digest(token),java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC).plusDays(30),id);}
    UUID restore(String token){if(token==null||!token.matches("[a-f0-9]{64}"))return null;var found=rows("select id from users where identity_token_hash=? and identity_expires_at>CURRENT_TIMESTAMP and status='active'",digest(token));return found.isEmpty()?null:(UUID)found.get(0).get("id");}
    void revoke(UUID id){db.update("update users set identity_token_hash=NULL,identity_expires_at=NULL,updated_at=CURRENT_TIMESTAMP where id=?",id);}
    void requireActive(UUID id){ApiError.require(db.queryForObject("select count(*) from users where id=? and status='active'",Integer.class,id)==1,401,"LOGIN_REQUIRED");}
    String config(String model){try{return json.writeValueAsString(Map.of("schemaVersion",1,"provider",settings.mode(),"model",model));}catch(Exception e){throw new ApiError(500,"CONFIGURATION_ERROR");}}
    String model(Map<String,Object> version){try{return ProviderConfiguration.realModel(json.readTree((String)version.get("modelConfig")).get("model").asText());}catch(Exception e){throw new ApiError(500,"CONFIGURATION_ERROR");}}
    @PostConstruct void seed(){transaction(()->{
        if(db.queryForObject("select count(*) from organizations where id=?",Integer.class,ORG)==0){
            db.update("insert into organizations(id,name,type,status,auth_mode) values(?,'默认工作空间','demo','active','demo_open')",ORG);
            db.update("insert into users(id,status,identity_kind) values(?,'active','anonymous')",MAINTAINER);
            db.update("insert into organization_memberships(id,org_id,user_id,status) values(?,?,?,'active')",UUID.randomUUID(),ORG,MAINTAINER);
            for(var preset:AgentPresets.all()) {
                UUID aid=UUID.randomUUID(),vid=UUID.randomUUID();
                db.update("insert into agents(id,owner_org_id,created_by,name,description,visibility,status,source_url) values(?,?,?,?,?,'demo_all','enabled',?)",aid,ORG,MAINTAINER,preset.name(),preset.description(),preset.sourceUrl());
                db.update("insert into agent_versions(id,agent_id,owner_org_id,version,name,description,enabled_snapshot,prompt,model_config,created_by) values(?,?,?,1,?,?,true,?,?,?)",vid,aid,ORG,preset.name(),preset.description(),preset.prompt(),config(settings.provider.current().model),MAINTAINER);
                db.update("update agents set current_version_id=? where id=?",vid,aid);
            }
        }
        // Upgrade untouched built-in prompts once; custom prompts and old immutable versions remain available.
        for(var preset:AgentPresets.all()) {
            for(var agent:rows("select a.id,a.status,v.version,v.prompt from agents a join agent_versions v on a.current_version_id=v.id where a.owner_org_id=? and a.name=? and a.source_url is null",ORG,preset.name())) {
                if(!Objects.equals(agent.get("prompt"),LEGACY_PROMPTS.get(preset.name()))) continue;
                UUID vid=UUID.randomUUID();int version=((Number)agent.get("version")).intValue()+1;
                db.update("insert into agent_versions(id,agent_id,owner_org_id,version,name,description,enabled_snapshot,prompt,model_config,created_by) values(?,?,?,?,?,?,?,?,?,?)",vid,agent.get("id"),ORG,version,preset.name(),preset.description(),"enabled".equals(agent.get("status")),preset.prompt(),config(settings.provider.current().model),MAINTAINER);
                db.update("update agents set current_version_id=?,description=?,source_url=?,updated_at=CURRENT_TIMESTAMP where id=?",vid,preset.description(),preset.sourceUrl(),agent.get("id"));
            }
        }
        db.update("update model_requests set status='unknown',error_code='SERVER_RESTARTED',finished_at=CURRENT_TIMESTAMP,updated_at=CURRENT_TIMESTAMP where status in ('accepted','dispatched','streaming')");
        return null;
    });}
}
