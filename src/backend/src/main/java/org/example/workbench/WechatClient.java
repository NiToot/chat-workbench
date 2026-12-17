package org.example.workbench;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;

/** The token endpoint is fixed; credentials never pass through the browser. */
@Component
class WechatClient {
    final Settings settings; final ObjectMapper json;
    final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NEVER).build();
    WechatClient(Settings settings,ObjectMapper json){this.settings=settings;this.json=json;}
    String appid(){return settings.text("wechat.app-id").trim();}
    String secret(){
        String path=settings.text("wechat.app-secret-file").trim();
        try {return path.isEmpty()?settings.text("wechat.app-secret").trim():Files.readString(Path.of(path),StandardCharsets.UTF_8).trim();}
        catch(Exception ignored){return "";}
    }
    String origin(){return settings.env.getProperty("app.wechat.public-origin",settings.text("origin")).replaceAll("/+$","");}
    boolean configured(){
        try {var u=URI.create(origin());return appid().matches("wx[A-Za-z0-9]{10,32}")&&!secret().isBlank()&&secret().length()<=512&&"https".equals(u.getScheme())&&u.getHost()!=null&&u.getRawUserInfo()==null&&u.getRawQuery()==null&&u.getRawFragment()==null&&u.getPath().isEmpty();}
        catch(Exception e){return false;}
    }
    static String encode(String value){return URLEncoder.encode(value,StandardCharsets.UTF_8);}
    String authorize(String state){return "https://open.weixin.qq.com/connect/oauth2/authorize?appid="+encode(appid())+"&redirect_uri="+encode(origin()+"/api/auth/wechat/callback")+"&response_type=code&scope=snsapi_base&state="+state+"#wechat_redirect";}
    String exchange(String code){
        ApiError.require(configured(),503,"WECHAT_NOT_CONFIGURED");
        ApiError.require(code!=null&&code.matches("[A-Za-z0-9_-]{1,128}"),400,"WECHAT_AUTH_FAILED");
        try {
            URI endpoint=URI.create("https://api.weixin.qq.com/sns/oauth2/access_token?appid="+encode(appid())+"&secret="+encode(secret())+"&code="+encode(code)+"&grant_type=authorization_code");
            var response=http.send(HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(12)).GET().build(),HttpResponse.BodyHandlers.ofInputStream());
            try(var input=response.body()) {
                byte[] body=input.readNBytes(65537);
                ApiError.require(response.statusCode()==200&&body.length<=65536,502,"WECHAT_UNAVAILABLE");
                var data=json.readTree(body);
                ApiError.require(!data.has("errcode")||data.path("errcode").asInt()==0,401,"WECHAT_AUTH_FAILED");
                String openid=data.path("openid").asText("");
                ApiError.require(data.path("is_snapshotuser").asInt()!=1&&openid.matches("[A-Za-z0-9_-]{1,128}")&&java.util.Arrays.asList(data.path("scope").asText("").split(",")).contains("snsapi_base"),401,"WECHAT_AUTH_FAILED");
                return openid;
            }
        } catch(ApiError e){throw e;} catch(InterruptedException e){Thread.currentThread().interrupt();throw new ApiError(502,"WECHAT_UNAVAILABLE");}
        catch(Exception e){throw new ApiError(502,"WECHAT_UNAVAILABLE");}
    }
}
