package com.getjobs.application.controller;

import com.getjobs.application.service.ResumeService;
import com.getjobs.application.service.ResumeFileService;
import com.getjobs.application.service.ResumePdfService;
import com.getjobs.application.service.ResumeProjectPlan;
import com.getjobs.application.service.ResumeProjectQuality;
import com.getjobs.application.service.ResumeDeliveryService;
import com.getjobs.application.service.ResumeTemplates;
import com.getjobs.application.service.ResumeResearchCase;
import com.getjobs.application.service.ResumeReferenceAnalysis;
import com.getjobs.application.service.ResumeExperienceWorkflow;
import com.getjobs.application.service.ResumeRoleProfile;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriUtils;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import jakarta.servlet.http.HttpServletResponse;

@RestController
@RequestMapping("/api/resumes")
@CrossOrigin(origins = "*")
public class ResumeController {
    private final ResumeService resumes;
    private final ResumeFileService files;
    private final ResumePdfService pdf;
    private final ResumeDeliveryService delivery;
    private final ResumeResearchCase researchCase;
    private final ResumeReferenceAnalysis referenceAnalysis;
    private final ResumeExperienceWorkflow experienceWorkflow;

    public record SaveDocument(String title, String content, int revision, ResumePdfService.Layout layout) {}
    public record CheckProjects(String content) {}
    public record Analyze(String documentId, int revision, String jobTitle, String jobDescription, boolean planning) {}
    public record Decision(String decision, int revision, boolean factsConfirmed) {}
    public record SelectProjects(int revision, List<ResumeProjectPlan.Choice> choices, boolean educationFirst) {}
    public record SaveVersion(String title, int revision) {}
    public record DeliveryDocument(int revision, ResumePdfService.Layout layout) {}
    public record ActivateDelivery(String token) {}
    public record ResearchCase(String markdown, String jobDescription) {}
    public record EditResearchDraft(String id, int revision, String body) {}
    public record ExperiencePdf(String title, String markdown, String experience) {}
    public record ResearchResume(String draftId, int revision, String sourceId, int sourceRevision, List<Integer> items) {}

    public ResumeController(ResumeService resumes, ResumeFileService files, ResumePdfService pdf, ResumeDeliveryService delivery,
                            ResumeResearchCase researchCase, ResumeReferenceAnalysis referenceAnalysis,
                            ResumeExperienceWorkflow experienceWorkflow) {
        this.resumes = resumes;
        this.files = files;
        this.pdf = pdf;
        this.delivery = delivery;
        this.researchCase = researchCase;
        this.referenceAnalysis = referenceAnalysis;
        this.experienceWorkflow = experienceWorkflow;
    }

    @ModelAttribute
    public void noCache(HttpServletResponse response) { response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store"); }

    @GetMapping public ResumeService.Workspace workspace() { return resumes.workspace(); }
    @GetMapping("/templates") public List<ResumeTemplates.Template> templates() { return ResumeTemplates.all(); }
    @PostMapping("/research-case") public ResumeService.ResearchDraft researchCase(@RequestBody ResearchCase request,
            @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin) {
        if (origin != null && !origin.matches("https?://(?:localhost|127\\.0\\.0\\.1|\\[::1\\])(?::\\d+)?"))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "请从本机简历工作台生成研究案例");
        var draft = researchCase.generate(request.markdown(), request.jobDescription());
        return resumes.saveResearchDraft(request.markdown(), request.jobDescription(), draft);
    }

