package com.getjobs.application.controller;

import com.getjobs.application.service.OnlineExperienceService;
import com.getjobs.application.service.OnlineExperienceService.*;
import com.getjobs.worker.online.OnlineResumePortal;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/resumes/online-experience")
public class OnlineExperienceController {
    private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]", "::1");
    private final OnlineExperienceService service;
    private final com.getjobs.application.service.OnlineExperienceBatchService batches;

    public OnlineExperienceController(OnlineExperienceService service, com.getjobs.application.service.OnlineExperienceBatchService batches) {
        this.service = service; this.batches = batches;
    }

    public record Selection(String platform, List<Input> entries) {}
    public record Connect(String platform) {}
    public record Command(String token, int index) {}
    public record StartBatch(String token) {}
    public record PreflightRequest(List<com.getjobs.application.service.OnlineExperiencePreflight.Selection> selections) {}

    @PostMapping("/preflight")
    public ResponseEntity<com.getjobs.application.service.OnlineExperiencePreflight.Report> preflight(
            @RequestBody PreflightRequest input,HttpServletRequest request){
        requireLocal(request);
        if(input.selections()==null||input.selections().isEmpty()||input.selections().size()>4
                ||input.selections().stream().anyMatch(s->s==null||s.entries()==null||s.entries().isEmpty()||s.entries().size()>20)
                ||input.selections().stream().map(com.getjobs.application.service.OnlineExperiencePreflight.Selection::platform).distinct().count()!=input.selections().size())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请选择 1–4 个不同平台，每个平台 1–20 条经历。");
        var results=new java.util.ArrayList<com.getjobs.application.service.OnlineExperiencePreflight.PlatformResult>();
        for(var selection:input.selections()){
            Preview preview;
            try{batches.ensureAvailable(selection.platform());preview=service.preview(selection.platform(),selection.entries());}
            catch(ResponseStatusException e){preview=new Preview("busy",e.getReason(),null,List.of(),List.of(),null);}
            results.add(new com.getjobs.application.service.OnlineExperiencePreflight.PlatformResult(selection.platform(),preview));
        }
        return noStore(com.getjobs.application.service.OnlineExperiencePreflight.collect(input.selections(),results));
    }

    @GetMapping("/tasks")
    public ResponseEntity<List<com.getjobs.application.service.OnlineExperienceBatchService.TaskView>> tasks(HttpServletRequest request) {
        requireLocal(request); return noStore(batches.list());
    }
    @GetMapping("/tasks/{id}")
    public ResponseEntity<com.getjobs.application.service.OnlineExperienceBatchService.TaskView> task(@PathVariable String id, HttpServletRequest request) {
        requireLocal(request); return noStore(batches.get(id));
    }
    @PostMapping("/tasks")
    public ResponseEntity<com.getjobs.application.service.OnlineExperienceBatchService.TaskView> start(@RequestBody StartBatch input, HttpServletRequest request) {
        requireLocal(request); return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).body(batches.create(input.token()));
    }
    @PostMapping("/tasks/{id}/{action}")
    public ResponseEntity<com.getjobs.application.service.OnlineExperienceBatchService.TaskView> taskCommand(
            @PathVariable String id, @PathVariable String action, HttpServletRequest request) {
        requireLocal(request); return noStore(batches.command(id, action));
    }

    @GetMapping("/platforms")
    public List<Platform> platforms() { return service.platforms(); }

    @PostMapping("/connect")
    public ResponseEntity<OnlineResumePortal.Connection> connect(@RequestBody Connect selection, HttpServletRequest request) {
        requireLocal(request);
        batches.ensureAvailable(selection.platform());
        return noStore(service.connect(selection.platform()));
    }

    @PostMapping("/preview")
    public ResponseEntity<Preview> preview(@RequestBody Selection selection, HttpServletRequest request) {
        requireLocal(request);
        batches.ensureAvailable(selection.platform());
        return noStore(service.preview(selection.platform(), selection.entries()));
    }

    @PostMapping("/{action}")
    public ResponseEntity<Step> change(@PathVariable String action, @RequestBody Command command, HttpServletRequest request) {
        requireLocal(request);
        return noStore(switch (action) {
            case "stage" -> service.stage(command.token(), command.index());
            case "recheck" -> service.recheck(command.token(), command.index());
            case "save" -> service.save(command.token(), command.index());
            case "cancel" -> service.cancel(command.token());
            default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未知的在线经历操作。");
        });
    }

    private static void requireLocal(HttpServletRequest request) {
        String origin = request.getHeader("Origin");
        String fetchSite = request.getHeader("Sec-Fetch-Site");
        if (!"1".equals(request.getHeader("X-GetJobs-Online-Experience")) || "cross-site".equals(fetchSite)
                || origin != null && !localOrigin(origin)
                || !LOOPBACK.contains(request.getServerName())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "请在本机 Get Jobs 中操作招聘网站。");
        }
    }

    private static boolean localOrigin(String origin) {
        try {
            URI uri = URI.create(origin);
            return uri.getHost() != null && LOOPBACK.contains(uri.getHost())
                    && ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()));
        } catch (IllegalArgumentException error) { return false; }
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> failed(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).cacheControl(CacheControl.noStore())
                .body(Map.of("message", error.getReason() == null ? "在线经历操作失败。" : error.getReason()));
    }

    private static <T> ResponseEntity<T> noStore(T value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
    }
}
