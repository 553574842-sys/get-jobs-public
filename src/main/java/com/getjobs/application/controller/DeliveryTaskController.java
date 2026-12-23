package com.getjobs.application.controller;

import com.getjobs.worker.service.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.net.URI;
import java.util.*;

@RestController @RequestMapping("/api/delivery/tasks")
public class DeliveryTaskController {
    private final DeliveryTaskStore store;private final List<JobPlatformService> platforms;
    public DeliveryTaskController(DeliveryTaskStore store,List<JobPlatformService> platforms){this.store=store;this.platforms=platforms;}
    @org.springframework.beans.factory.annotation.Autowired private DeliveryAttemptStore attempts;
    public record StandaloneResolution(String platform,String jobId,String action){}
    @GetMapping("/standalone/pending") public ResponseEntity<?> pending(HttpServletRequest request){
        requireLocal(request);return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(attempts.standalonePending());
    }
    @PostMapping("/standalone/resolve") public ResponseEntity<?> resolve(@RequestBody StandaloneResolution r,HttpServletRequest request){
        requireLocal(request);
        try{attempts.resolveStandalone(r.platform(),r.jobId(),r.action());return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(attempts.standalonePending());}
        catch(IllegalArgumentException|IllegalStateException e){return ResponseEntity.status(HttpStatus.CONFLICT).cacheControl(CacheControl.noStore()).body(Map.of("message",e.getMessage()));}
    }
    @GetMapping public ResponseEntity<List<DeliveryTaskStore.Saved>> history(HttpServletRequest request){requireLocal(request);return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(store.history());}
    @PostMapping("/{platform}/stop") public ResponseEntity<Map<String,Object>> stop(@PathVariable String platform,HttpServletRequest request){
        requireLocal(request);var service=platforms.stream().filter(p->p.getPlatformName().equals(platform)).findFirst().orElseThrow(()->new ResponseStatusException(HttpStatus.BAD_REQUEST,"不支持的平台"));
        service.stopDelivery();return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.getStatus());
    }
    private static void requireLocal(HttpServletRequest request){
        if(!"1".equals(request.getHeader("X-GetJobs-Delivery"))||"cross-site".equals(request.getHeader("Sec-Fetch-Site"))||!Set.of("127.0.0.1","::1","0:0:0:0:0:0:0:1").contains(request.getRemoteAddr()))throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        String origin=request.getHeader("Origin");if(origin!=null&&!Set.of("localhost","127.0.0.1","[::1]","::1").contains(URI.create(origin).getHost()))throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
}
