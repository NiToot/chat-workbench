package org.example.workbench;

import jakarta.servlet.http.*;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
class GuestController {
    final GuestTrial trial;final SessionController sessions;
    GuestController(GuestTrial trial,SessionController sessions){this.trial=trial;this.sessions=sessions;}
    @PostMapping("/api/auth/guest") Map<String,Object> enter(HttpServletRequest r,HttpServletResponse p){trial.enter(r,p);return sessions.session(r);}
    @GetMapping("/api/admin/guest-trial") Map<String,Object> config(HttpServletRequest r){Security.admin(r);return trial.configuration();}
    @PutMapping("/api/admin/guest-trial") Map<String,Object> save(@RequestBody GuestTrial.Config input,HttpServletRequest r){Security.admin(r);return trial.configure(input);}
}
