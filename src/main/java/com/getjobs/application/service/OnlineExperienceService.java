package com.getjobs.application.service;

import com.getjobs.worker.boss.BossOnlineExperience;
import com.getjobs.worker.manager.PlaywrightManager;
import com.getjobs.worker.online.Job51OnlineExperience;
import com.getjobs.worker.online.OnlineResumePortal;
import com.getjobs.worker.online.RecruitingOnlineExperience;
import java.text.Normalizer;
import java.time.Instant;
import java.time.YearMonth;
import java.util.*;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

@Service
public class OnlineExperienceService {
    public enum Kind { EDUCATION, WORK, INTERNSHIP, PROJECT }
    public enum Action { ADD, UPDATE, UNCHANGED, BLOCKED }
    public record Platform(String id, String name, String status, String message, String url) {}
    public record Entry(Kind kind, String name, String role, String start, String end, String description,
                        String achievement, String industry, boolean simulated, String degree, String major, String educationType) {
        public Entry(Kind kind, String name, String role, String start, String end, String description,
                     String achievement, String industry, boolean simulated) {
            this(kind, name, role, start, end, description, achievement, industry, simulated, "", "", "");
        }
        public Entry {
            name = value(name);
            role = value(role);
            start = cleanMonth(value(start));
            end = cleanMonth(value(end));
            description = value(description);
            achievement = value(achievement);
            industry = value(industry);
            degree = value(degree); major = value(major); educationType = value(educationType);
            simulated = simulated || SIMULATION.matcher(name + "\n" + role + "\n" + description).find();
        }
    }
    public record SourceRef(String documentId, Integer revision, String entryId, int startLine, int endLine,
                            String profileId, Integer profileRevision) {
        public SourceRef(String documentId,Integer revision,String entryId,int startLine,int endLine){this(documentId,revision,entryId,startLine,endLine,null,null);}
    }
    public record Input(Entry entry, String targetId, boolean distinctEntry, SourceRef source) {
        public Input(Entry entry, String targetId, boolean distinctEntry) { this(entry, targetId, distinctEntry, null); }
    }
    public record Existing(String id, Entry entry) {}
    public record Change(int index, Action action, Existing before, Entry after, String message, SourceRef source) {
        public Change(int index, Action action, Existing before, Entry after, String message) { this(index, action, before, after, message, null); }
    }
    public record Snapshot(String account, List<Existing> entries, String resumeLabel) {
        public Snapshot(String account, List<Existing> entries) { this(account, entries, account); }
    }
    public record Preview(String status, String message, String token, List<Existing> existing, List<Change> changes,
                          String resumeLabel) {
        Preview(String status, String message, String token, List<Existing> existing, List<Change> changes) {
            this(status, message, token, existing, changes, null);
        }
    }
    public record Step(String status, String message, List<String> fields, String priorIndustry) {}
    public record BatchSelection(String platform, Snapshot snapshot, List<Change> changes) {}
    private record Plan(String token, Snapshot snapshot, List<Change> changes, Instant expires) {}
    private record Staged(Change change, String formState) {}

    public interface Site {
        Snapshot read(boolean refresh);
        default Change nativeChange(Change change){return change;}
        default String unsupported(Change change) { return null; }
        void edit(Change change);
        List<String> missing(Entry expected);
        default String priorIndustry() { return null; }
        default boolean hasOpenForm() { return true; }
        String formState();
        void save();
        default boolean verifyHiddenFields(Existing saved, Entry expected) { return true; }
        default boolean verifyHiddenFields(Existing saved, Entry expected, Existing before) { return verifyHiddenFields(saved, expected); }
        default String verificationState() { return null; }
        default void restoreVerificationState(String state) { }
        void show();
        void close();
    }

    public static class Pause extends RuntimeException {
        private final String status;
        public Pause(String status, String message) { super(message); this.status = status; }
        public String status() { return status; }
    }

    private static final Pattern MONTH = Pattern.compile("[1-9]\\d{3}-(?:0[1-9]|1[0-2])");
    private static final Pattern SIMULATION = Pattern.compile(
            "独立模拟|模拟(?:项目|练习|任职|实习|经历|测算|数据|工作)|合成测试|虚构|示例数据|\\b(?:simulated|fictional)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final List<Platform> PLATFORMS = List.of(
            new Platform("boss", "BOSS直聘", "trial", "支持连续填写、保存后核对与断点续填。", BossOnlineExperience.URL),
            new Platform("liepin", "猎聘", "edit_trial", "已有经历可更新描述，新增和教育表单为试用，字段不明确时需核对。", OnlineResumePortal.LIEPIN_URL),
            new Platform("zhilian", "智联招聘", "edit_trial", "支持描述和实习标记更新，新增和教育表单为试用，字段不明确时需核对。", OnlineResumePortal.ZHILIAN_URL),
            new Platform("51job", "51job", "edit_trial", "四类新增与字段更新试用；教育需要实际年月。", OnlineResumePortal.JOB51_URL),
            new Platform("linkedin", "LinkedIn", "unverified", "登录入口已核对。个人档案经历与项目表单待验证。", "https://www.linkedin.com/login/"));

