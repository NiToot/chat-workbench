package org.example.workbench;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.net.*;
import java.net.http.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={"spring.profiles.active=local","spring.datasource.url=jdbc:h2:mem:wechatgate;MODE=PostgreSQL;DB_CLOSE_DELAY=-1","app.origin=http://127.0.0.1:5173"})
class WechatGateTest {
    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @DynamicPropertySource static void settings(DynamicPropertyRegistry r){var encoder=new BCryptPasswordEncoder(4);r.add("app.admin-hash",()->encoder.encode("admin-test"));r.add("app.access-hash",()->encoder.encode("access-test"));}
    @Test void anonymousAccessCodeCannotCreateChatIdentity()throws Exception{
        var client=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).build();
        var base="http://127.0.0.1:"+port;
        var session=json.readTree(client.send(HttpRequest.newBuilder(URI.create(base+"/api/session")).GET().build(),HttpResponse.BodyHandlers.ofString()).body());
        var response=client.send(HttpRequest.newBuilder(URI.create(base+"/api/session")).header("Origin","http://127.0.0.1:5173").header("X-CSRF-Token",session.get("csrfToken").asText()).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString("{\"accessCode\":\"access-test\"}")).build(),HttpResponse.BodyHandlers.ofString());
        assertEquals(403,response.statusCode());
        assertEquals("WECHAT_LOGIN_REQUIRED",json.readTree(response.body()).get("code").asText());
    }
}
