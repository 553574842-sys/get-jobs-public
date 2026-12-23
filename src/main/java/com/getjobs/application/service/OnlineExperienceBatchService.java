package com.getjobs.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.getjobs.application.service.OnlineExperienceService.*;
import com.getjobs.application.service.OnlineExperienceTaskStore.*;
import com.getjobs.worker.manager.PlaywrightManager;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import javax.sql.DataSource;
import java.util.*;
import java.util.concurrent.*;

/** One durable batch; each scheduled turn executes at most one browser step. */
@Service
public class OnlineExperienceBatchService {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(OnlineExperienceBatchService.class);
    public record ItemView(String id, int index, String name, String status, String message, List<String> fields) {}
    public record TaskView(String id, String platform, String status, String message, int total, int verified,
                           int unchanged, int blocked, String createdAt, String updatedAt, List<ItemView> items) {}
    private static final Set<String> RUNNABLE = Set.of("queued", "running", "checking_result", "pausing", "stopping");
    private static final Set<String> WAITING = Set.of("needs_input", "needs_review", "waiting_verification", "paused");
    private final OnlineExperienceTaskStore store;
    private final OnlineExperienceService online;
    private final PlaywrightManager browser;
    private final boolean automatic;
    private final Map<String, Site> sites = new ConcurrentHashMap<>();
    private final Set<String> scheduled = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "online-experience-batches"); thread.setDaemon(true); return thread;
    });
    private volatile boolean closing;

    @Autowired
    public OnlineExperienceBatchService(DataSource source, ObjectMapper json, OnlineExperienceService online, PlaywrightManager browser) {
        this(new OnlineExperienceTaskStore(source, json), online, browser, true);
    }
    OnlineExperienceBatchService(OnlineExperienceTaskStore store, OnlineExperienceService online, PlaywrightManager browser, boolean automatic) {
        this.store = store; this.online = online; this.browser = browser; this.automatic = automatic;
    }
    @PostConstruct public void initialize() { store.initialize(); }
    @EventListener(ApplicationReadyEvent.class) public void recover() {
        for (Task task : store.active()) {
            if (task.status().equals("pausing")) store.state(task.id(), "paused", "已暂停，进度已保留");
            else if (RUNNABLE.contains(task.status())) schedule(task.id(), 0);
        }
    }
    public List<TaskView> list() { return store.list().stream().map(this::view).toList(); }
    public TaskView get(String id) { return view(required(id)); }
    public TaskView matchingActive(String platform,String profileId,int revision,int count){
        return store.active().stream().filter(t->t.platform().equals(platform))
                .filter(t->{var items=store.items(t.id());return items.size()==count&&items.stream().allMatch(i->i.change().source()!=null
                        &&Objects.equals(i.change().source().profileId(),profileId)&&Objects.equals(i.change().source().profileRevision(),revision));})
                .findFirst().map(this::view).orElse(null);
    }
    public BatchSelection verifiedSelection(String id) {
        Task task=required(id);
        if(!task.status().equals("completed")||store.items(id).stream().anyMatch(i->!Set.of("verified","unchanged").contains(i.status())))
            throw new IllegalStateException("整份简历尚未完成网站核对。");
        return new BatchSelection(task.platform(),task.snapshot(),store.items(id).stream().map(Item::change).toList());
    }
    public void ensureAvailable(String platform) {
        if (store.active(platform)) throw new ResponseStatusException(HttpStatus.CONFLICT, "这个平台已有填写批次，请先继续或停止该任务。");
    }
    public synchronized TaskView create(String token) {
        if (token == null || token.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请先预览本批变更。");
        Task existing = store.token(token);
        if (existing != null) return view(existing);
        String id = UUID.randomUUID().toString();
        Site site = online.claimBatch(token, selection -> {
            ensureAvailable(selection.platform());
            if (selection.changes().stream().noneMatch(c -> c.action() != Action.BLOCKED))
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "本批没有可执行变更，请处理待补项或已有相同条目。");
            store.create(id, token, selection);
        });
        if (site != null) sites.put(id, site);
        schedule(id, 0);
        return get(id);
    }
    public synchronized TaskView command(String id, String action) {
        Task task = required(id);
        if (OnlineExperienceTaskStore.TERMINAL.contains(task.status())) return view(task);
        switch (action) {
            case "pause" -> store.state(id, "pausing", "正在暂停，当前页面步骤完成后保留进度");
            case "stop" -> store.state(id, "stopping", "正在停止，保留已完成与待核对记录");
            case "resume" -> {
                if (!WAITING.contains(task.status())) return view(task);
                for (Item item : store.items(id)) {
                    if (item.status().equals("waiting_input"))
                        store.item(item, sites.containsKey(id) ? "ready" : "pending", "重新核对当前表单", 0, List.of(), null);
                    else if (item.status().equals("checking_result"))
                        store.item(item, "checking_result", "先回读上次保存结果", 0, List.of(), null);
                    else if (Set.of("pending", "editing", "ready").contains(item.status()))
                        store.item(item, item.status(), "按原批次重试当前步骤", 0, item.fields(), item.formState());
                }
                store.state(id, "queued", "继续本批，先核对网站与上次执行状态");
            }
            case "show" -> {
                executor.execute(() -> browser.callOnPlaywright(() -> {
                    browser.ensureReady();
                    boolean reopened = !sites.containsKey(id);
                    Site site = sites.computeIfAbsent(id, key -> online.openBatchSite(task.platform()));
                    try { site.read(reopened); } catch (RuntimeException ignored) { }
                    site.show(); return null;
                }));
                return view(task);
            }
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "未知填写任务操作");
        }
        schedule(id, 0);
        return get(id);
    }
    private void schedule(String id, long delay) {
        if (!automatic || closing || !scheduled.add(id)) return;
        executor.schedule(() -> {
            try { if (!closing) runStep(id); }
            catch (RuntimeException error) {
                log.warn("在线经历批次 {} 后台步骤异常", id, error);
                store.state(id, "needs_review", "无法完成当前步骤，进度已保留，请查看网站后继续");
            }
            finally {
                scheduled.remove(id);
                Task latest = store.get(id);
                if (latest != null && RUNNABLE.contains(latest.status()) && !closing) {
                    int retries = store.items(id).stream().filter(i -> i.status().equals("checking_result") || i.status().equals("pending") || i.status().equals("editing"))
                            .mapToInt(Item::retries).max().orElse(0);
                    schedule(id, retries > 0 ? Math.min(6000, retries * 2000L)
                            : Math.max(0, Integer.getInteger("getjobs.online-experience.step-delay-ms", 150)));
                }
            }
        }, delay, TimeUnit.MILLISECONDS);
    }
    /** Package-visible for checkpoint/restart tests; no timer is needed for deterministic failure injection. */
    void runStep(String id) {
        Task task = required(id);
        if (task.status().equals("pausing")) { store.state(id, "paused", "已暂停，进度已保留"); return; }
        if (task.status().equals("stopping")) {
            Site site = sites.remove(id);
            if (site != null) browser.callOnPlaywright(() -> { site.close(); return null; });
            store.state(id, "cancelled", "已停止，已完成条目与待核对结果已保留"); return;
        }
        if (!RUNNABLE.contains(task.status())) return;
        List<Item> rows=store.items(id);
        Item item = rows.stream().filter(i -> Set.of("pending", "editing", "ready", "submitting", "checking_result").contains(i.status())).findFirst().orElse(null);
        if (item == null) {
            boolean issues = store.items(id).stream().anyMatch(i -> i.status().equals("blocked"));
            store.progress(id, issues ? "completed_with_issues" : "completed", issues ? "可执行条目已完成，其余条目需要处理" : "整批已完成，网站回读一致");
            Site site = sites.remove(id);
            if (site != null) online.recycleBatchSite(task.platform(), site);
            return;
        }
        store.progress(id, item.status().equals("checking_result") || item.status().equals("submitting") ? "checking_result" : "running",
                (rows.size()>20?"第 "+(item.ordinal()/20+1)+"/"+((rows.size()+19)/20)+" 组 · ":"")+"正在处理第 " + (item.ordinal() + 1) + " 条：" + item.change().after().name());
        try {
            // A submitted save must still be read back after a source edit. Block new writes,
            // while retaining the ability to reconcile the already-authorized prior result.
            if(!Set.of("submitting","checking_result").contains(item.status()))
                online.validateSourceRefs(rows.stream().filter(r->r.ordinal()/20==item.ordinal()/20).map(Item::change).toList());
            browser.callOnPlaywright(() -> {
                browser.ensureReady();
                boolean reopened = !sites.containsKey(id);
                Site site = sites.computeIfAbsent(id, key -> online.openBatchSite(task.platform()));
                if (Set.of("editing", "ready").contains(item.status()) && (reopened || !site.hasOpenForm())) {
                    // Navigation/login can remove an unsubmitted editor while retaining the same adapter.
                    // Re-read and match the approved entry before rebuilding it; never replay a submitted save.
                    store.item(item, "pending", "重新读取并恢复未提交的表单", item.retries(), List.of(), null); return null;
                }
                switch (item.status()) {
                    case "pending" -> edit(task, item, site);
                    case "editing" -> inspect(task, item, site);
                    case "ready" -> save(task, item, site);
                    case "submitting", "checking_result" -> reconcile(task, item, site);
                    default -> throw new IllegalStateException("未知填写步骤");
                }
                return null;
            });
        } catch (RuntimeException error) {
            Item latest = store.items(id).stream().filter(i -> i.id().equals(item.id())).findFirst().orElseThrow();
            log.warn("在线经历批次 {} 第 {} 条页面步骤中断，阶段={}", id, item.ordinal() + 1, latest.status(), error);
            String status = error instanceof Pause pause ? pause.status() : "unavailable";
            if(status.equals("source_changed")){
                store.progress(id,"needs_review",error.getMessage());
            } else if (Set.of("login_required", "verification_required", "browser_closed", "choose_resume", "needs_navigation", "external_page", "website_app_required").contains(status)) {
                store.progress(id, "waiting_verification", status + "：请在当前招聘窗口处理后继续，进度已保留");
                if (status.equals("browser_closed")) sites.remove(id);
            } else if (Set.of("submitting", "checking_result").contains(latest.status())) {
                if (status.equals("save_failed")) {
                    store.item(latest, "waiting_input", error.getMessage(), 0, List.of(), null);
                    store.progress(id, "needs_input", "网站未接受保存，请处理表单提示后继续");
                } else retry(id, latest, true);
            } else if (Set.of("needs_input", "draft_open", "stale_form").contains(status)) {
                store.item(latest, "waiting_input", error.getMessage(), 0, List.of(), null);
                store.progress(id, "needs_input", error.getMessage());
            } else retry(id, latest, false);
        }
    }
    private void edit(Task task, Item item, Site site) {
        Snapshot current = site.read(true);
        if (!OnlineExperienceService.sameOwner(task.snapshot(), current)) {
            store.progress(task.id(), "waiting_verification", "网站账号或目标简历发生变化，请恢复原账号和简历后继续"); return;
        }
        Change approved = item.change();
        Change actual = approved;
        if (approved.before() != null) {
            List<Existing> matches = current.entries().stream().filter(row -> row.entry().equals(approved.before().entry())).toList();
            if (matches.size() != 1) {
                List<Existing> done = current.entries().stream().filter(row -> OnlineExperienceService.sameFields(row.entry(), approved.after())).toList();
                if (done.size() == 1) { store.item(item, "unchanged", "网站已存在目标内容，跳过重复写入", 0, List.of(), null); return; }
                store.item(item, "blocked", "目标条目已变化或无法唯一匹配，请重新预览此项", 0, List.of(), null); return;
            }
            actual = new Change(approved.index(), approved.action(), matches.getFirst(), approved.after(), approved.message(), approved.source());
        } else {
            List<Existing> matches = current.entries().stream().filter(row -> row.entry().kind() == approved.after().kind()
                    && row.entry().name().equals(approved.after().name()) && row.entry().start().equals(approved.after().start())
                    && row.entry().end().equals(approved.after().end())).toList();
            if (!matches.isEmpty()) {
                boolean done = matches.size() == 1 && OnlineExperienceService.sameFields(matches.getFirst().entry(), approved.after());
                store.item(item, done ? "unchanged" : "blocked", "同名同期条目已存在，请核对；未重复新增", 0, List.of(), null); return;
            }
        }
        String limitation = site.unsupported(actual);
        if (limitation != null) {
            store.item(item, "blocked", limitation, 0, List.of(), null); return;
        }
        store.stage(item, actual, current);
        site.edit(actual);
        inspect(task, item, site);
    }
    private void inspect(Task task, Item item, Site site) {
        List<String> missing = site.missing(item.change().after());
        if (!missing.isEmpty()) {
            store.item(item, "waiting_input", "请补齐网站字段后继续", 0, missing, null);
            store.progress(task.id(), "needs_input", "第 " + (item.ordinal() + 1) + " 条需要补充：" + String.join("、", missing));
            site.show(); return;
        }
        store.verification(item, site.verificationState());
        store.item(item, "ready", "表单已核对，等待保存", 0, List.of(), site.formState());
    }
    private void save(Task task, Item item, Site site) {
        List<String> missing = site.missing(item.change().after());
        String form = site.formState();
        if (!missing.isEmpty() || item.formState() != null && !item.formState().equals(form)) {
            store.item(item, "waiting_input", "表单发生变化，请核对后继续", 0, missing, null);
            store.progress(task.id(), "needs_input", "请核对第 " + (item.ordinal() + 1) + " 条的当前表单"); return;
        }
        // Write-ahead checkpoint: interruption beyond this point always reconciles before any new save.
        store.verification(item, site.verificationState());
        store.item(item, "submitting", "已记录保存阶段，等待网站结果", 0, List.of(), form);
        site.save();
        store.item(item, "checking_result", "保存操作已返回，正在回读网站", 0, List.of(), null);
        store.progress(task.id(), "checking_result", "正在核对第 " + (item.ordinal() + 1) + " 条的保存结果");
    }
    private void reconcile(Task task, Item item, Site site) {
        site.restoreVerificationState(item.verificationState());
        Snapshot after = site.read(true);
        Existing saved = OnlineExperienceService.verifiedEntry(task.snapshot(), after, item.change());
        if (saved != null && site.verifyHiddenFields(saved, item.change().after(), item.change().before())) {
            store.verified(item, after);
            store.progress(task.id(), "running", "第 " + (item.ordinal() + 1) + " 条已保存并回读确认，继续下一条");
        } else retry(task.id(), item, true);
    }
    private void retry(String id, Item item, boolean submitted) {
        int count = item.retries() + 1;
        String message = submitted ? "上次保存结果待核对，先回读网站，未重复提交" : "页面步骤暂未完成，正在有限重试";
        store.item(item, submitted ? "checking_result" : item.status(), message, count, item.fields(), item.formState());
        if (count > 2) store.progress(id, "needs_review", message + "；进度已保留，请查看当前网站后继续");
        else store.progress(id, submitted ? "checking_result" : "running", message);
    }
    private Task required(String id) {
        Task task = store.get(id);
        if (task == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "填写任务不存在");
        return task;
    }
    private TaskView view(Task task) {
        List<Item> items = store.items(task.id());
        return new TaskView(task.id(), task.platform(), task.status(), task.message(), items.size(),
                (int) items.stream().filter(i -> i.status().equals("verified")).count(),
                (int) items.stream().filter(i -> i.status().equals("unchanged")).count(),
                (int) items.stream().filter(i -> i.status().equals("blocked")).count(), task.createdAt(), task.updatedAt(),
                items.stream().map(i -> new ItemView(i.id(), i.ordinal(), i.change().after() == null ? "待补充经历" : i.change().after().name(),
                        i.status(), i.message(), i.fields())).toList());
    }
    @PreDestroy public void shutdown() {
        closing = true; executor.shutdown();
        try { executor.awaitTermination(20, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
