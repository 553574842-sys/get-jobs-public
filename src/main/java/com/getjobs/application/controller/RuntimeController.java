package com.getjobs.application.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

/** Lets local launchers verify the running program and workspace before reusing its session. */
@RestController
public class RuntimeController {
    @GetMapping("/api/runtime")
    public Map<String, String> runtime(HttpServletRequest request) {
        if (!"1".equals(request.getHeader("X-GetJobs-Workspace"))
                || !Set.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1").contains(request.getRemoteAddr()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        Path data = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        return Map.of("dataDirectory", data.toString(), "browserDataDirectory", data.resolve("browser-data").toString(),
                "runtimeId", System.getProperty("getjobs.runtime.id", "development"));
    }
}
