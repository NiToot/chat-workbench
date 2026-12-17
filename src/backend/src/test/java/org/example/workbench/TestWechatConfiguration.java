package org.example.workbench;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
/** Isolated transport fixture. Never compiled into the application artifact. */
@TestConfiguration
class TestWechatConfiguration {
    @Bean @Primary WechatClient testWechatClient(Settings settings,ObjectMapper json){return new WechatClient(settings,json){
        @Override boolean configured(){return true;}
        @Override String appid(){return "wxTestApplication1234";}
        @Override String origin(){return "https://login.example.test";}
        @Override String exchange(String code){ApiError.require(code!=null&&!code.equals("denied"),401,"WECHAT_AUTH_FAILED");return "test_"+code;}
    };}
}
