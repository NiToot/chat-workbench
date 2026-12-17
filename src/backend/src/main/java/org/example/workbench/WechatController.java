package org.example.workbench;

import jakarta.servlet.http.*;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import java.io.IOException;

@RestController
class WechatController {
    final WechatAuth auth;
    WechatController(WechatAuth auth){this.auth=auth;}
    record Start(String ticket){} record Decision(Boolean approve){}
    @PostMapping("/api/auth/wechat/start") Map<String,Object> start(@RequestBody Start body,HttpServletRequest r,HttpServletResponse p){return Map.of("authorizeUrl",auth.start(r,p,body.ticket()));}
    @GetMapping("/api/auth/wechat/callback") void callback(@RequestParam(required=false) String state,@RequestParam(required=false) String code,HttpServletRequest r,HttpServletResponse p)throws IOException {
        String target;try{target=auth.callback(r,p,state,code);}catch(ApiError e){target="/chat?wechatError="+e.code;}
        p.setStatus(303);p.setHeader("Location",target);
    }
    @PostMapping("/api/auth/qr") Map<String,Object> create(HttpServletRequest r){return auth.createQr(r);}
    @GetMapping("/api/auth/qr/{id}") Map<String,Object> status(@PathVariable UUID id,HttpServletRequest r){return auth.status(r,id);}
    @PostMapping("/api/auth/qr/{id}/consume") Map<String,Object> consume(@PathVariable UUID id,HttpServletRequest r,HttpServletResponse p){auth.consume(r,p,id);return Map.of("ok",true);}
    @GetMapping("/api/auth/phone") Map<String,Object> phone(@RequestParam(required=false) String ticket,HttpServletRequest r){return ticket==null?auth.pendingPhone(r):auth.phoneInfo(ticket);}
    @PostMapping("/api/auth/phone") Map<String,Object> decide(@RequestBody Decision body,HttpServletRequest r){ApiError.require(body.approve()!=null,400,"INVALID_INPUT");auth.decide(r,body.approve());return Map.of("ok",true);}
}
