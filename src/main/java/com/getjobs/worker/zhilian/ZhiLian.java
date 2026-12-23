package com.getjobs.worker.zhilian;

import com.getjobs.application.entity.ZhilianJobDataEntity;
import com.getjobs.application.service.ZhilianService;
import com.getjobs.worker.utils.Job;
import com.getjobs.worker.utils.JobUtils;
import com.getjobs.worker.utils.PlaywrightUtil;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.TimeoutError;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.WaitUntilState;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * @author loks666
 * 项目链接: <a href="https://github.com/loks666/get_jobs">https://github.com/loks666/get_jobs</a>
 * 智联招聘自动投递 - Playwright版本
 */
@Slf4j
@Component
@Scope("prototype")
@RequiredArgsConstructor
public class ZhiLian {
    @Setter private com.getjobs.worker.service.JobSearchCriteria unifiedCriteria;
    @Setter private com.getjobs.worker.service.MatchRules.Context matchContext;
    @Setter private com.getjobs.worker.service.SearchCursor cursor;
    private String currentScope;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.getjobs.worker.service.DeliveryAttemptStore attempts;

    @Setter
    private Page page;

    @Setter
    private ZhilianConfig config;

    @Setter
    private String preferredResumeName;
    @Setter private Runnable confirmedDeliveryCallback;

    @Setter
    private ProgressCallback progressCallback;

    @Setter
    private Supplier<Boolean> shouldStopCallback;

    private final List<Job> resultList = new ArrayList<>();
    private boolean isLimit = false;
    private boolean needsAttention;
    private String stopReason;
    public String getStopReason() { return stopReason != null ? stopReason : isLimit ? "智联今日投递已达上限" : null; }
    private int maxPage = 500;

    private static final String SEARCH_URL = "https://www.zhaopin.com/jobs/?jl=";
    private static final String APPLY_WORKFLOW = ".a-job-apply-workflow:visible";
    private static final String APPLY_SUCCESS = ".a-job-apply-success-message-panel:visible";
    private static final String APPLY_BLOCKERS = """
            .a-job-apply-workflow-cover:visible, .a-job-apply-resume-selection-panel:visible,
            .a-job-apply-resume-creation-panel:visible, .a-job-apply-error-message-panel:visible,
            .a-job-apply-block-panel:visible, .a-job-apply-invite-code-panel:visible
            , .a-attachment-select:visible
            """;
    private static final Pattern APPLY_BUTTON = Pattern.compile("^(立即投递|已投递|继续沟通)$");

    private final ZhilianService zhilianService;

    private static class PageJob {
        int index;
        String jobId;
        String jobTitle;
        String companyName;

        PageJob(int index, String jobId, String jobTitle, String companyName) {
            this.index = index;
            this.jobId = jobId;
            this.jobTitle = jobTitle;
            this.companyName = companyName;
        }
    }

    /**
     * 进度回调接口
     */
    @FunctionalInterface
    public interface ProgressCallback {
        void accept(String message, Integer current, Integer total);
    }

    /**
     * 准备工作：加载配置、初始化数据
     */
    public void prepare() {
        log.info("智联招聘准备工作开始...");
        resultList.clear();
        isLimit = false;
        needsAttention = false;
        stopReason = null;
        log.info("智联招聘准备工作完成");
    }

    /**
     * 执行投递任务
     * @return 投递数量
     */
    public int execute() {
        log.info("智联招聘投递任务开始...");
        long startTime = System.currentTimeMillis();

        try {
            // 遍历所有关键词进行投递
            var searches=config.getKeywords();
            if(searches==null||searches.isEmpty()){requireAttention("智联未配置搜索关键词");return 0;}
            for (int k=0;k<searches.size();k++) {
                String keyword=searches.get(k);
                if(com.getjobs.worker.utils.DeliveryRoundBudget.reached())break;
                if (needsAttention) {
                    break;
                }
                if (shouldStop() || isLimit) {
                    sendProgress("用户取消投递或已达上限", null, null);
                    break;
                }

                String baseUrl = buildSearchUrl(keyword);
                currentScope=keyword+"|"+baseUrl;
                if(cursor!=null&&!cursor.accepts(currentScope))continue;
                deliverByKeyword(keyword, baseUrl);
                if(cursor!=null&&!needsAttention&&!isLimit&&!shouldStop()&&!com.getjobs.worker.utils.DeliveryRoundBudget.yielded())
                    cursor.nextScope(k+1<searches.size()?searches.get(k+1)+"|"+buildSearchUrl(searches.get(k+1)):null);
            }

            if(cursor!=null&&!needsAttention&&!isLimit&&!shouldStop()&&!com.getjobs.worker.utils.DeliveryRoundBudget.yielded())cursor.complete();
            long duration = System.currentTimeMillis() - startTime;
            String message = String.format("智联招聘投递完成，共投递%d个岗位，用时%s",
                resultList.size(), formatDuration(duration));
            log.info(message);
            sendProgress(message, null, null);

            if (!resultList.isEmpty()) {
                log.info("新投递公司如下:");
                resultList.forEach(job -> log.info(job.toString()));
            } else {
                log.info("未投递新的岗位...");
            }

        } catch (Exception e) {
            log.error("智联招聘投递过程出现异常", e);
            requireAttention("投递出现异常: " + e.getMessage());
        }

        return resultList.size();
    }