    private final PlaywrightManager browser;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private ResumeProfileService profiles;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private ResumeNativeBindings bindings;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private org.springframework.beans.factory.ObjectProvider<com.getjobs.worker.service.JobPlatformService> deliveryWorkers;
    private final Workflow workflow;
    private final Workflow job51Workflow;
    private final Workflow liepinWorkflow;
    private final Workflow zhilianWorkflow;
    private final Map<String, OnlineResumePortal> portals = new HashMap<>();

    public OnlineExperienceService(PlaywrightManager browser) {
        this.browser = browser;
        this.workflow = new Workflow(() -> new BossOnlineExperience(browser.newOnlineResumePage()));
        this.job51Workflow = new Workflow(() -> new com.getjobs.worker.online.Job51FullOnlineExperience(portal(portalPlatform("51job"))),
                OnlineExperienceService::job51Changes, "51job", "四类经历填写试用。教育需实际年月，项目角色和业绩并入描述；教育不设独立经历描述栏。");
        this.liepinWorkflow = new Workflow(() -> new RecruitingOnlineExperience(portal(portalPlatform("liepin")), true),
                OnlineExperienceService::liepinDescriptionChanges, "猎聘", "已有工作或实习仅更新职责业绩，已有项目仅更新项目描述。");
        this.zhilianWorkflow = new Workflow(() -> new RecruitingOnlineExperience(portal(portalPlatform("zhilian")), false),
                OnlineExperienceService::zhilianDescriptionChanges, "智联招聘", "已有条目可更新描述。可指定已有工作条目补上实习标记。");
    }

    public List<Platform> platforms() { return PLATFORMS; }

    public Snapshot snapshot(String platform) {
        return browser.callOnPlaywright(() -> {
            browser.ensureReady();
            Workflow current=switch(platform){case "boss"->workflow;case "51job"->job51Workflow;case "liepin"->liepinWorkflow;case "zhilian"->zhilianWorkflow;default->throw new IllegalArgumentException("不支持的平台");};
            if(current.staged!=null)throw new Pause("draft_open","请先处理当前待保存表单。");
            if(current.site!=null)return current.site.read(true);
            Site site = openBatchSite(platform);
            try { return site.read(true); } finally { site.close(); }
        });
    }
    public void checkIntention(String platform,com.getjobs.worker.service.JobSearchCriteria criteria){
        browser.callOnPlaywright(()->{
            if(platform.equals("boss")){
                if(workflow.site instanceof BossOnlineExperience site)site.checkIntention(criteria);
                else {
                    var page=browser.newOnlineResumePage();
                    try{new BossOnlineExperience(page).read(true);new com.getjobs.worker.boss.BossJobIntention(page).check(criteria);}
                    finally{page.close();}
                }
            }else if(platform.equals("51job"))new com.getjobs.worker.online.Job51JobIntention(portal(portalPlatform(platform))).check(criteria);
            else new com.getjobs.worker.online.IntentionForm(portal(portalPlatform(platform)).page()).apply(criteria,true);
            return null;
        });
    }
    public void syncIntention(String platform,com.getjobs.worker.service.JobSearchCriteria criteria){
        browser.callOnPlaywright(()->{
            if(platform.equals("boss")){
                if(workflow.site instanceof BossOnlineExperience site){site.read(true);site.syncIntention(criteria);return null;}
                var page=browser.newOnlineResumePage();
                try{new BossOnlineExperience(page).read(true);new com.getjobs.worker.boss.BossJobIntention(page).apply(criteria);}finally{page.close();}return null;
            }
            if(!platform.equals("51job")){
                new com.getjobs.worker.online.IntentionForm(portal(portalPlatform(platform)).page()).apply(criteria,false);
                return null;
            }
            new com.getjobs.worker.online.Job51JobIntention(portal(portalPlatform(platform))).apply(criteria);return null;
        });
    }

    public String ensureJob51Attachment(String filename,byte[] pdf){
        return browser.callOnPlaywright(()->{
            browser.ensureReady();
            var target=portal(portalPlatform("51job"));
            var state=target.open();
            if(!state.status().equals("resume_open"))throw new Pause(state.status(),state.message());
            if(job51Workflow.staged!=null)throw new Pause("draft_open","请先处理待保存的51job经历。");
            return new com.getjobs.worker.online.Job51Attachment(target.page()).ensure(filename,pdf);
        });
    }

    public synchronized OnlineResumePortal.Connection connect(String id) {
        Platform platform = portalPlatform(id);
        if (platform == null) return new OnlineResumePortal.Connection("invalid", "请选择对应平台的个人简历入口。");
        try {
            browser.ensureReady();
            return browser.callOnPlaywright(() -> portal(platform).open());
        } catch (RuntimeException error) {
            return new OnlineResumePortal.Connection("unavailable", "招聘网站浏览器暂不可用，请重试。");
        }
    }