    @GetMapping("/research-draft") public ResponseEntity<ResumeService.ResearchDraft> researchDraft(
            @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin) {
        requireLocalExperienceOrigin(origin);
        return resumes.researchDraft().map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PutMapping("/research-draft") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void editResearchDraft(@RequestBody EditResearchDraft request,
            @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin) {
        requireLocalExperienceOrigin(origin);
        resumes.editResearchDraft(request.id(), request.revision(), request.body());
    }
    @PostMapping("/research-draft/resume")
    public ResumeService.Document researchResume(@RequestBody ResearchResume request,
            @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin) {
        requireLocalExperienceOrigin(origin);
        return resumes.researchResume(request.draftId(), request.revision(), request.sourceId(), request.sourceRevision(), request.items());
    }
    @PostMapping(value = "/experience/research", produces = "text/plain;charset=UTF-8")
    public String researchExperience(@RequestBody ResumeExperienceWorkflow.Search request,
            @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin) {
        requireLocalExperienceOrigin(origin);
        return experienceWorkflow.search(request);
    }
    @PostMapping("/experience/research/jobs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, UUID> startExperienceResearch(@RequestBody ResumeExperienceWorkflow.Search request,
            @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin) {
        requireLocalExperienceOrigin(origin);
        return Map.of("id", experienceWorkflow.startResearch(request));
    }
    @GetMapping("/experience/research/jobs/{id}")
    public ResumeExperienceWorkflow.ResearchJob experienceResearchStatus(@PathVariable UUID id,
            @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin) {
        requireLocalExperienceOrigin(origin);
        return experienceWorkflow.researchStatus(id);
    }
    @PostMapping(value = "/experience/draft", produces = "text/plain;charset=UTF-8")
    public String draftExperience(@RequestBody ResumeExperienceWorkflow.Draft request,
            @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin) {
        requireLocalExperienceOrigin(origin);
        return experienceWorkflow.draft(request);
    }
    @PostMapping("/experience/role-profile")
    public ResumeRoleProfile.Profile experienceRoleProfile(@RequestBody ResumeExperienceWorkflow.Role request,
            @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin) {
        requireLocalExperienceOrigin(origin);
        return experienceWorkflow.profile(request);
    }
    @PostMapping("/experience/pdf")
    public ResponseEntity<byte[]> experiencePdf(@RequestBody ExperiencePdf request,
            @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin) {
        requireLocalExperienceOrigin(origin);
        if (request.title() == null || request.title().isBlank() || request.title().length() > 120
                || request.markdown() == null || request.markdown().isBlank() || request.markdown().length() > ResumeService.MAX_TEXT)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请先生成有效的简历草稿");
        String content = experienceWorkflow.validatedPdfContent(request.markdown(), request.experience());
        return resumePdfDownload(request.title(), pdf.renderExperience(request.title(), content));
    }
    private static void requireLocalExperienceOrigin(String origin) {
        if (origin != null && !origin.matches("https?://(?:localhost|127\\.0\\.0\\.1|\\[::1\\])(?::\\d+)?"))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "请从本机简历工作台使用岗位研究与简历");
    }
    @GetMapping("/model-status") public Map<String, Boolean> modelStatus() { return Map.of("configured", resumes.modelConfigured()); }
    @PostMapping("/project-quality") public ResumeProjectQuality.Report projectQuality(@RequestBody CheckProjects request) {
        if (request.content() == null || request.content().length() > ResumeService.MAX_TEXT)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请提供 50,000 字符以内的简历正文");
        return ResumeProjectQuality.inspect(request.content());
    }
    @GetMapping("/delivery-image") public Map<String, Object> currentDelivery() { return delivery.current(); }
    @GetMapping("/documents/{id}/layout") public ResumePdfService.Layout layout(@PathVariable String id) { return resumes.layout(id); }
    @PutMapping("/documents/{id}/layout") public ResumePdfService.Layout saveLayout(@PathVariable String id, @RequestBody ResumePdfService.Layout layout) { return resumes.saveLayout(id, layout); }
    @PostMapping("/documents") public ResumeService.Document create(@RequestBody SaveDocument request) {
        return resumes.create(request.title(), request.content());
    }
    @PostMapping("/documents/{id}/timeline-version")
    public ResumeService.Document timelineVersion(@PathVariable String id, @RequestBody SaveDocument request) {
        return resumes.saveTimelineVersion(id, request.revision(), request.title(), request.content());
    }
    @PutMapping("/documents/{id}") public ResumeService.Document update(@PathVariable String id, @RequestBody SaveDocument request) {
        return resumes.update(id, request.title(), request.content(), request.revision());
    }
    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResumeFileService.Imported extract(@RequestParam("file") MultipartFile file) { return files.inspect(file); }
    @PostMapping(value = "/reference-analysis", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResumeReferenceAnalysis.Report referenceAnalysis(@RequestParam("file") MultipartFile file,
            @RequestParam(name = "useGpt", defaultValue = "false") boolean useGpt,
            @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin) {
        if (useGpt && origin != null && !origin.matches("https?://(?:localhost|127\\.0\\.0\\.1|\\[::1\\])(?::\\d+)?"))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "请从本机简历工作台分析参考简历");
        return referenceAnalysis.inspect(file, useGpt);
    }
    @PostMapping("/reviews") public ResumeService.Review analyze(@RequestBody Analyze request) {
        return resumes.analyze(request.documentId(), request.revision(), request.jobTitle(), request.jobDescription(), request.planning());
    }
    @GetMapping("/reviews/{id}") public ResumeService.Review review(@PathVariable String id) { return resumes.review(id); }
    @PostMapping("/reviews/{id}/project-plan")
    public ResumeService.Review selectProjects(@PathVariable String id, @RequestBody SelectProjects request) {
        return resumes.selectProjects(id, request.revision(), request.choices(), request.educationFirst());
    }
    @PostMapping("/reviews/{id}/suggestions/{suggestionId}")
    public ResumeService.Review decide(@PathVariable String id, @PathVariable int suggestionId, @RequestBody Decision request) {
        return resumes.decide(id, suggestionId, request.decision(), request.revision(), request.factsConfirmed());
    }
    @PostMapping("/reviews/{id}/version") public ResumeService.Document saveVersion(@PathVariable String id, @RequestBody SaveVersion request) {
        return resumes.saveVersion(id, request.title(), request.revision());
    }
    @GetMapping(value = "/documents/{id}/web", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> web(@PathVariable String id) {
        var document = resumes.document(id);
        String workbench = "/resume/?document=" + UriUtils.encodeQueryParam(id, StandardCharsets.UTF_8);
        String download = "/api/resumes/documents/" + UriUtils.encodePathSegment(id, StandardCharsets.UTF_8) + "/pdf";
        return ResponseEntity.ok().contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8))
                .cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .header("Referrer-Policy", "no-referrer")
                .header("X-Robots-Tag", "noindex, nofollow, noarchive")
                .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; img-src data:; frame-ancestors 'none'; base-uri 'none'")
                .body(pdf.webPage(document.title(), document.content(), resumes.layout(id), workbench, download));
    }

    @GetMapping("/documents/{id}/pdf") public ResponseEntity<byte[]> pdf(@PathVariable String id,
            @RequestParam(required = false) String template,
            @RequestParam(required = false) Double fontSize,
            @RequestParam(required = false) Double lineHeight) {
        ResumeService.Document document = resumes.document(id);
        ResumePdfService.Layout saved = resumes.layout(id);
        var layout = new ResumePdfService.Layout(template == null ? saved.template() : template,
                fontSize == null ? saved.fontSize() : fontSize, lineHeight == null ? saved.lineHeight() : lineHeight, saved.photo());
        return resumePdfDownload(document.title(), pdf.render(document.title(), document.content(), layout));
    }

    private ResponseEntity<byte[]> resumePdfDownload(String title, byte[] content) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(title.replaceAll("[\\r\\n\\\\/:*?\"<>|]", "_") + ".pdf", StandardCharsets.UTF_8).build().toString())
                .cacheControl(CacheControl.noStore()).body(content);
    }

    @PostMapping("/preview") public ResumePdfService.Preview preview(@RequestBody SaveDocument request) {
        if (request.title() == null || request.title().isBlank() || request.title().length() > 120
                || request.content() == null || request.content().isBlank() || request.content().length() > ResumeService.MAX_TEXT)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请提供有效的简历名称和正文");
        return pdf.preview(request.title(), request.content(), request.layout());
    }

    @PostMapping("/documents/{id}/delivery-preview")
    public ResumeDeliveryService.Preview deliveryPreview(@PathVariable String id, @RequestBody DeliveryDocument request) {
        return delivery.previewDocument(id, request.revision(), request.layout() == null ? resumes.layout(id) : request.layout());
    }

    @PostMapping(value = "/delivery-preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResumeDeliveryService.Preview deliveryFile(@RequestParam("file") MultipartFile file) throws java.io.IOException {
        return delivery.previewFile(file);
    }

    @PostMapping("/delivery-image") public Map<String, Object> activateDelivery(@RequestBody ActivateDelivery request) throws java.io.IOException {
        return delivery.activate(request.token());
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> invalid(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).cacheControl(CacheControl.noStore())
                .body(Map.of("message", error.getReason() == null ? "请求失败，请重试" : error.getReason()));
    }
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, String>> tooLarge() {
        return ResponseEntity.status(413).body(Map.of("message", "请选择 5 MB 以内的简历文件"));
    }
}