    /**
     * 按关键词投递
     */
    private void deliverByKeyword(String keyword, String baseUrl) {
        if (isLimit) {
            return;
        }

        try {
            log.info("开始投递关键词: {}", keyword);
            sendProgress("正在搜索关键词: " + keyword, null, null);

            page.navigate(baseUrl, new Page.NavigateOptions()
                    .setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(20000));
            if (page.url().startsWith("https://www.zhaopin.com/jobs/")) {
                deliverSplitSearch();
                return;
            }
            if(matchContext!=null){
                requireAttention(page.url().contains("login.zhaopin.com")?"@waiting_login":"智联旧列表无法逐条核对岗位编号，请切换分栏列表");
                return;
            }
            if (!page.url().startsWith("https://www.zhaopin.com/sou/")) {
                requireAttention("智联跳出了搜索页，请检查登录或访问验证。");
                return;
            }
            PlaywrightUtil.sleep(2);

            // 在搜索框输入关键词并触发搜索（Enter键更稳健）
            try {
                Locator keywordInput = findKeywordInput();
                if (keywordInput == null || keywordInput.count() == 0) {
                    log.warn("未找到搜索输入框，跳过关键词: {}", keyword);
                    return;
                }
                keywordInput.fill("");
                keywordInput.fill(keyword);
                try { keywordInput.press("Enter"); } catch (Exception ignored) {}
                PlaywrightUtil.sleep(2);
            } catch (Exception e) {
                log.warn("搜索框输入关键词失败，跳过当前关键词: {}", e.getMessage());
                return;
            }

            // 等待岗位列表加载（CSS选择器）
            try {
                page.waitForSelector("div.joblist-box__item",
                    new Page.WaitForSelectorOptions().setTimeout(10_000));
            } catch (Exception e) {
                log.warn("等待岗位列表超时，跳过当前关键词");
                return;
            }

            // 遍历所有页面：仅以“下一页”按钮禁用状态为主，最多50页
            int pageNum = 1;
            while (pageNum <= 50) {
                if(com.getjobs.worker.utils.DeliveryRoundBudget.reached())break;
                if (shouldStop() || isLimit) {
                    sendProgress("用户取消投递或已达上限", null, null);
                    return;
                }

                log.info("开始投递【{}】关键词，第【{}】页...", keyword, pageNum);
                sendProgress(String.format("正在投递第%d页", pageNum), pageNum, 50);

                // 等待岗位列表出现（CSS选择器）
                try {
                    page.waitForSelector("div.positionlist",
                        new Page.WaitForSelectorOptions().setTimeout(10_000));
                } catch (Exception e) {
                    log.warn("等待岗位列表失败，刷新页面重试");
                    page.reload();
                    PlaywrightUtil.sleep(1);
                }

                // 投递当前页面
                if (!deliverCurrentPage(keyword)) {
                    break;
                }

                PlaywrightUtil.sleep(2);

                // 判断是否还有下一页
                if (isNextDisabled()) {
                    log.info("下一页按钮不可点击，结束翻页");
                    break;
                }

                // 点击下一页
                Locator nextBtn = page.locator("a.soupager__btn:has-text(\"下一页\")");
                if (nextBtn.count() > 0) {
                    try { nextBtn.first().scrollIntoViewIfNeeded(); } catch (Exception ignored) {}
                    nextBtn.first().click();
                    PlaywrightUtil.sleep(2);
                    pageNum++;
                } else {
                    log.info("未找到下一页按钮，结束翻页");
                    break;
                }
            }

            log.info("关键词【{}】投递完成", keyword);
        } catch (Exception e) {
            log.error("投递关键词【{}】时出现异常", keyword, e);
            requireAttention("智联搜索或翻页异常：" + e.getMessage());
        }
    }

    private void deliverSplitSearch() {
        Locator cards = page.locator(".job-list-panel .job-card");
        Locator summary = page.locator(".job-detail-summary");
        Locator apply = summary.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName(APPLY_BUTTON))
                .and(page.locator("button:not(.job-detail-summary__prechat)"));
        Locator success = page.locator(APPLY_SUCCESS).or(page.getByText("已向对方发送简历和打招呼语",
                new Page.GetByTextOptions().setExact(true)).and(page.locator(":visible"))).first();
        Locator workflow = page.locator(APPLY_WORKFLOW).first();
        Set<String> visited = new HashSet<>();

