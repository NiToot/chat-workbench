package org.example.workbench;

import org.springframework.context.annotation.DependsOn;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;

@Component
@DependsOn("flywayInitializer")
class ProviderConfiguration {
    static final class Route {
        final String id,endpoint,key;
        Route(String id,String endpoint,String key) { this.id=id;this.endpoint=endpoint;this.key=key; }
        Map<String,Object> publicView() { return Map.of("id",id,"endpoint",endpoint,"requestEndpoint",requestEndpoint(endpoint),"keyConfigured",!key.isBlank()); }
    }
    // Deliberately a class with no generated toString: snapshots contain a secret.
    static final class Snapshot {
        final String mode, endpoint, model, key;
        final long revision;
        final List<Route> backups;
        Snapshot(String mode,String endpoint,String model,String key,long revision) {
            this(mode,endpoint,model,key,revision,List.of());
        }
        Snapshot(String mode,String endpoint,String model,String key,long revision,List<Route> backups) {
            this.mode=mode;this.endpoint=endpoint;this.model=model;this.key=key;this.revision=revision;
            this.backups=List.copyOf(backups);
        }
        boolean configured() { return !endpoint.isBlank() && !key.isBlank() && !model.isBlank(); }
        List<Route> routes() { var routes=new ArrayList<Route>();routes.add(new Route("primary",endpoint,key));routes.addAll(backups);return routes; }
        Map<String,Object> publicView() {
            return Map.of("mode","responses","endpoint",endpoint,"requestEndpoint",requestEndpoint(endpoint),"model",model,"keyConfigured",!key.isBlank(),"revision",revision,"backups",backups.stream().map(Route::publicView).toList(),"configured",configured());
        }
    }
    final JdbcTemplate db;
    final Environment env;
    ProviderConfiguration(JdbcTemplate db,Environment env) { this.db=db;this.env=env; }
    Snapshot current() {
        // One SQL statement supplies a consistent revision, primary route and ordered backups.
        var rows=db.queryForList("select c.*,b.id as backup_id,b.endpoint as backup_endpoint,b.encrypted_key as backup_key from ai_provider_config c left join ai_provider_backups b on 1=1 where c.id=1 order by b.priority");
        var row=rows.get(0);
        long revision=((Number)row.get("revision")).longValue();
        if(row.get("mode")==null) return new Snapshot("responses",env.getProperty("app.ai-endpoint",""),realModel(env.getProperty("app.ai-model","")),env.getProperty("app.ai-key",""),revision);
        String encrypted=(String)row.get("encrypted_key");
        var backups=new ArrayList<Route>();
        for(var entry:rows) if(entry.get("backup_id")!=null) backups.add(new Route(entry.get("backup_id").toString(),(String)entry.get("backup_endpoint"),decrypt((String)entry.get("backup_key"))));
        return new Snapshot("responses",Objects.toString(row.get("endpoint"),""),realModel(Objects.toString(row.get("model"),"")),encrypted==null?"":decrypt(encrypted),revision,backups);
    }
    static String realModel(String model) { return model.startsWith("mock")?"":model; }
    static String requestEndpoint(String endpoint) {
        String base=endpoint.trim().replaceAll("/+$","");
        if(base.isEmpty()) return "";
        return base.endsWith("/responses")?base:base+"/responses";
    }
    private synchronized byte[] masterKey(boolean create) throws Exception {
        Path path=Path.of(env.getProperty("app.provider-key-file",".runtime/provider.key")).toAbsolutePath();
        if(!Files.exists(path) && create) {
            Files.createDirectories(path.getParent());
            Path temporary=Files.createTempFile(path.getParent(),"provider-key-",".tmp");
            try {
                if(Files.getFileAttributeView(temporary,PosixFileAttributeView.class)!=null) Files.setPosixFilePermissions(temporary,PosixFilePermissions.fromString("rw-------"));
                var acl=Files.getFileAttributeView(temporary,AclFileAttributeView.class);
                if(acl!=null) acl.setAcl(List.of(AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(Files.getOwner(temporary)).setPermissions(EnumSet.allOf(AclEntryPermission.class)).build()));
                byte[] key=new byte[32];new SecureRandom().nextBytes(key);Files.write(temporary,key);
                try { Files.move(temporary,path); } catch(FileAlreadyExistsException ignored) { /* Another process created the shared key. */ }
            } finally { Files.deleteIfExists(temporary); }
        }
        byte[] key=Files.readAllBytes(path);
        if(key.length!=32) throw new IllegalStateException("Invalid encryption key");
        return key;
    }
    String encrypt(String secret) {
        try {
            byte[] nonce=new byte[12];new SecureRandom().nextBytes(nonce);
            var cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(masterKey(true),"AES"),new GCMParameterSpec(128,nonce));
            return Base64.getEncoder().encodeToString(nonce)+"."+Base64.getEncoder().encodeToString(cipher.doFinal(secret.getBytes(StandardCharsets.UTF_8)));
        } catch(Exception e) { throw new ApiError(500,"PROVIDER_SECRET_STORAGE_FAILED"); }
    }
    String decrypt(String encrypted) {
        try {
            String[] parts=encrypted.split("\\.");
            var cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,new SecretKeySpec(masterKey(false),"AES"),new GCMParameterSpec(128,Base64.getDecoder().decode(parts[0])));
            return new String(cipher.doFinal(Base64.getDecoder().decode(parts[1])),StandardCharsets.UTF_8);
        } catch(Exception e) { throw new ApiError(500,"PROVIDER_SECRET_STORAGE_FAILED"); }
    }
}
