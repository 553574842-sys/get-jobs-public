package com.getjobs.application.controller;

import com.getjobs.application.service.ResumeProfileService;
import com.getjobs.application.service.OnlineExperienceService.Pause;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.net.URI;
import java.util.*;

@RestController @RequestMapping("/api/resumes/profiles")
public class ResumeProfileController {
    private final ResumeProfileService profiles;
    public ResumeProfileController(ResumeProfileService profiles){this.profiles=profiles;}
    public record Create(String documentId,int sourceRevision,List<ResumeProfileService.Draft> items){}
    public record Update(int revision,List<ResumeProfileService.Edit> entries){}
    @GetMapping public ResponseEntity<List<ResumeProfileService.Profile>> list(HttpServletRequest request){requireLocal(request);return noStore(profiles.list());}
    @GetMapping("/{id}") public ResponseEntity<ResumeProfileService.Profile> get(@PathVariable String id,HttpServletRequest request){requireLocal(request);return noStore(profiles.get(id));}
    @PostMapping public ResponseEntity<ResumeProfileService.Profile> create(@RequestBody Create input,HttpServletRequest request){requireLocal(request);return noStore(profiles.loadOrCreate(input.documentId(),input.sourceRevision(),input.items()));}
    @PutMapping("/{id}") public ResponseEntity<ResumeProfileService.Profile> update(@PathVariable String id,@RequestBody Update input,HttpServletRequest request){requireLocal(request);return noStore(profiles.update(id,input.revision(),input.entries()));}
    private static void requireLocal(HttpServletRequest request){
        if(!"1".equals(request.getHeader("X-GetJobs-Online-Experience"))||"cross-site".equals(request.getHeader("Sec-Fetch-Site"))||!Set.of("127.0.0.1","::1","0:0:0:0:0:0:0:1").contains(request.getRemoteAddr()))throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        String origin=request.getHeader("Origin");if(origin!=null){try{if(!Set.of("localhost","127.0.0.1","[::1]","::1").contains(URI.create(origin).getHost()))throw new ResponseStatusException(HttpStatus.FORBIDDEN);}catch(IllegalArgumentException e){throw new ResponseStatusException(HttpStatus.FORBIDDEN);}}
    }
    private static <T>ResponseEntity<T> noStore(T value){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);}
    @ExceptionHandler({IllegalArgumentException.class,Pause.class}) public ResponseEntity<Map<String,String>> invalid(RuntimeException error){return ResponseEntity.status(error instanceof Pause?HttpStatus.CONFLICT:HttpStatus.BAD_REQUEST).cacheControl(CacheControl.noStore()).body(Map.of("message",error.getMessage()));}
}