        try {
            cards.first().waitFor(new Locator.WaitForOptions().setTimeout(10000));
        } catch (TimeoutError e) {
            requireAttention("智联没有加载出岗位。请检查搜索结果或登录状态。");
            return;
        }

        for (int i = 0; !shouldStop(); i++) {
            if(com.getjobs.worker.utils.DeliveryRoundBudget.reached())return;
            if (i >= cards.count() && !loadMoreSplitCards(cards)) break;
            Locator card = cards.nth(i);
            Locator link = card.locator("a.job-card__name[href*='/jobdetail/']");
            Locator titleNode = link.count() == 1 ? link : card.locator(".job-card__title-clamp .vue-clamp__text");
            String fullTitle = "";
            if (titleNode.count() == 1) {
                fullTitle = titleNode.getAttribute("aria-label");
                if (fullTitle == null || fullTitle.isBlank()) fullTitle = titleNode.getAttribute("title");
                if (fullTitle == null || fullTitle.isBlank()) fullTitle = titleNode.innerText();
            }
            String title = fullTitle.strip();
            String company = safeGetText(card, ".job-card__company-name").strip();
            if (title.isEmpty() || company.isEmpty()) {
                continue;
            }
            if (config.getKeywords().stream().noneMatch(keyword -> com.getjobs.worker.utils.JobUtils.matchesRequestedTitle(title, keyword))) continue;

            ZhilianJobDataEntity job = new ZhilianJobDataEntity();
            job.setJobTitle(title);
            job.setCompanyName(company);
            String href;
            if (link.count() == 1) {
                href = link.getAttribute("href");
            } else {
                if (!selectSplitCard(card, summary, apply, job)) return;
                Locator detail = page.locator("a.job-detail-view-more[href*='/jobdetail/']");
                if (detail.count() != 1) {
                    com.getjobs.worker.utils.PlatformPageDiagnostics.capture(page, "zhilian-detail");
                    requireAttention("智联未找到所选岗位的详情链接，已停止。");
                    return;
                }
                href = detail.getAttribute("href");
            }
            String id = extractJobIdFromLink(href);
            if (id == null || !visited.add(id)) continue;
            job.setJobId(id);
            job.setJobLink(href);
            job.setSalary(safeGetText(card, ".job-card__salary").strip());
            job.setLocation(safeGetText(card, ".job-card__location").strip());
            if (!zhilianService.existsByJobId(id)) {
                zhilianService.insertJob(job);
            }
            if (unifiedCriteria != null) {
                String excluded = unifiedCriteria.exclusion(job.getJobTitle(), job.getLocation(), job.getSalary());
                if (excluded != null) { log.info("统一条件跳过 | {} | {}", job.getJobTitle(), excluded); continue; }
            }
            if(cursor!=null){
                cursor.at(currentScope,1,i,id);
                if(cursor.visited(id))continue;
            }
            if (!deliverSplitCard(card, summary, apply, success, workflow, job)) {
                return;
            }
            if(cursor!=null)cursor.finish(id);
        }
        if (visited.isEmpty() && !shouldStop()) {
            com.getjobs.worker.utils.PlatformPageDiagnostics.capture(page, "zhilian");
            Locator first = cards.first();
            log.warn("智联岗位卡片解析失败：卡片数={}，首卡标题节点数={}，首卡详情链接数={}",
                    cards.count(), first.locator(".job-card__name").count(),
                    first.locator("a[href*='/jobdetail/']").count());
            requireAttention("智联已加载岗位，但无法识别岗位详情链接，已停止本轮。");
        }
    }

    private boolean loadMoreSplitCards(Locator cards) {
        if (page.locator(".job-split-layout__left").count() == 0 || cards.count() == 0) return false;
        Locator end = page.locator(".job-list-panel__status--more").filter(new Locator.FilterOptions().setHasText("没有更多了"));
        if (end.isVisible()) return false;
        if (page.locator(".job-list-login-gate").isVisible()) return requireAttention("@waiting_login");
        int previous = cards.count();
        cards.last().evaluate("""
                el => {
                  el.scrollIntoView({block:'end'});
                  for (let parent = el.parentElement; parent && parent !== document.body; parent = parent.parentElement) {
                    if (parent.scrollHeight > parent.clientHeight) parent.scrollTop = parent.scrollHeight;
                  }
                }
                """);
        try {
            page.waitForCondition(() -> cards.count() > previous || end.isVisible() || shouldStop(),
                    new Page.WaitForConditionOptions().setTimeout(8000));
            return !shouldStop() && cards.count() > previous;
        } catch (TimeoutError e) {
            return requireAttention("智联加载更多岗位未返回明确结果，请检查列表状态");
        }
    }

    private boolean deliverSplitCard(Locator card, Locator summary, Locator apply, Locator success,
                                     Locator workflow, ZhilianJobDataEntity job) {
        if (workflow.isVisible()) {
            return requireAttention("智联投递窗口需要手动处理。请检查登录、验证或默认简历。");
        }
        String id=job.getJobId();
        if(matchContext!=null&&attempts.seen(matchContext,"zhilian",id))return true;
        if (!selectSplitCard(card, summary, apply, job)) return false;

        if (apply.innerText().strip().equals("已投递")) {
            zhilianService.markDeliveredByJobId(job.getJobId());
            return true;
        }
        if (apply.innerText().strip().equals("继续沟通")) return true;
        if (shouldStop()) {
            return false;
        }
        if(matchContext!=null){
            Locator detail=summary.locator("xpath=ancestor::*[contains(concat(' ', normalize-space(@class), ' '), ' job-detail-modules ')][1]");
            String meta=summary.innerText();
            var candidate=new com.getjobs.worker.service.MatchRules.Job(id,job.getJobTitle(),job.getCompanyName(),
                    job.getSalary(),meta,meta,safeGetText(detail,".job-company-info__industry"),
                    detail.count()==1?detail.innerText():"");
            if(!attempts.evaluate(matchContext,candidate,unifiedCriteria).allow())return true;
            if(shouldStop()||!matchesSplitDetailId(id)||!card.getAttribute("class").contains("job-card--active")
                    ||!matchesSplitDetailCompany(summary,job.getCompanyName())||!apply.innerText().strip().matches("投递简历|立即投递|申请职位"))
                return requireAttention("智联投递前岗位或按钮发生变化，请核对当前详情");
            if(!attempts.begin(matchContext,"zhilian",id,job.getJobTitle(),job.getCompanyName(),job.getJobLink()))return true;
        }
        try {
            return submitAndVerify(summary,apply,success,workflow,job);
        } finally {
            if(matchContext!=null)attempts.uncertain("zhilian",id,"已尝试申请，请核对智联投递记录");
        }
    }

    private boolean submitAndVerify(Locator summary,Locator apply,Locator success,Locator workflow,ZhilianJobDataEntity job) {
        try {
            apply.click(new Locator.ClickOptions().setTimeout(4000));
            Locator blocker = page.locator(APPLY_BLOCKERS).first();
            page.waitForCondition(() -> success.isVisible()
                            || hasAppliedSplitState(apply)
                            || blocker.isVisible() || shouldStop(),
                    new Page.WaitForConditionOptions().setTimeout(8000));
            if (workflow.locator(".a-attachment-select:visible").count() > 0) {
                if(matchContext!=null&&!matchesSplitDetailId(job.getJobId()))return requireAttention("智联投递目标变化，请核对");
                if (!submitSelectedResume(workflow)) return false;
                page.waitForCondition(() -> success.isVisible()
                                || hasAppliedSplitState(apply) || shouldStop(),
                        new Page.WaitForConditionOptions().setTimeout(10000));
            }
        } catch (TimeoutError e) {
            com.getjobs.worker.utils.PlatformPageDiagnostics.capture(page, "zhilian-submit");
            return requireAttention("智联未返回投递确认，请核对平台投递记录。");
        }
        if (!success.isVisible() && !hasAppliedSplitState(apply)) {
            com.getjobs.worker.utils.PlatformPageDiagnostics.capture(page, "zhilian-submit");
            return requireAttention("智联需要手动处理或核对本次申请，请检查站内投递窗口。");
        }

        if(matchContext!=null){
            if(!matchesSplitDetailId(job.getJobId())||!matchesSplitDetailCompany(summary,job.getCompanyName()))
                return requireAttention("智联回执对应岗位发生变化，请核对");
            attempts.confirmed("zhilian",job.getJobId(),"智联已确认当前岗位投递");
        }
        Job delivered = new Job();
        delivered.setHref(job.getJobLink());
        delivered.setJobName(job.getJobTitle());
        delivered.setCompanyName(job.getCompanyName());
        resultList.add(delivered);
        zhilianService.markDeliveredByJobId(job.getJobId());
        if (confirmedDeliveryCallback != null) confirmedDeliveryCallback.run();
        sendProgress("智联已确认投递 | 公司：" + job.getCompanyName() + " | 岗位：" + job.getJobTitle() + " | jobId：" + job.getJobId(), null, null);
        if (success.isVisible()) {
            Locator stay = page.locator("button.deliver-greeting-modal__btn--secondary:visible");
            if (stay.count() == 1 && stay.innerText().strip().equals("留在此页")) {
                stay.click(new Locator.ClickOptions().setTimeout(2000));
                success.waitFor(new Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN).setTimeout(3000));
            }
            Locator close = page.locator(".a-job-apply-workflow-close").filter(
                    new Locator.FilterOptions().setHas(success)).locator(".a-dialog__close:visible").first();
            if (close.isVisible()) {
                try {
                    close.click(new Locator.ClickOptions().setTimeout(2000));
                    workflow.waitFor(new Locator.WaitForOptions()
                            .setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN).setTimeout(2000));
                } catch (TimeoutError e) {
                    return requireAttention("这份申请已确认，关闭智联的结果窗口后可继续投递。");
                }
            }
        }
        if (workflow.isVisible()) {
            return requireAttention("这份申请已确认，关闭智联的结果窗口后可继续投递。");
        }
        return !shouldStop();
    }

    private boolean hasAppliedSplitState(Locator apply) {
        if (apply.count() != 1) return false;
        String state = apply.innerText().strip();
        return state.equals("已投递") || state.equals("继续沟通");
    }

    private boolean submitSelectedResume(Locator workflow) {
        if (preferredResumeName == null || preferredResumeName.isBlank()) {
            return requireAttention("智联需要选择投递简历，请先指定本次使用的简历名称。");
        }
        Locator items = workflow.locator(".a-attachment-select__item");
        Locator selected = null;
        for (int i = 0; i < items.count(); i++) {
            Locator item = items.nth(i);
            if (item.locator(".attachment-name").innerText().strip().equals(preferredResumeName)) {
                if (selected != null) return requireAttention("智联存在多份同名简历，请在网站确认本次材料。");
                selected = item;
            }
        }
        if (selected == null) return requireAttention("智联未找到指定简历：" + preferredResumeName);
        selected.click(new Locator.ClickOptions().setTimeout(3000));
        Locator target = selected;
        page.waitForCondition(() -> target.getAttribute("class").contains("is-active"),
                new Page.WaitForConditionOptions().setTimeout(3000));
        if (shouldStop()) return false;
        // 只选择本次材料，不操作“每次投递默认发送该简历”。
        workflow.locator(".a-attachment-select__action-btn__delivery").click(new Locator.ClickOptions().setTimeout(4000));
        sendProgress("智联本次投递使用：" + preferredResumeName, null, null);
        return true;
    }

    private boolean selectSplitCard(Locator card, Locator summary, Locator apply, ZhilianJobDataEntity job) {
        try {
            if (!card.getAttribute("class").contains("job-card--active")) {
                card.locator(".job-card__location").click(new Locator.ClickOptions().setTimeout(4000));
            }
            page.waitForCondition(() -> card.getAttribute("class").contains("job-card--active")
                            && safeGetText(summary, ".job-detail-summary__title-text").strip().equals(job.getJobTitle())
                            && matchesSplitDetailCompany(summary, job.getCompanyName())
                            && matchesSplitDetailId(job.getJobId())
                            && apply.count() == 1 && apply.isVisible(),
                    new Page.WaitForConditionOptions().setTimeout(5000));
        } catch (TimeoutError e) {
            com.getjobs.worker.utils.PlatformPageDiagnostics.capture(page, "zhilian-selection");
            return requireAttention("智联未能确认选中岗位的详情或投递按钮，已停止本轮。");
        }
        return true;
    }

    private boolean matchesSplitDetailCompany(Locator summary, String company) {
        if (safeGetText(summary, ".job-detail-summary__company-name").strip().equals(company)) return true;
        // Staffing jobs show the client in the summary. Verify the posting employer in this detail pane.
        Locator detail = summary.locator("xpath=ancestor::*[contains(concat(' ', normalize-space(@class), ' '), ' job-detail-modules ')][1]");
        return detail.count() == 1 && safeGetText(detail, ".job-company-info__name").strip().equals(company);
    }

    private boolean matchesSplitDetailId(String expectedId) {
        if (expectedId == null) return true; // No-anchor cards obtain their ID only after selecting the detail.
        Locator detailLink = page.locator("a.job-detail-view-more[href*='/jobdetail/']");
        return (matchContext==null && detailLink.count() == 0) || (detailLink.count() == 1
                && expectedId.equals(extractJobIdFromLink(detailLink.getAttribute("href"))));
    }

    private boolean requireAttention(String message) {
        needsAttention = true;
        stopReason = message;
        log.warn(message);
        sendProgress(message, null, null);
        return false;
    }

    /**
     * 投递当前页面的所有职位
     * @return 是否继续投递下一页
     */
    private boolean deliverCurrentPage(String keyword) {
        try {
            page.waitForSelector("div.joblist-box__item",
                    new Page.WaitForSelectorOptions().setTimeout(15000));

            if (checkIsLimit()) {
                sendProgress("用户取消投递或已达上限", null, null);
                return false;
            }

            Locator cards = page.locator("div.joblist-box__item");
            int count = cards.count();
            log.info("检测到当前页岗位数量: {}", count);

            List<PageJob> jobs = new ArrayList<>();
            // 统一采集当前页岗位后再保存（不在循环中逐个入库）
            List<ZhilianJobDataEntity> toInsert = new ArrayList<>();

            for (int i = 0; i < count; i++) {
                if (shouldStop()) {
                    sendProgress("用户取消投递或已达上限", null, null);
                    return false;
                }

                Locator card = cards.nth(i);
                String jobTitle = safeGetText(card, "a.jobinfo__name");
                String jobLink = null;
                try { jobLink = card.locator("a.jobinfo__name").getAttribute("href"); } catch (Exception ignored) {}
                String salary = safeGetText(card, "p.jobinfo__salary");
                String location = safeGetText(card, "div.jobinfo__other-info div.jobinfo__other-info-item > span");
                String experience = safeGetText(card, "div.jobinfo__other-info-item:nth-child(2)");
                String degree = safeGetText(card, "div.jobinfo__other-info-item:nth-child(3)");
                String companyName = safeGetText(card, "div.companyinfo__name");

                String jobId = extractJobIdFromLink(jobLink);

                try {
                    String jid = jobId == null ? "" : jobId.trim();
                    String jtitle = jobTitle == null ? "" : jobTitle.trim();
                    if (jid.isEmpty() || jtitle.isEmpty()) {
                        log.info("岗位缺少jobId或jobTitle，跳过采集：title={}，company={}", jtitle, companyName);
                    } else {
                        boolean exists = false;
                        try { exists = zhilianService.existsByJobId(jid); } catch (Exception checkEx) {
                            log.warn("查询jobId是否已存在失败: {}", checkEx.getMessage());
                        }
                        if (exists) {
                            log.info("jobId已存在，跳过采集：jobId={}，title={}", jid, jtitle);
                        } else {
                            ZhilianJobDataEntity entity = new ZhilianJobDataEntity();
                            entity.setJobId(jid);
                            entity.setJobTitle(jtitle);
                            entity.setJobLink(jobLink);
                            entity.setSalary(salary);
                            entity.setLocation(location);
                            entity.setExperience(experience);
                            entity.setDegree(degree);
                            entity.setCompanyName(companyName);
                            entity.setDeliveryStatus("未投递");
                            toInsert.add(entity);
                        }
                    }
                } catch (Exception ex) {
                    log.warn("采集岗位数据失败: {}", ex.getMessage());
                }

                if (unifiedCriteria != null) {
                    String excluded = unifiedCriteria.exclusion(jobTitle, location, salary);
                    if (excluded != null) { log.info("统一条件跳过 | {} | {}", jobTitle, excluded); continue; }
                }
                jobs.add(new PageJob(i, jobId, jobTitle, companyName));
            }

            // 统一保存采集到的一整页岗位
            if (!toInsert.isEmpty()) {
                for (ZhilianJobDataEntity entity : toInsert) {
                    try {
                        zhilianService.insertJob(entity);
                        log.info("已保存岗位数据：jobId={}，title={}，company={}", entity.getJobId(), entity.getJobTitle(), entity.getCompanyName());
                    } catch (Exception ex) {
                        log.warn("保存岗位数据失败: {}", ex.getMessage());
                    }
                }
            }

            for (PageJob pj : jobs) {
                if(com.getjobs.worker.utils.DeliveryRoundBudget.reached())return true;
                if (shouldStop()) {
                    sendProgress("用户取消投递或已达上限", null, null);
                    return false;
                }

                Locator card = page.locator("div.joblist-box__item").nth(pj.index);
                Locator applyBtn = card.locator("button.collect-and-apply__btn");
                if (applyBtn.count() == 0) {
                    log.info("岗位【{}】未找到立即投递按钮，跳过", pj.jobTitle);
                    continue;
                }
                try {
                    // 点击前：注册监听器，统一关闭由当前页面打开的新窗口（弹出页）
                    java.util.function.Consumer<Page> closer = (Page newPage) -> {
                        try {
                            // 只关闭由当前 page 打开的子窗口，避免误伤
                            if (newPage.opener() == page) {
                                try { newPage.waitForLoadState(); } catch (Exception ignored) {}
                                try { PlaywrightUtil.sleep(200); } catch (Exception ignored) {}
                                try { newPage.close(); } catch (Exception ignored) {}
                            }
                        } catch (Exception ignored) {}
                    };
                    page.context().onPage(closer);

                    // 仅通过监听器捕捉并关闭由当前页打开的新窗口，避免与 waitForPopup 产生竞态
                    try {
                        applyBtn.click(); /* 点击投递按钮（关键定位注释：delivery-click-line）*/
                    } finally {
                        // 取消监听，避免影响后续流程
                        try { page.context().offPage(closer); } catch (Exception ignored) {}
                    }

                    try {
                        if (pj.jobId != null && !pj.jobId.isEmpty()) {
                            zhilianService.markDeliveredByJobId(pj.jobId);
                            log.info("已标记投递：jobId={}，title={}，company={}", pj.jobId, pj.jobTitle, pj.companyName);
                        } else if (pj.jobTitle != null && pj.companyName != null) {
                            zhilianService.markDeliveredByTitleAndCompany(pj.jobTitle, pj.companyName);
                            log.info("已标记投递：title={}，company={}", pj.jobTitle, pj.companyName);
                        }
                    } catch (Exception ex) {
                        log.warn("更新投递状态失败: {}", ex.getMessage());
                    }
                } catch (Exception clickEx) {
                    log.warn("投递失败，继续下一个岗位: {}", clickEx.getMessage());
                }

                if (checkIsLimit()) {
                    sendProgress("用户取消投递或已达上限", null, null);
                    return false;
                }
            }

            return true;
        } catch (Exception e) {
            log.error("投递当前页面失败", e);
            try {
                saveCurrentPageHtml();
                log.info("已保存当前页面到 src/main/java/com/getjobs/worker/zhilian/page.html 以便排查");
            } catch (Exception saveEx) {
                log.warn("保存当前页面HTML失败: {}", saveEx.getMessage());
            }
            return false;
        }
    }

    /**
     * 处理投递弹窗
     */
    private void handleDeliveryDialog() {
        try {
            // 获取所有页面
            List<Page> pages = page.context().pages();
            if (pages.size() < 2) {
                log.warn("未检测到投递弹窗页面");
                return;
            }

            // 切换到最新打开的页面（投递弹窗）
            Page dialogPage = pages.get(pages.size() - 1);

            try {
                // 检查投递结果（CSS选择器）
                Locator deliverResult = dialogPage.locator("div.deliver-dialog");
                if (deliverResult.count() > 0) {
                    String text = deliverResult.textContent();
                    if (text != null && text.contains("申请成功")) {
                        log.info("岗位申请成功！");
                    }
                }
            } catch (Exception e) {
                log.debug("读取投递结果失败: {}", e.getMessage());
            }

            // 关闭弹窗
            try {
                Locator closeButton = dialogPage.locator("img[title='close-icon']");
                if (closeButton.count() > 0) {
                    closeButton.click();
                    PlaywrightUtil.sleep(1);
                }
            } catch (Exception e) {
                log.debug("关闭投递弹窗失败: {}", e.getMessage());
                if (checkIsLimit()) {
                    return;
                }
            }

            // 投递相似职位
            deliverSimilarJobs(dialogPage);

            // 关闭弹窗页面
            try {
                dialogPage.close();
            } catch (Exception e) {
                log.debug("关闭弹窗页面失败: {}", e.getMessage());
            }

        } catch (Exception e) {
            log.error("处理投递弹窗失败", e);
        }
    }

    /**
     * 投递相似职位
     */
    private void deliverSimilarJobs(Page dialogPage) {
        if (unifiedCriteria != null) {
            log.info("相似岗位未提供逐岗城市核验，跳过推荐批量投递。");
            return;
        }
        try {
            // 全选相似职位
            Locator selectAllCheckbox = dialogPage.locator("div.applied-select-all input");
            if (selectAllCheckbox.count() > 0 && !selectAllCheckbox.isChecked()) {
                selectAllCheckbox.click();
                PlaywrightUtil.sleep(1);
            }

            // 获取相似职位列表
            Locator jobs = dialogPage.locator("div.recommend-job");
            int jobCount = jobs.count();

            if (jobCount == 0) {
                log.info("没有匹配到相似职位");
                return;
            }

            // 记录相似职位信息
            for (int i = 0; i < jobCount; i++) {
                try {
                    Locator jobElement = jobs.nth(i);
                    String jobName = safeGetText(jobElement, ".recommend-job__position");
                    String salary = safeGetText(jobElement, "span.recommend-job__demand__salary");
                    String years = safeGetText(jobElement, "span.recommend-job__demand__experience").replace("\n", " ");
                    String education = safeGetText(jobElement, "span.recommend-job__demand__educational").replace("\n", " ");
                    String companyName = safeGetText(jobElement, ".recommend-job__cname");
                    String companyTag = safeGetText(jobElement, ".recommend-job__demand__cinfo").replace("\n", " ");

                    Job job = new Job();
                    job.setJobName(jobName);
                    job.setSalary(salary);
                    job.setCompanyTag(companyTag);
                    job.setCompanyName(companyName);
                    job.setJobInfo(years + "·" + education);

                    log.info("投递【{}】公司【{}】岗位，薪资【{}】，要求【{}·{}】，规模【{}】",
                        companyName, jobName, salary, years, education, companyTag);
                    resultList.add(job);
                } catch (Exception e) {
                    log.debug("记录相似职位信息失败: {}", e.getMessage());
                }
            }

            // 点击投递按钮
            Locator postButton = dialogPage.locator("div.applied-select-all button");
            if (postButton.count() > 0) {
                postButton.click();
                PlaywrightUtil.sleep(2);
                log.info("相似职位投递成功！");
            }

        } catch (Exception e) {
            log.error("投递相似职位异常: {}", e.getMessage());
        }
    }

    /**
     * 检查是否达到投递上限
     */
    private boolean checkIsLimit() {
        try {
            PlaywrightUtil.sleep(1);
            Locator result = page.locator("//div[@class='a-job-apply-workflow']");
            if (result.count() > 0) {
                String text = result.textContent();
                if (text != null && text.contains("达到上限")) {
                    log.info("今日投递已达上限！");
                    isLimit = true;
                    return true;
                }
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 设置最大页数（已废弃：使用“下一页不可点击”+最多50页）
     */
    private void setMaxPages() {
        // 保留方法避免旧调用报错，但不再依赖输入框改页码
        maxPage = 50;
    }

    /**
     * 构建带筛选的搜索地址
     */
    private String buildSearchUrl(String keyword) {
        return SEARCH_URL + config.getCityCode()
                + "&kw=" + URLEncoder.encode(keyword, StandardCharsets.UTF_8)
                + JobUtils.appendParam("sl", config.getSalary());
    }

    /**
     * 查找搜索关键词输入框（多候选选择器，提高鲁棒性）
     */
    private Locator findKeywordInput() {
        String[] candidates = new String[] {
            "input[placeholder*='职位']",
            "input[placeholder*='公司']",
            "input[name='kw']",
            "input[type='text']",
            "input[class*='search'], input[class*='sou'], input[class*='input']"
        };
        for (String sel : candidates) {
            try {
                Locator lc = page.locator(sel);
                if (lc != null && lc.count() > 0) {
                    return lc.first();
                }
            } catch (Exception ignored) {}
        }
        return null;
    }

    /**
     * 判断“下一页”是否不可点击
     */
    private boolean isNextDisabled() {
        try {
            Locator nextBtn = page.locator("a.soupager__btn:has-text(\"下一页\")");
            if (nextBtn.count() == 0) return true;
            String cls = null;
            try { cls = nextBtn.first().getAttribute("class"); } catch (Exception ignored) {}
            String disabledAttr = null;
            try { disabledAttr = nextBtn.first().getAttribute("disabled"); } catch (Exception ignored) {}
            if (cls != null && cls.contains("soupager__btn--disable")) return true;
            return disabledAttr != null && ("disabled".equalsIgnoreCase(disabledAttr) || "true".equalsIgnoreCase(disabledAttr));
        } catch (Exception e) {
            return false;
        }
    }

    private String extractJobIdFromLink(String link) {
        if (link == null) return null;
        try {
            int i = link.indexOf("jobdetail/");
            int j = link.lastIndexOf(".htm");
            if (i >= 0 && j > i) {
                return link.substring(i + "jobdetail/".length(), j);
            }
        } catch (Exception ignored) {}
        return null;
    }

    /**
     * 安全获取文本内容
     */
    private String safeGetText(Locator parent, String selector) {
        try {
            Locator element = parent.locator(selector);
            if (element.count() > 0) {
                return element.textContent();
            }
        } catch (Exception e) {
            log.debug("获取文本失败: {}", e.getMessage());
        }
        return "";
    }

    /**
     * 格式化时长
     */
    private String formatDuration(long millis) {
        long seconds = millis / 1000;
        long minutes = seconds / 60;
        long hours = minutes / 60;

        if (hours > 0) {
            return String.format("%d小时%d分钟", hours, minutes % 60);
        } else if (minutes > 0) {
            return String.format("%d分钟%d秒", minutes, seconds % 60);
        } else {
            return String.format("%d秒", seconds);
        }
    }

    /**
     * 将当前页面内容保存到项目内 page.html，覆盖原文件
     */
    private void saveCurrentPageHtml() {
        try {
            String html = page.content();
            java.nio.file.Path path = java.nio.file.Paths.get("src/main/java/com/getjobs/worker/zhilian/page.html");
            java.nio.file.Files.createDirectories(path.getParent());
            java.nio.file.Files.write(path, html.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new RuntimeException("写入 page.html 失败", e);
        }
    }

    /**
     * 发送进度消息
     */
    private void sendProgress(String message, Integer current, Integer total) {
        if (progressCallback != null) {
            progressCallback.accept(message, current, total);
        }
    }

    /**
     * 检查是否应该停止
     */
    private boolean shouldStop() {
        return com.getjobs.worker.utils.JobUtils.reachedDeliveryLimit(resultList.size()) || (shouldStopCallback != null && shouldStopCallback.get());
    }
}
