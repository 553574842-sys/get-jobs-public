package com.getjobs.application.controller;

import com.getjobs.application.service.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/resumes")
@CrossOrigin(origins = "*")
public class ResumeArtifactController {
    public record Confirm(int revision, ResumePdfService.Layout layout) {}
    public record Validate(String title, String markdown, String experience) {}
    private final ResumeArtifactService files;
    private final ResumePdfService pdf;
    private final ResumeDeliveryService delivery;
    private final ResumeExperienceWorkflow experience;
    public ResumeArtifactController(ResumeArtifactService files, ResumePdfService pdf, ResumeDeliveryService delivery, ResumeExperienceWorkflow experience) {
        this.files = files; this.pdf = pdf; this.delivery = delivery; this.experience = experience;
    }
    @ModelAttribute public void noCache(HttpServletResponse response) { response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store"); }
    @GetMapping("/artifacts") public List<ResumeArtifactService.Artifact> list() { return files.list(); }
    @GetMapping("/artifacts/{id}") public ResumeArtifactService.Artifact get(@PathVariable String id) { return files.get(id); }
    @PostMapping("/documents/{id}/artifact") public ResumeArtifactService.Artifact confirm(@PathVariable String id, @RequestBody Confirm input) { return files.fromDocument(id, input.revision(), input.layout()); }
    @PostMapping(value="/artifacts", consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResumeArtifactService.Artifact upload(@RequestParam("file") MultipartFile file, @RequestParam(defaultValue="PDF") String source) throws java.io.IOException {
        return files.upload(file.getOriginalFilename(), file.getBytes(), source);
    }
    @GetMapping("/artifacts/{id}/pdf") public ResponseEntity<byte[]> download(@PathVariable String id) {
        var file = files.get(id);
        String name = file.title().toLowerCase().endsWith(".pdf") ? file.title() : file.title() + ".pdf";
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).header(HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.inline().filename(name, StandardCharsets.UTF_8).build().toString()).body(files.bytes(id));
    }
    @GetMapping("/artifacts/{id}/preview") public ResumePdfService.Preview preview(@PathVariable String id) { return pdf.previewBytes(files.bytes(id)); }
    @PostMapping("/artifacts/{id}/delivery-preview") public ResumeDeliveryService.Preview boss(@PathVariable String id) { return delivery.previewPdfBytes(files.get(id).title(), files.bytes(id)); }
    @PostMapping("/experience/validate") public Map<String,String> validate(@RequestBody Validate input) {
        if (input.markdown() == null || input.markdown().isBlank() || input.markdown().length() > ResumeService.MAX_TEXT)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请先生成并核对有效的经历正文");
        return Map.of("content", experience.validatedPdfContent(input.markdown(), input.experience()));
    }
    @ExceptionHandler(ResponseStatusException.class) public ResponseEntity<Map<String,String>> invalid(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).body(Map.of("message", error.getReason() == null ? "文件处理失败" : error.getReason()));
    }
}
