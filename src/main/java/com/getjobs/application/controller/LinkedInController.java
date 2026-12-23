package com.getjobs.application.controller;

import com.getjobs.worker.linkedin.*;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import java.net.URI;

@RestController
@RequestMapping("/api/linkedin")
public class LinkedInController {
    private final LinkedInStore store;
    private final LinkedInJobService worker;
    public record Confirmation(String jobId) {}
    public record Reconciliation(boolean submitted) {}
    public LinkedInController(LinkedInStore store, LinkedInJobService worker) { this.store = store; this.worker = worker; }
    @ModelAttribute public void localOrigin(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        String origin = request.getHeader("Origin");
        if (origin != null) {
            String host;
            try { host = Objects.toString(URI.create(origin).getHost(), ""); }
            catch (IllegalArgumentException e) { host = ""; }
            if (!Set.of("127.0.0.1", "localhost", "[::1]", "::1").contains(host))
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "领英接口仅允许本机应用访问");
        }
    }
    @GetMapping("/config") public LinkedInStore.Settings config() { return store.settings(); }
    @PutMapping("/config") public LinkedInStore.Settings save(@RequestBody LinkedInStore.Settings settings) { return worker.save(settings); }
    @GetMapping("/status") public Map<String, Object> status() { return worker.status(); }
    @GetMapping("/history") public List<LinkedInStore.Application> history() { return store.history(); }
    @PostMapping("/login") public Map<String, Object> login() { worker.login(false); return worker.status(); }
    @PostMapping("/login/check") public Map<String, Object> check() { worker.login(true); return worker.status(); }
    @PostMapping("/start") public Map<String, Object> start() { worker.start(); return worker.status(); }
    @PostMapping("/pause") public Map<String, Object> pause() { worker.pause(); return worker.status(); }
    @PostMapping("/resume") public Map<String, Object> resume() { worker.resume(); return worker.status(); }
    @PostMapping("/confirm") public Map<String, Object> confirm(@RequestBody Confirmation input) { worker.confirm(input.jobId()); return worker.status(); }
    @PostMapping("/skip") public Map<String, Object> skip() { worker.skip(); return worker.status(); }
    @PostMapping("/stop") public Map<String, Object> stop() { worker.stop(); return worker.status(); }
    @PostMapping(value="/resume-file", consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public LinkedInStore.Resume upload(@RequestParam("file") MultipartFile file) { return worker.upload(file); }
    @PostMapping("/history/{jobId}/reconcile") public Map<String, Object> reconcile(@PathVariable String jobId, @RequestBody Reconciliation input) {
        worker.reconcile(jobId, input.submitted()); return worker.status();
    }
    @ExceptionHandler(ResponseStatusException.class) public ResponseEntity<Map<String, String>> invalid(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).body(Map.of("message", Objects.toString(error.getReason(), "请求失败")));
    }
}
