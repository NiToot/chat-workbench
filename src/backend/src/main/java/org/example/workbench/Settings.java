package org.example.workbench;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import java.net.URI;
import java.util.List;

@Component
public class Settings {
    final Environment env;
    final ProviderConfiguration provider;
    public Settings(Environment env,ProviderConfiguration provider){this.env=env;this.provider=provider;validate();}
    String text(String key){return env.getProperty("app."+key,"");}
    int number(String key){return Integer.parseInt(text(key));}
    boolean flag(String key){return Boolean.parseBoolean(text(key));}
    String mode(){return provider.current().configured()?"responses":"unconfigured";}
    List<String> models(){String model=provider.current().model;return model.isBlank()?List.of():List.of(model);}
    private void validate(){
        for(String k:List.of("admin-hash"))if(!text(k).matches("\\$2[aby]\\$\\d\\d\\$[./A-Za-z0-9]{53}"))throw new IllegalStateException("LOCAL_SECRET_CONFIGURATION_REQUIRED");
        URI origin=URI.create(text("origin"));if(origin.getHost()==null||origin.getUserInfo()!=null||origin.getQuery()!=null||origin.getFragment()!=null||!(origin.getPath().isEmpty()))throw new IllegalStateException("INVALID_APP_ORIGIN");
        boolean prod=List.of(env.getActiveProfiles()).contains("prod");
        if(prod&&(!origin.getScheme().equals("https")||!env.getProperty("server.servlet.session.cookie.secure",Boolean.class,false)))throw new IllegalStateException("HTTPS_REQUIRED");
        var configuration=provider.current();
        if(!configuration.endpoint.isBlank()) ProviderController.validateEndpoint(configuration.endpoint);
        for(String k:List.of("max-daily-requests","max-user-daily-requests","max-user-per-minute","max-ip-per-minute","max-concurrent","max-output-tokens","ai-timeout-seconds","ai-stream-idle-seconds"))if(number(k)<1)throw new IllegalStateException("INVALID_RESOURCE_LIMIT");
        if(number("ai-stream-idle-seconds")>120||number("max-concurrent")>8||number("ai-timeout-seconds")>120||number("max-output-tokens")>4096)throw new IllegalStateException("RESOURCE_LIMIT_TOO_LARGE");
    }
}
