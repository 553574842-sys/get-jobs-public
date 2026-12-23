package com.getjobs.worker.linkedin;

import com.microsoft.playwright.*;
import com.microsoft.playwright.options.WaitUntilState;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class LinkedInJobService {
    private final LinkedInStore store;
    // Playwright objects stay on this one thread, independent from the four existing platform workers.
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "linkedin-worker"); thread.setDaemon(true); return thread;
    });
    private final AtomicBoolean busy = new AtomicBoolean();
    private volatile boolean stopRequested, pauseRequested, skipRequested, confirmed, loggedIn;
    private volatile String phase = "idle", message = "请配置领英条件并登录", currentJobId = "", currentJobTitle = "";
    private volatile List<LinkedInFlow.Question> questions = List.of();
    private Playwright playwright;
    private BrowserContext browser;
    private Page page;

    public LinkedInJobService(LinkedInStore store) { this.store = store; }

    public Map<String, Object> status() {
        return Map.ofEntries(Map.entry("isRunning", busy.get()), Map.entry("isLoggedIn", loggedIn),
                Map.entry("phase", phase), Map.entry("message", message), Map.entry("currentJobId", currentJobId),
                Map.entry("currentJobTitle", currentJobTitle), Map.entry("questions", questions),
                Map.entry("dailyDate", store.day()), Map.entry("dailySuccessfulCount", store.successfulToday()),
                Map.entry("dailyLimit", store.settings().dailyLimit()), Map.entry("hasUnconfirmed", store.unresolved()),
                Map.entry("resume", store.resume()));
    }

    public synchronized LinkedInStore.Settings save(LinkedInStore.Settings input) {
        if (busy.get()) {
            var old = store.settings();
            if (!Objects.equals(input.keywords(), old.keywords()) || !Objects.equals(input.location(), old.location())
                    || input.dailyLimit() != old.dailyLimit() || input.autoSubmit() != old.autoSubmit())
                throw LinkedInStore.invalid("任务运行时只能补充答案；修改投递条件请先停止任务");
        }
        return store.save(input);
    }
    public synchronized void requireIdle() { if (busy.get()) throw LinkedInStore.invalid("请先停止领英任务"); }
    public synchronized LinkedInStore.Resume upload(MultipartFile file) { requireIdle(); return store.upload(file); }
    public synchronized void reconcile(String jobId, boolean submitted) { requireIdle(); store.reconcile(jobId, submitted); }

    public synchronized void login(boolean checkOnly) {
        acquire(); phase = "login"; message = checkOnly ? "正在检查登录状态" : "正在打开领英登录窗口";
        executor.execute(() -> {
            try {
                openBrowser();
                if (!checkOnly) page.navigate("https://www.linkedin.com/login", new Page.NavigateOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED));
                LinkedInFlow flow = new LinkedInFlow(page);
                loggedIn = flow.loggedIn();
                phase = "idle";
                message = loggedIn ? "领英已登录，可开始投递" : "请在浏览器完成登录，再点击检查登录";
            } catch (Exception e) { fail("无法打开或检查领英，请检查 Chrome 和网络连接"); }
            finally { busy.set(false); }
        });
    }

    public synchronized void start() {
        var config = store.settings();
        if (config.keywords().isBlank() || config.location().isBlank()) throw LinkedInStore.invalid("请先填写领英岗位关键词和地区");
        if (!store.resume().ready()) throw LinkedInStore.invalid("请先上传用于领英申请的 PDF 简历");
        if (store.unresolved()) throw LinkedInStore.invalid("请先在领英核实结果待确认的投递记录");
        if (store.successfulToday() >= config.dailyLimit()) throw LinkedInStore.invalid("今日领英成功投递已达到上限");
        if (!loggedIn) throw LinkedInStore.invalid("请先登录领英并检查登录状态");
        acquire(); stopRequested = pauseRequested = skipRequested = confirmed = false;
        currentJobId = currentJobTitle = ""; questions = List.of(); phase = "searching"; message = "正在搜索 Easy Apply 岗位";
        executor.execute(() -> run(config));
    }

    public void stop() { if (busy.get()) { stopRequested = true; message = "正在停止；已点击提交的申请会先核实结果"; } }
    public void pause() { if (busy.get()) pauseRequested = true; }
    public synchronized void resume() {
        if (!busy.get() || !Set.of("paused", "questions", "unsupported").contains(phase)) throw LinkedInStore.invalid("当前任务无需继续");
        pauseRequested = false; message = "正在继续当前申请";
    }
    public synchronized void confirm(String jobId) {
        if (!busy.get() || !phase.equals("review") || !currentJobId.equals(jobId)) throw LinkedInStore.invalid("待确认岗位已变化，请刷新后检查");
        confirmed = true;
    }
    public void skip() {
        if (!busy.get() || !Set.of("questions", "unsupported", "review", "paused").contains(phase)) throw LinkedInStore.invalid("当前申请无法跳过");
        skipRequested = true; pauseRequested = false;
    }

    private void run(LinkedInStore.Settings config) {
        String runDay = store.day();
        try {
            openBrowser();
            LinkedInFlow flow = new LinkedInFlow(page);
            Set<String> visited = new HashSet<>();
            // A finite search run. A later explicit start can pick up new jobs without a polling loop.
            for (int index = 0; index < 10; index++) {
                guard();
                if (!runDay.equals(store.day()) || store.successfulToday() >= config.dailyLimit()) break;
                phase = "searching"; message = "正在搜索第 " + (index + 1) + " 页 Easy Apply 岗位";
                page.navigate("https://www.linkedin.com/jobs/search/?f_AL=true&keywords=" + encode(config.keywords())
                        + "&location=" + encode(config.location()) + "&start=" + index * 25,
                        new Page.NavigateOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED));
                page.waitForTimeout(1500); guard();
                String blocked = flow.blocker();
                if (blocked != null) { loggedIn = false; fail(blocked); return; }
                List<LinkedInFlow.Job> jobs = flow.jobs();
                if (jobs.isEmpty()) { message = "当前搜索页没有可识别的岗位；请在浏览器检查搜索结果"; break; }
                boolean newJobs = false;
                for (LinkedInFlow.Job job : jobs) {
                    guard();
                    if (!runDay.equals(store.day()) || store.successfulToday() >= config.dailyLimit()) break;
                    if (!visited.add(job.id())) continue;
                    newJobs = true;
                    if (store.shouldSkip(job.id())) continue;
                    currentJobId = job.id(); currentJobTitle = job.title(); questions = List.of(); skipRequested = confirmed = false;
                    phase = "applying"; message = "正在检查申请表";
                    page.navigate(job.url(), new Page.NavigateOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED));
                    page.waitForTimeout(800); guard();
                    try {
                        LinkedInFlow.Step opened = flow.open(this::guard);
                        if (opened.state().equals("blocked")) { loggedIn = false; fail(opened.message()); return; }
                        if (!opened.state().equals("opened")) { store.record(job.id(), job.title(), job.url(), opened.state(), opened.message()); continue; }
                        if (!apply(flow, job, config, runDay)) return;
                    } catch (Skipped e) { store.record(job.id(), job.title(), job.url(), "skipped", "用户跳过当前申请"); }
                    finally { skipRequested = false; }
                }
                if (!newJobs) break;
            }
            phase = "completed";
            message = store.successfulToday() >= config.dailyLimit() ? "今日领英成功投递已达到上限，任务已停止" : "本轮搜索已结束，可在投递记录查看结果";
        } catch (Stopped e) { phase = "stopped"; message = "领英投递已停止"; }
        catch (Exception e) {
            if (store.unresolved()) fail("提交结果待核实，请先在领英确认投递记录");
            else fail("领英页面操作中断，请检查浏览器页面后重新开始；成功记录已保留");
        } finally { questions = List.of(); pauseRequested = false; busy.set(false); }
    }

    private boolean apply(LinkedInFlow flow, LinkedInFlow.Job job, LinkedInStore.Settings config, String runDay) {
        while (true) {
            guard();
            if (!runDay.equals(store.day()) || store.successfulToday() >= config.dailyLimit()) return true;
            LinkedInFlow.Step step = flow.advance(store.settings().answers(), store.resumePath(), this::guard);
            if (step.state().equals("blocked")) { loggedIn = false; fail(step.message()); return false; }
            if (Set.of("questions", "unsupported").contains(step.state())) {
                waitForInput(step);
                if (skipRequested) { store.record(job.id(), job.title(), job.url(), "skipped", "用户跳过当前申请"); return true; }
                continue;
            }
            if (!step.state().equals("ready")) { fail(step.message()); return false; }
            if (!config.autoSubmit()) {
                phase = "review"; message = "请在浏览器检查申请内容，再确认提交这一份";
                confirmed = false;
                while (!confirmed && !skipRequested) { guard(); page.waitForTimeout(200); }
                if (skipRequested) { store.record(job.id(), job.title(), job.url(), "skipped", "用户跳过当前申请"); return true; }
            }
            guard();
            if (!runDay.equals(store.day())) return true;
            phase = "submitting"; message = "正在提交并等待领英确认";
            step = flow.submit(store.settings().answers(), store.resumePath(), this::guard,
                    () -> store.beginSubmission(job.id(), job.title(), job.url(), config.dailyLimit()));
            if (Set.of("questions", "unsupported").contains(step.state())) { waitForInput(step); continue; }
            if (step.state().equals("blocked")) { loggedIn = false; fail(step.message()); return false; }
            store.record(job.id(), job.title(), job.url(), step.state(), step.message());
            if (!step.state().equals("submitted")) { fail(step.message()); return false; }
            phase = "applying"; message = "申请已确认成功";
            page.waitForTimeout(1000);
            return true;
        }
    }

    private void waitForInput(LinkedInFlow.Step step) {
        questions = step.questions(); phase = step.state(); message = step.message(); pauseRequested = true;
        while (pauseRequested && !skipRequested) { if (stopRequested) throw new Stopped(); page.waitForTimeout(200); }
        if (stopRequested) throw new Stopped();
        if (skipRequested) throw new Skipped();
        questions = List.of(); phase = "applying";
    }
    private void guard() {
        if (stopRequested) throw new Stopped();
        if (skipRequested) throw new Skipped();
        if (pauseRequested) {
            String previous = phase; phase = "paused"; message = "领英任务已暂停";
            while (pauseRequested && !skipRequested) { if (stopRequested) throw new Stopped(); page.waitForTimeout(200); }
            if (stopRequested) throw new Stopped();
            if (skipRequested) throw new Skipped();
            phase = previous;
        }
    }
    private void acquire() {
        if (!busy.compareAndSet(false, true)) throw LinkedInStore.invalid("领英任务正在运行，请勿重复启动");
    }
    private void fail(String reason) { phase = "blocked"; message = reason; }
    private static String encode(String text) { return URLEncoder.encode(text, StandardCharsets.UTF_8); }

    private void openBrowser() throws Exception {
        if (page != null && !page.isClosed()) return;
        if (browser != null) { try { browser.close(); } catch (Exception ignored) {} browser = null; }
        if (playwright == null) {
            if (System.getProperty("playwright.cli.dir") == null && Files.isRegularFile(Path.of("build/patchright-driver/package/cli.js")))
                System.setProperty("playwright.cli.dir", Path.of("build/patchright-driver").toAbsolutePath().toString());
            playwright = Playwright.create();
        }
        Files.createDirectories(store.profile());
        var options = new BrowserType.LaunchPersistentContextOptions().setHeadless(false).setViewportSize(1280, 900);
        String executable = System.getProperty("getjobs.browser.executable", "");
        if (!executable.isBlank()) {
            Path path = Path.of(executable);
            if (!Files.isRegularFile(path)) throw new IllegalStateException("Browser unavailable");
            options.setExecutablePath(path);
        } else options.setChannel("chrome");
        browser = playwright.chromium().launchPersistentContext(store.profile(), options);
        browser.setDefaultTimeout(8000);
        browser.setDefaultNavigationTimeout(30000);
        page = browser.pages().isEmpty() ? browser.newPage() : browser.pages().getFirst();
    }

    @PreDestroy public void close() {
        stopRequested = true;
        executor.execute(() -> {
            if (browser != null) try { browser.close(); } catch (Exception ignored) {}
            if (playwright != null) try { playwright.close(); } catch (Exception ignored) {}
        });
        executor.shutdown();
        try { executor.awaitTermination(8, TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
    private static class Stopped extends RuntimeException {}
    private static class Skipped extends RuntimeException {}
}