    public synchronized Preview preview(String platform, List<Input> entries) {
        if(deliveryWorkers!=null&&deliveryWorkers.orderedStream().anyMatch(w->w.getPlatformName().equals(platform)&&w.isRunning()))
            return new Preview("busy","该平台正在投递，请先停止后再同步在线简历。",null,List.of(),List.of());
        if (entries == null || entries.isEmpty() || entries.size() > 100) {
            return new Preview("invalid", "请选择 1–100 条经历。", null, List.of(), List.of());
        }
        try { if(profiles!=null) for(Input input:entries) if(input!=null) profiles.validate(input.source(),input.entry()); }
        catch(Pause stop){return new Preview(stop.status(),stop.getMessage(),null,List.of(),List.of());}
        Workflow workflow = switch (value(platform)) {
            case "boss" -> this.workflow;
            case "51job" -> job51Workflow;
            case "liepin" -> liepinWorkflow;
            case "zhilian" -> zhilianWorkflow;
            default -> null;
        };
        if (workflow == null) return new Preview("unverified", "该平台的个人经历编辑页待验证。", null, List.of(), List.of());
        try { browser.ensureReady(); }
        catch (RuntimeException error) {
            return new Preview("unavailable", "招聘网站浏览器暂无法启动。", null, List.of(), List.of());
        }
        return browser.callOnPlaywright(() -> workflow.preview(entries,
                current -> bindings == null ? entries : bindings.resolve(platform,entries,current)));
    }

    private static Platform portalPlatform(String id) {
        return PLATFORMS.stream().filter(candidate -> candidate.id().equals(id) && candidate.status().equals("edit_trial"))
                .findFirst().orElse(null);
    }

    private OnlineResumePortal portal(Platform platform) {
        OnlineResumePortal portal = portals.get(platform.id());
        if (portal == null || portal.closed()) {
            portal = new OnlineResumePortal(platform.id(), platform.name(), platform.url(), browser.newOnlineResumePage());
            portals.put(platform.id(), portal);
        }
        return portal;
    }

    public synchronized Step stage(String token, int index) {
        try{validatePlan(token);}catch(Pause stop){return new Step(stop.status(),stop.getMessage(),List.of(),null);}
        return browser.callOnPlaywright(() -> workflowFor(token).stage(token, index));
    }

    public synchronized Step recheck(String token, int index) {
        try{validatePlan(token);}catch(Pause stop){return new Step(stop.status(),stop.getMessage(),List.of(),null);}
        return browser.callOnPlaywright(() -> workflowFor(token).recheck(token, index));
    }

    public synchronized Step save(String token, int index) {
        try{validatePlan(token);}catch(Pause stop){return new Step(stop.status(),stop.getMessage(),List.of(),null);}
        return browser.callOnPlaywright(() -> workflowFor(token).save(token, index));
    }

    public synchronized Step cancel(String token) {
        return browser.callOnPlaywright(() -> workflowFor(token).cancel(token));
    }

    private Workflow workflowFor(String token) {
        if (liepinWorkflow.hasToken(token)) return liepinWorkflow;
        if (zhilianWorkflow.hasToken(token)) return zhilianWorkflow;
        return job51Workflow.hasToken(token) ? job51Workflow : workflow;
    }
    public void validateSourceRefs(List<Change> changes){if(profiles!=null)for(Change change:changes)profiles.validate(change.source(),null);}
    private void validatePlan(String token){Workflow selected=workflowFor(token);if(selected.plan!=null&&selected.hasToken(token))validateSourceRefs(selected.plan.changes());}

