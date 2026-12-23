package com.getjobs.application.controller;

import com.getjobs.application.service.JobSearchPreferencesService;
import com.getjobs.worker.service.JobSearchCriteria;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.net.URI;
import java.util.*;

@RestController @RequestMapping("/api/job-search/preferences")
public class JobSearchPreferencesController {
    private final JobSearchPreferencesService service;
    public JobSearchPreferencesController(JobSearchPreferencesService service){this.service=service;}
    public record Save(int revision,JobSearchCriteria criteria){}
    public record Apply(int revision,List<String> platforms){}
    @GetMapping public ResponseEntity<JobSearchPreferencesService.Saved> current(HttpServletRequest request){requireLocal(request);return noStore(service.current());}
    @PutMapping public ResponseEntity<JobSearchPreferencesService.Saved> save(@RequestBody Save input,HttpServletRequest request){requireLocal(request);if(input.criteria()==null)throw new IllegalArgumentException("请填写求职条件。");return noStore(service.save(input.revision(),input.criteria()));}
    @PostMapping("/apply") public ResponseEntity<JobSearchPreferencesService.Saved> apply(@RequestBody Apply input,HttpServletRequest request){requireLocal(request);return noStore(service.apply(input.revision(),input.platforms()));}
    private static void requireLocal(HttpServletRequest request){
        if(!"1".equals(request.getHeader("X-GetJobs-Preferences"))||"cross-site".equals(request.getHeader("Sec-Fetch-Site"))
                ||!Set.of("127.0.0.1","::1","0:0:0:0:0:0:0:1").contains(request.getRemoteAddr()))throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        String origin=request.getHeader("Origin");if(origin!=null){try{if(!Set.of("localhost","127.0.0.1","[::1]","::1").contains(URI.create(origin).getHost()))throw new ResponseStatusException(HttpStatus.FORBIDDEN);}catch(IllegalArgumentException e){throw new ResponseStatusException(HttpStatus.FORBIDDEN);}}
    }
    private static <T>ResponseEntity<T> noStore(T value){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);}
    @ExceptionHandler({IllegalArgumentException.class,IllegalStateException.class}) public ResponseEntity<Map<String,String>> invalid(RuntimeException error){return ResponseEntity.status(error instanceof IllegalStateException?HttpStatus.CONFLICT:HttpStatus.BAD_REQUEST).cacheControl(CacheControl.noStore()).body(Map.of("message",error.getMessage()));}
}
