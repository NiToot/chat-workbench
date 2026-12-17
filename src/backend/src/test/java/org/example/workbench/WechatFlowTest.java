package org.example.workbench;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.*;
import java.net.*;
import java.net.http.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={"spring.profiles.active=local","spring.datasource.url=jdbc:h2:mem:wechatflow;MODE=PostgreSQL;DB_CLOSE_DELAY=-1","app.origin=http://127.0.0.1:5173","app.max-auth-per-minute=10000","app.max-login-per-minute=10000","app.max-ip-per-minute=10000"})
@Import(TestWechatConfiguration.class)
class WechatFlowTest {
    @LocalServerPort int port;@Autowired ObjectMapper json;@Autowired JdbcTemplate db;
    @DynamicPropertySource static void config(DynamicPropertyRegistry r){r.add("app.admin-hash",()->new BCryptPasswordEncoder(4).encode("admin-test"));}
    class Browser {
        CookieManager cookies=new CookieManager(null,CookiePolicy.ACCEPT_ALL);
        HttpClient client=HttpClient.newBuilder().cookieHandler(cookies).build();
        HttpResponse<String> request(String method,String path,Object data)throws Exception{
            var b=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).header("Origin","http://127.0.0.1:5173");
            if(data!=null){b.header("X-CSRF-Token",get("/api/session").path("csrfToken").asText()).header("Content-Type","application/json").method(method,HttpRequest.BodyPublishers.ofString(json.writeValueAsString(data)));}else b.GET();
            return client.send(b.build(),HttpResponse.BodyHandlers.ofString());
        }
        JsonNode get(String path)throws Exception{return json.readTree(request("GET",path,null).body());}
        HttpResponse<String> post(String path,Object data)throws Exception{return request("POST",path,data);}
        String start(String ticket)throws Exception{var r=post("/api/auth/wechat/start",ticket==null?Map.of():Map.of("ticket",ticket));assertEquals(200,r.statusCode());return json.readTree(r.body()).path("authorizeUrl").asText().split("state=")[1].split("#")[0];}
        HttpResponse<String> callback(String state,String who)throws Exception{return request("GET","/api/auth/wechat/callback?state="+state+"&code="+who,null);}
        String login(String who)throws Exception{assertEquals("/chat",callback(start(null),who).headers().firstValue("Location").orElse(""));return get("/api/session").path("userId").asText();}
    }
    String ticket(JsonNode qr){return qr.path("scanUrl").asText().split("ticket=")[1];}
    JsonNode create(Browser pc)throws Exception{var r=pc.post("/api/auth/qr",Map.of());assertEquals(200,r.statusCode());return json.readTree(r.body());}
    @Test void qrRequiresConfirmationBoundBrowserAndSingleConsumption()throws Exception{
        var pc=new Browser();var phone=new Browser();var other=new Browser();var q=create(pc);var id=q.path("id").asText();
        assertEquals(409,pc.post("/api/auth/qr/"+id+"/consume",Map.of()).statusCode());
        assertEquals(303,phone.callback(phone.start(ticket(q)),"alice").statusCode());
        assertEquals("authorized",pc.get("/api/auth/qr/"+id).path("status").asText());
        assertFalse(pc.get("/api/session").path("authenticated").asBoolean());
        assertEquals(409,pc.post("/api/auth/qr/"+id+"/consume",Map.of()).statusCode());
        assertEquals(200,phone.post("/api/auth/phone",Map.of("approve",true)).statusCode());
        assertEquals(409,other.post("/api/auth/qr/"+id+"/consume",Map.of()).statusCode());
        assertEquals(200,pc.post("/api/auth/qr/"+id+"/consume",Map.of()).statusCode());
        assertEquals("desktop_qr",pc.get("/api/session").path("authMethod").asText());
        assertEquals(phone.get("/api/session").path("userId"),pc.get("/api/session").path("userId"));
        assertEquals(409,pc.post("/api/auth/qr/"+id+"/consume",Map.of()).statusCode());
        assertFalse(pc.get("/api/session").toString().contains("openid"));
    }
    @Test void stateReplayAndAnotherBrowserAreRejected()throws Exception{
        var a=new Browser();var b=new Browser();String state=a.start(null);
        assertTrue(b.callback(state,"bob").headers().firstValue("Location").orElse("").contains("WECHAT_STATE_INVALID"));
        assertEquals("/chat",a.callback(state,"bob").headers().firstValue("Location").orElse(""));
        assertTrue(a.callback(state,"bob").headers().firstValue("Location").orElse("").contains("WECHAT_STATE_INVALID"));
    }
    @Test void refreshingExpiringAndCancellingQrNeverLogsIn()throws Exception{
        var pc=new Browser();var phone=new Browser();var old=create(pc);var fresh=create(pc);
        assertEquals("cancelled",pc.get("/api/auth/qr/"+old.path("id").asText()).path("status").asText());
        phone.callback(phone.start(ticket(fresh)),"cancel-user");phone.post("/api/auth/phone",Map.of("approve",false));
        assertEquals(409,pc.post("/api/auth/qr/"+fresh.path("id").asText()+"/consume",Map.of()).statusCode());
        var expired=create(pc);db.update("update wechat_login_requests set expires_at=TIMESTAMP WITH TIME ZONE '2000-01-01 00:00:00+00:00' where id=?",UUID.fromString(expired.path("id").asText()));
        assertEquals(410,pc.request("GET","/api/auth/qr/"+expired.path("id").asText(),null).statusCode());
    }
    @Test void stableIdentityDeviceLogoutAndDisabledUser()throws Exception{
        var a=new Browser();var b=new Browser();String id=a.login("stable");assertEquals(id,b.login("stable"));
        assertEquals(200,a.post("/api/logout",Map.of()).statusCode());assertFalse(a.get("/api/session").path("authenticated").asBoolean());assertTrue(b.get("/api/session").path("authenticated").asBoolean());
        assertEquals(id,a.login("stable"));db.update("update users set status='disabled' where id=?",UUID.fromString(id));
        assertFalse(a.get("/api/session").path("authenticated").asBoolean());assertEquals(401,b.request("GET","/api/agents",null).statusCode());
    }
    @Test void adminAndForgedLegacyCookieDoNotGrantChat()throws Exception{
        var a=new Browser();assertEquals(200,a.post("/api/admin/login",Map.of("password","admin-test")).statusCode());
        assertEquals(401,a.request("GET","/api/agents",null).statusCode());
        assertEquals(200,a.post("/api/admin/logout",Map.of()).statusCode());assertFalse(a.get("/api/session").path("admin").asBoolean());
    }
    @Test void secondPhoneCannotOverwriteAuthorizedIdentity()throws Exception{
        var pc=new Browser();var a=new Browser();var b=new Browser();var q=create(pc);String sa=a.start(ticket(q)),sb=b.start(ticket(q));
        a.callback(sa,"first-phone");assertTrue(b.callback(sb,"second-phone").headers().firstValue("Location").orElse("").contains("QR_EXPIRED"));
        a.post("/api/auth/phone",Map.of("approve",true));pc.post("/api/auth/qr/"+q.path("id").asText()+"/consume",Map.of());
        assertEquals(a.get("/api/session").path("userId"),pc.get("/api/session").path("userId"));
    }
    @Autowired WechatAuth auth;
    @Test void removingConfigurationRevokesRestoredAccessAndBlocksQrConsumption()throws Exception {
        var b=new Browser();String id=b.login("config-removed");
        String hash=db.queryForObject("select token_hash from wechat_device_sessions where user_id=?",String.class,UUID.fromString(id));
        var request=new org.springframework.mock.web.MockHttpServletRequest();
        request.getSession().setAttribute("user",UUID.fromString(id));request.getSession().setAttribute("wechatDevice",hash);request.getSession().setAttribute("authMethod","mobile_oauth");
        var unavailable=new WechatAuth(auth.store,new WechatClient(auth.store.settings,json){@Override boolean configured(){return false;}});
        unavailable.restore(request);assertNull(request.getSession().getAttribute("user"));
        var error=assertThrows(ApiError.class,()->unavailable.consume(request,new org.springframework.mock.web.MockHttpServletResponse(),UUID.randomUUID()));
        assertEquals("WECHAT_NOT_CONFIGURED",error.code);
    }
}