    /** Persist the immutable selection before handing its existing tab to the batch worker. */
    public synchronized Site claimBatch(String token, Consumer<BatchSelection> persist) {
        Workflow selected = workflowFor(token);
        if (!selected.hasToken(token) || selected.staged != null)
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,
                    "请重新预览整批变更，或先完成当前表单。");
        try{validateSourceRefs(selected.plan.changes());}catch(Pause stop){throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,stop.getMessage());}
        String platform = selected == workflow ? "boss" : selected == job51Workflow ? "51job"
                : selected == liepinWorkflow ? "liepin" : "zhilian";
        persist.accept(new BatchSelection(platform, selected.plan.snapshot(), selected.plan.changes()));
        Site site = selected.site;
        selected.plan = null;
        selected.staged = null;
        selected.site = null;
        return site;
    }

    /** Called only on the existing Playwright thread, including after process recovery. */
    public Site openBatchSite(String platform) {
        return switch (platform) {
            case "boss" -> new BossOnlineExperience(browser.newOnlineResumePage());
            case "51job" -> new com.getjobs.worker.online.Job51FullOnlineExperience(portal(portalPlatform(platform)));
            case "liepin" -> new RecruitingOnlineExperience(portal(portalPlatform(platform)), true);
            case "zhilian" -> new RecruitingOnlineExperience(portal(portalPlatform(platform)), false);
            default -> throw new IllegalArgumentException("不支持的填写平台");
        };
    }

    public synchronized void recycleBatchSite(String platform, Site site) {
        Workflow selected = switch (platform) {
            case "boss" -> workflow; case "51job" -> job51Workflow;
            case "liepin" -> liepinWorkflow; case "zhilian" -> zhilianWorkflow;
            default -> throw new IllegalArgumentException("不支持的填写平台");
        };
        if (selected.site == null && selected.plan == null) selected.site = site;
    }

    /** Run on the same browser thread from preview through save and readback. */
    static final class Workflow {
        private static final org.slf4j.Logger log=org.slf4j.LoggerFactory.getLogger(Workflow.class);
        private final Supplier<Site> open;
        private final BiFunction<List<Input>, List<Existing>, List<Change>> planner;
        private final String platform;
        private final String previewNote;
        private Site site;
        private Plan plan;
        private Staged staged;

        Workflow(Supplier<Site> open) {
            this(open, OnlineExperienceService::changes, "BOSS", null);
        }

        Workflow(Supplier<Site> open, BiFunction<List<Input>, List<Existing>, List<Change>> planner,
                 String platform, String previewNote) {
            this.open = open;
            this.planner = planner;
            this.platform = platform;
            this.previewNote = previewNote;
        }

        boolean hasToken(String token) { return plan != null && plan.token().equals(token); }

        Preview preview(List<Input> inputs) {
            return preview(inputs,current->inputs);
        }
        Preview preview(List<Input> inputs, java.util.function.Function<Snapshot,List<Input>> resolve) {
            if (inputs == null || inputs.isEmpty() || inputs.size() > 100) {
                return new Preview("invalid", "请选择 1–100 条经历。", null, List.of(), List.of());
            }
            if (staged != null && plan != null && plan.expires().isAfter(Instant.now())) {
                return new Preview("draft_open", "请先完成或取消当前待保存的表单。", null, List.of(), List.of());
            }
            if (staged != null) discard();
            plan = null;
            try {
                if (site == null) site = open.get();
                Snapshot current = site.read(true);
                List<Change> changes = planner.apply(resolve.apply(current), current.entries()).stream().map(site::nativeChange).map(change -> {
                    if (change.action() != Action.ADD && change.action() != Action.UPDATE) return change;
                    String limitation = site.unsupported(change);
                    return limitation == null ? change : new Change(change.index(), Action.BLOCKED, change.before(), change.after(), limitation, change.source());
                }).toList();
                plan = new Plan(UUID.randomUUID().toString(), current, changes, Instant.now().plusSeconds(900));
                return new Preview("ready", previewNote, plan.token(), current.entries(), changes,
                        current.resumeLabel());
            } catch (Pause stop) {
                if ("browser_closed".equals(stop.status())) discard();
                else if (site != null && Set.of("login_required", "verification_required").contains(stop.status())) site.show();
                return new Preview(stop.status(), stop.getMessage(), null, List.of(), List.of());
            } catch (RuntimeException error) {
                discard();
                return new Preview("unavailable", "无法读取 " + platform + " 在线简历。请检查浏览器与网络后重试。", null, List.of(), List.of());
            }
        }

        Step stage(String token, int index) {
            if (!valid(token)) return expired();
            if (staged != null) return step("draft_open", "请先完成或取消当前待保存的表单。");
            Change change = plan.changes().stream().filter(item -> item.index() == index).findFirst().orElse(null);
            if (change == null || (change.action() != Action.ADD && change.action() != Action.UPDATE)) {
                return step("invalid", "请选择预览中可执行的变更。");
            }
            try {
                if (!sameSnapshot(plan.snapshot(), site.read(true))) {
                    discard();
                    return step("stale", "网站简历已变化。请重新读取并预览。");
                }
                staged = new Staged(change, null);
                site.edit(change);
                return inspect();
            } catch (Pause stop) {
                return stopped(stop);
            } catch (RuntimeException error) {
                discard();
                log.warn("{} 在线表单填写步骤失败",platform,error);
                return step("unavailable", "未能打开或填写对应表单。请重新读取。");
            }
        }

        Step recheck(String token, int index) {
            if (!valid(token) || staged == null || staged.change().index() != index) return expired();
            try { return inspect(); }
            catch (Pause stop) { return stopped(stop); }
            catch (RuntimeException error) {
                discard();
                return step("unavailable", "无法复核当前表单。请重新读取。");
            }
        }

        private Step inspect() {
            Change change = staged.change();
            List<String> missing = site.missing(change.after());
            if (!missing.isEmpty()) {
                staged = new Staged(change, null);
                site.show();
                return new Step("needs_input", "请在 " + platform + " 页面补齐或纠正对应字段，再回到 Get Jobs 核对表单。", missing, site.priorIndustry());
            }
            staged = new Staged(change, site.formState());
            return new Step("ready_to_save", "表单已与预览核对。", List.of(), site.priorIndustry());
        }

        Step save(String token, int index) {
            if (!valid(token) || staged == null || staged.change().index() != index || staged.formState() == null) return expired();
            Change change = staged.change();
            Snapshot before = plan.snapshot();
            try {
                if (!staged.formState().equals(site.formState())) {
                    staged = new Staged(change, null);
                    return step("stale_form", "浏览器表单已变化。请重新核对。");
                }
            } catch (Pause stop) {
                return stopped(stop);
            } catch (RuntimeException error) {
                discard();
                return step("unavailable", "无法复核当前表单。请重新读取。");
            }
            // Consume the authorization before clicking. A timeout or retry cannot submit twice.
            plan = null;
            staged = null;
            try {
                site.save();
                Snapshot after = site.read(true);
                Existing saved = verifiedEntry(before, after, change);
                if (saved == null || !site.verifyHiddenFields(saved, change.after())) {
                    return step("readback_mismatch", "已尝试保存，网站回读与预览不一致。请先核对网站上的实际条目。");
                }
                return step("verified", "网站保存成功，回读一致。");
            } catch (Pause stop) {
                if ("save_failed".equals(stop.status())) return step("save_failed", stop.getMessage());
                if (site != null && Set.of("login_required", "verification_required").contains(stop.status())) site.show();
                return step("save_uncertain", "保存后无法完成回读。" + stop.getMessage() + "请核对网站上的实际条目。");
            } catch (RuntimeException error) {
                return step("save_uncertain", "保存结果无法确认。请核对网站上的实际条目后再决定是否重试。");
            }
        }

        Step cancel(String token) {
            if (!valid(token)) return expired();
            discard();
            return step("cancelled", "已关闭本次填写。");
        }

        private Step stopped(Pause stop) {
            if (Set.of("login_required", "verification_required").contains(stop.status())) {
                plan = null;
                staged = null;
                site.show();
            } else discard();
            return step(stop.status(), stop.getMessage());
        }

        private boolean valid(String token) {
            if (!hasToken(token)) return false;
            if (plan.expires().isAfter(Instant.now())) return true;
            discard();
            return false;
        }

        private void discard() {
            plan = null;
            staged = null;
            if (site != null) {
                try { site.close(); } catch (RuntimeException ignored) { }
                site = null;
            }
        }
    }

    static List<Change> changes(List<Input> inputs, List<Existing> existing) {
        List<Input> normalized = inputs.stream().map(input -> {
            if (input == null || input.entry() == null || input.entry().kind() != Kind.EDUCATION) return input;
            Entry e = input.entry();
            return new Input(new Entry(e.kind(), e.name(), e.role(), e.start().replaceFirst("^(\\d{4})-\\d{2}$", "$1"),
                    e.end().replaceFirst("^(\\d{4})-\\d{2}$", "$1"), e.description(), e.achievement(), e.industry(), e.simulated(),
                    e.degree(), e.major(), e.educationType()), input.targetId(), input.distinctEntry(), input.source());
        }).toList();
        return changes(normalized, existing, OnlineExperienceService::required, false, true);
    }

    private static List<Change> changes(List<Input> inputs, List<Existing> existing,
                                        BiFunction<Entry, Existing, String> requirement, boolean mayHavePartialFields,
                                        boolean allowInternshipCorrection) {
        List<Change> result = new ArrayList<>();
        for (int i = 0; i < inputs.size(); i++) {
            Input input = inputs.get(i);
            Entry entry = input == null ? null : input.entry();
            if (entry == null || entry.kind() == null) {
                result.add(new Change(i, Action.BLOCKED, null, entry, "请选择经历类型。"));
                continue;
            }
            Entry item = publishable(entry);
            String key = identity(item);
            List<Existing> same = existing.stream().filter(row -> identity(row.entry()).equals(key)).toList();
            Existing before = null;
            String problem = null;
            if (input.targetId() != null && !input.targetId().isBlank()) {
                before = existing.stream().filter(row -> row.id().equals(input.targetId())
                        && (row.entry().kind() == item.kind() || allowInternshipCorrection
                        && row.entry().kind() == Kind.WORK && item.kind() == Kind.INTERNSHIP)).findFirst().orElse(null);
                if (before == null) problem = "对应的网站条目已变化，或经历类型不同。";
                Existing selected = before;
                if (selected != null && same.stream().anyMatch(row -> !row.id().equals(selected.id())
                        && samePeriod(row.entry(), item))) problem = "修改后的名称和日期与网站另一条经历重复。";
            } else {
                List<Existing> exact = same.stream().filter(row -> samePeriod(row.entry(), item)).toList();
                if (exact.size() > 1 || exact.isEmpty() && same.size() > 1 && !input.distinctEntry()) problem = "网站有多条同名经历，请指定要更新的条目。";
                else if (exact.size() == 1) before = exact.getFirst();
                else if (same.size() == 1 && !input.distinctEntry()) problem = "网站有同名但日期不同的经历，请指定网站条目，或确认另增一条。";
                else if (allowInternshipCorrection && item.kind() == Kind.INTERNSHIP && existing.stream().anyMatch(row ->
                        row.entry().kind() == Kind.WORK && row.entry().name().equals(item.name())
                        && row.entry().role().equals(item.role()) && samePeriod(row.entry(), item))) {
                    problem = "网站将这条记录列为工作经历。请明确指定网站条目后再补实习标记。";
                }
            }
            Entry approved = before != null && before.entry().simulated() && !item.simulated()
                    ? publishable(new Entry(item.kind(), item.name(), item.role(), item.start(), item.end(),
                            item.description(), item.achievement(), item.industry(), true)) : item;
            if (mayHavePartialFields && problem == null && before == null && item.kind() != Kind.PROJECT
                    && existing.stream().anyMatch(row -> key(row.entry().name()).equals(key(item.name()))
                    && (row.entry().kind() == Kind.WORK || row.entry().kind() == Kind.INTERNSHIP)
                    && row.entry().role().isBlank())) {
                problem = "该公司有职位尚未读全的条目，请先指定网站上的对应经历。";
            }
            if (problem == null) problem = requirement.apply(approved, before);
            Entry after = before == null ? approved : preserveOptional(approved, before.entry());
            if (mayHavePartialFields && before != null && after.kind() == Kind.PROJECT && after.role().isEmpty()) {
                after = new Entry(after.kind(), after.name(), before.entry().role(), after.start(), after.end(),
                        after.description(), after.achievement(), after.industry(), after.simulated());
            }
            if (problem == null && result.stream().anyMatch(row ->
                    row.action() != Action.BLOCKED && identity(row.after()).equals(key) && samePeriod(row.after(), item))) {
                problem = "本次所选经历中已包含相同条目。";
            }
            Existing target = before;
            if (problem == null && target != null && result.stream().anyMatch(row -> row.action() != Action.BLOCKED
                    && row.before() != null && row.before().id().equals(target.id()))) {
                problem = "本次所选经历中已有一条变更对应这个网站条目。";
            }
            Action action = problem != null ? Action.BLOCKED : before == null ? Action.ADD :
                    sameFields(before.entry(), after) && (after.industry().isEmpty()
                            || mayHavePartialFields && before.entry().industry().equals(after.industry()))
                            && (after.educationType().isEmpty() || before.entry().educationType().equals(after.educationType()))
                            ? Action.UNCHANGED : Action.UPDATE;
            result.add(new Change(i, action, before, after, problem, input.source()));
        }
        return List.copyOf(result);
    }

    private static String required(Entry item, Existing before) {
        if (item.kind() == Kind.EDUCATION) {
            if (item.name().length() < 2 || item.name().length() > 100) return "请补充实际学校名称。";
            String degree = item.degree().isBlank() && before != null ? before.entry().degree() : item.degree();
            String major = item.major().isBlank() && before != null ? before.entry().major() : item.major();
            if (degree.isBlank()) return "请补充学历。";
            if (major.isBlank()) return "请补充实际专业。";
            if (before == null && item.educationType().isBlank()) return "新增教育经历请补充实际就读形式。";
            String start = item.start(), end = item.end();
            if (!start.matches("[1-9]\\d{3}(?:-\\d{2})?") || !end.matches("[1-9]\\d{3}(?:-\\d{2})?|至今")
                    || !end.equals("至今") && end.substring(0, 4).compareTo(start.substring(0, 4)) < 0) return "请补充实际入学和毕业年份。";
            if (item.description().length() > 3000) return "在校经历最多 3000 字。";
            return null;
        }
        boolean project = item.kind() == Kind.PROJECT;
        if (item.simulated() && !project) return "模拟材料只能保留为明确标记的项目，不能填写为工作或实习经历。";
        if (item.name().length() < 2 || item.name().length() > (project ? 50 : 46)) return project
                ? "请提供 2–50 字的项目名称。" : "请提供 2–46 字的公司名称。";
        String role = item.role().isBlank() && project && before != null ? before.entry().role() : item.role();
        if (role.isBlank() || project && (role.length() < 2 || role.length() > 12) || role.length() > 120) {
            return project ? "请提供 2–12 字的项目角色。" : "请提供实际职位名称。";
        }
        if (!validRange(item.start(), item.end())) return "请填写实际起止年月。仍在进行时可选择至今。";
        boolean sameCompany = before != null && key(before.entry().name()).equals(key(item.name()));
        if (!project && !sameCompany && item.industry().isBlank()) return "请补充 BOSS 必填的所属行业。";
        if (item.industry().length() > 120) return "所属行业名称过长。";
        if (item.description().isBlank() || project && item.description().strip().length() < 2 || item.description().length() > 3000) {
            return "请填写实际描述，最多 3000 字。";
        }
        if (item.achievement().length() > 1000) return "业绩最多 1000 字。";
        return null;
    }

    static List<Change> job51DescriptionChanges(List<Input> inputs, List<Existing> existing) {
        return changes(inputs, existing, (item, before) -> {
            String missing = listingRequirement(item);
            if (missing != null) return missing;
            if (before == null) return "51job 试用暂不支持新增条目。";
            Entry current = before.entry();
            if (!current.name().equals(item.name()) || !current.role().equals(item.role())
                    || !samePeriod(current, item) || !item.achievement().isBlank() || !item.industry().isBlank()) {
                return "51job 试用仅支持更新描述。请核对名称、角色、日期和其他字段。";
            }
            if (item.description().length() > 2000 || !item.description().equals(item.description().strip())) {
                return "51job 的描述最多 2000 字。请核对首尾空白后重新预览。";
            }
            return null;
        }, true, false);
    }

    static List<Change> job51Changes(List<Input> inputs, List<Existing> existing) {
        List<Input> mapped = inputs.stream().map(input -> {
            if (input == null || input.entry() == null) return input;
            Entry e = input.entry();
            String nativeRole=e.role().matches(".*[\\p{IsHan}].*")?e.role().replaceAll("\\s+", ""):e.role();
            String description = e.description();
            if (e.kind() == Kind.PROJECT && !e.role().isBlank()) description = "项目角色：" + e.role() + "\n" + description;
            if (!e.achievement().isBlank()) description += "\n\n业绩：\n" + e.achievement();
            return new Input(new Entry(e.kind(), e.name(), e.kind() == Kind.PROJECT || e.kind() == Kind.EDUCATION ? "" : nativeRole,
                    e.start(), e.end(), e.kind() == Kind.EDUCATION ? "" : description, "", e.industry(), e.simulated(),
                    e.degree(), e.major(), e.educationType()), input.targetId(), input.distinctEntry(), input.source());
        }).toList();
        return changes(mapped, existing, (item, before) -> {
            if (item.name().isBlank()) return item.kind() == Kind.EDUCATION ? "请补充学校名称。" : "请补充经历名称。";
            if (!validRange(item.start(), item.end())) return "51job 需要实际起止年月（YYYY-MM），请集中补齐后填写。";
            if (item.kind() == Kind.EDUCATION) {
                if (item.degree().isBlank() && before == null) return "请补充学历。";
                if (item.major().isBlank() && before == null) return "请补充专业。";
                if (item.educationType().isBlank() && before == null) return "新增教育经历请补充实际学制类型。";
                return null;
            }
            if (item.simulated() && item.kind() != Kind.PROJECT) return "模拟材料不能填写为工作或实习经历。";
            if (item.kind() != Kind.PROJECT && item.role().isBlank()) return "请补充职位名称。";
            if (item.description().isBlank() || item.description().length() > 2000) return "51job 描述需为 1–2000 字，合并后的内容也需符合此限制。";
            return null;
        }, true, true);
    }

    static List<Change> liepinDescriptionChanges(List<Input> inputs, List<Existing> existing) {
        return changes(inputs, existing, (item, before) -> portalDescriptionRequirement(item, before, true), true, false);
    }

    static List<Change> zhilianDescriptionChanges(List<Input> inputs, List<Existing> existing) {
        return changes(inputs, existing, (item, before) -> portalDescriptionRequirement(item, before, false), true, true);
    }

    private static String portalDescriptionRequirement(Entry item, Existing before, boolean liepin) {
        if(item.kind()==Kind.EDUCATION){
            if(before==null)return required(item,null);
            if(!samePeriod(item,before.entry())||!item.degree().equals(before.entry().degree())||
                !item.major().equals(before.entry().major())||!item.educationType().isBlank()&&!item.educationType().equals(before.entry().educationType()))
                return "教育信息需要核对，请在网站确认学历、专业与就读形式。";
            if(!item.description().equals(before.entry().description()))return "网站没有独立的教育描述，请核对该项。";
            return null;
        }
        String missing = listingRequirement(item);
        if (missing != null) return missing;
        if (before == null) return required(item,null);
        Entry current = before.entry();
        if (!current.name().equals(item.name()) || !samePeriod(current, item)
                || !current.role().equals(item.role()) && (item.kind() != Kind.PROJECT || !item.role().isEmpty())) {
            return "请核对现有条目的名称、职位及起止时间。试用版不修改这些字段。";
        }
        if (!item.achievement().isBlank() || !item.industry().isBlank() && !item.industry().equals(current.industry())) {
            return "请核对业绩和行业。试用版保留网站原值。";
        }
        int limit = liepin ? item.kind() == Kind.PROJECT ? 1000 : 2000 : item.kind() == Kind.PROJECT ? 2000 : 3000;
        if (item.description().length() > limit) return "这项描述超过 " + limit + " 字。";
        if (!item.description().equals(item.description().strip())) return "请核对描述首尾空白。";
        return null;
    }

    private static String listingRequirement(Entry item) {
        if (item.kind() == Kind.EDUCATION) return "此平台的教育经历填写尚未接入，本轮请在 BOSS 验收。";
        boolean project = item.kind() == Kind.PROJECT;
        if (item.simulated() && !project) return "模拟材料只能保留为明确标记的项目，不能填写为工作或实习经历。";
        if (item.name().isBlank()) return project ? "请补充项目名称。" : "请补充公司名称。";
        if (!validRange(item.start(), item.end())) return "请填写已核实的起止年月。";
        if (!project && item.role().isBlank()) return "请补充职位名称。";
        if (item.description().isBlank()) return "请补充描述。";
        return null;
    }

    private static Entry publishable(Entry item) {
        if (item.simulated() && item.kind() == Kind.PROJECT && !SIMULATION.matcher(item.name() + "\n" + item.description()).find()) {
            return new Entry(item.kind(), item.name(), item.role(), item.start(), item.end(),
                    "模拟项目\n" + item.description(), item.achievement(), "", true);
        }
        return item;
    }

    private static Entry preserveOptional(Entry item, Entry before) {
        String name = key(item.name()).equals(key(before.name())) ? before.name() : item.name();
        String role = key(item.role()).equals(key(before.role())) || item.kind() == Kind.PROJECT && item.role().isBlank() ? before.role() : item.role();
        return new Entry(item.kind(), name, role, item.start(), item.end(), item.description(),
                item.achievement().isEmpty() ? before.achievement() : item.achievement(), item.industry(), item.simulated(),
                item.degree().isEmpty() ? before.degree() : item.degree(), item.major().isEmpty() ? before.major() : item.major(),
                item.educationType().isEmpty() ? before.educationType() : item.educationType());
    }

    private static boolean validRange(String start, String end) {
        if (!MONTH.matcher(start).matches() || !("至今".equals(end) || MONTH.matcher(end).matches())) return false;
        return "至今".equals(end) || !YearMonth.parse(end).isBefore(YearMonth.parse(start));
    }

    private static String identity(Entry entry) {
        return entry.kind() + "|" + key(entry.name()) + (entry.kind() == Kind.PROJECT || entry.kind() == Kind.EDUCATION ? "" : "|" + key(entry.role()));
    }

    private static boolean samePeriod(Entry left, Entry right) {
        return left.start().equals(right.start()) && left.end().equals(right.end());
    }

    static boolean sameFields(Entry left, Entry right) {
        return left.kind() == right.kind() && left.name().equals(right.name()) && key(left.role()).equals(key(right.role()))
                && samePeriod(left, right) && left.description().equals(right.description())
                && left.achievement().equals(right.achievement()) && left.degree().equals(right.degree())
                && left.major().equals(right.major()) && (left.kind() == Kind.EDUCATION || left.educationType().equals(right.educationType()));
    }

    static boolean sameSnapshot(Snapshot left, Snapshot right) {
        return sameOwner(left, right) && new HashSet<>(left.entries()).equals(new HashSet<>(right.entries()));
    }

    static boolean sameOwner(Snapshot left, Snapshot right) {
        return left.account().equals(right.account()) && Objects.equals(left.resumeLabel(), right.resumeLabel());
    }

    static Existing verifiedEntry(Snapshot before, Snapshot after, Change change) {
        if (!sameOwner(before, after)) return null;
        Map<String, Entry> remaining = new HashMap<>();
        for (Existing row : after.entries()) if (remaining.put(row.id(), row.entry()) != null) return null;
        for (Existing row : before.entries()) {
            // Some platforms expose no immutable row ID. Their content-derived ID changes
            // when a permitted name/date/role edit is saved; check the entire remainder.
            if (change.before() != null && row.id().equals(change.before().id())) continue;
            Entry found = remaining.remove(row.id());
            if (!row.entry().equals(found)) return null;
        }
        if (remaining.size() != 1) return null;
        var added = remaining.entrySet().iterator().next();
        return sameFields(added.getValue(), change.after()) ? new Existing(added.getKey(), added.getValue()) : null;
    }

    private static String key(String value) {
        return Normalizer.normalize(value.strip(), Normalizer.Form.NFKC).replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    public static String cleanMonth(String value) {
        var month = Pattern.compile("^(\\d{4})[.年/-](\\d{1,2})月?$").matcher(value.strip());
        if (month.matches()) return month.group(1) + "-" + (month.group(2).length() == 1 ? "0" : "") + month.group(2);
        return value.strip();
    }

    private static String value(String value) { return value == null ? "" : value.replace("\r\n", "\n").replace('\r', '\n'); }
    private static Step step(String status, String message) { return new Step(status, message, List.of(), null); }
    private static Step expired() { return step("expired", "本次预览已失效。请重新读取网站简历。"); }
}
