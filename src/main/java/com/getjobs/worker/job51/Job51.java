package com.getjobs.worker.job51;

import com.getjobs.worker.service.ProductTechPolicy;
import com.getjobs.application.service.Job51Service;
import com.getjobs.worker.utils.JobUtils;
import com.getjobs.worker.utils.PlaywrightUtil;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.WaitForSelectorState;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * @author loks666
 * 项目链接: <a href="https://github.com/loks666/get_jobs">https://github.com/loks666/get_jobs</a>
 * 前程无忧自动投递简历 - Playwright版本
 */
@Slf4j
@Component
@Scope("prototype")
@RequiredArgsConstructor
public class Job51 {
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.getjobs.worker.service.DeliveryAttemptStore attempts;
    @Setter private com.getjobs.worker.service.JobSearchCriteria unifiedCriteria;

    // 显式setter，避免对 Lombok 的依赖导致编译问题
    @Setter
    private Page page;

    @Setter
    private Job51Config config;

    @Setter
    private ProgressCallback progressCallback;

    @Setter
    private Supplier<Boolean> shouldStopCallback;

    private int confirmedDeliveries;
    @Setter private Runnable confirmedDeliveryCallback;
    private final Job51Service job51Service;
    @Setter private com.getjobs.worker.service.SearchCursor cursor;
    private String currentScope;
    @Setter private com.getjobs.worker.service.MatchRules.Context matchContext;
    private java.util.function.Consumer<com.microsoft.playwright.Response> searchListener;
    private boolean reachedDailyLimit = false;
    private boolean requiresReview;
    @Getter private String stopReason;
    private final java.util.Set<String> processedRequestIds = new java.util.HashSet<>();
    @Getter
    private int currentPageNum = 0;
    private static final int DEFAULT_MAX_PAGE = 50;
    private static final String BASE_URL = "https://we.51job.com/pc/search?";
    private static final Pattern RECEIPT_COUNT = Pattern.compile("投递成功\\s*(\\d+)\\s*个");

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
        confirmedDeliveries = 0;
        reachedDailyLimit = false;
        requiresReview = false;
        stopReason = null;
    }

    /**
     * 执行投递任务
     * @return 投递数量
     */
    public int execute() {
        long startTime = System.currentTimeMillis();

        try {
            // 检查配置是否有效
            if (config == null) {
                log.error("[51job] 配置为空，无法执行投递任务");
                sendProgress("配置为空，无法执行投递任务", null, null);
                return 0;
            }
            
            if (config.getKeywords() == null || config.getKeywords().isEmpty()) {
                log.warn("[51job] 关键词列表为空，无法执行投递任务");
                sendProgress("关键词列表为空，请先配置搜索关键词", null, null);
                return 0;
            }
            
            // 遍历所有关键词进行投递
            var searches = ProductTechPolicy.searches(config.getKeywords());
            for (int k=0;k<searches.size();k++) {
                String keyword=searches.get(k);
                if(com.getjobs.worker.utils.DeliveryRoundBudget.reached())break;
                if (requiresReview || reachedDailyLimit) {
                    break;
                }
                if (shouldStop()) {
                    sendProgress("用户取消投递", null, null);
                    break;
                }

                String searchUrl = buildSearchUrl(keyword);
                currentScope=searchUrl;
                if(cursor!=null&&!cursor.accepts(currentScope))continue;
                deliverByKeyword(keyword, searchUrl);
                if(cursor!=null&&!requiresReview&&!reachedDailyLimit&&!shouldStop()&&!com.getjobs.worker.utils.DeliveryRoundBudget.yielded())
                    cursor.nextScope(k+1<searches.size()?buildSearchUrl(searches.get(k+1)):null);
            }

            long duration = System.currentTimeMillis() - startTime;
            String message = String.format("51job本轮结束，已确认投递%d个职位，用时%s",
                confirmedDeliveries, formatDuration(duration));
            sendProgress(message, null, null);

        } catch (Exception e) {
            log.error("51job投递过程出现异常", e);
            requireReview("投递出现异常: " + e.getMessage());
        }

        if (reachedDailyLimit && stopReason == null) stopReason = "51job 今日投递已达上限";
        if(searchListener!=null){page.offResponse(searchListener);searchListener=null;}
        if(cursor!=null&&!requiresReview&&!reachedDailyLimit&&!shouldStop()&&!com.getjobs.worker.utils.DeliveryRoundBudget.yielded())cursor.complete();
        return confirmedDeliveries;
    }

    /**
     * 按关键词投递
     */
    private void deliverByKeyword(String keyword, String searchUrl) {
        try {
            // 收敛日志：不输出关键词级日志，仅保留页级摘要

            // 在跳转前监听 51job 搜索接口，抓取 JSON 并保存到数据库 + 打印诊断日志
            if (searchListener==null) {
                try {
                    searchListener=r -> {
                        try {
                            String url = r.url();
                            if (url != null && url.contains("/api/job/search-pc") && "GET".equalsIgnoreCase(r.request().method())) {
                                int status = 0;
                                try { status = r.status(); } catch (Throwable ignored) {}
                                String text = null;
                                try { text = r.text(); } catch (Throwable ignored) {}
                                int len = text == null ? 0 : text.length();
                                // 基于 URL 的 requestId 做去重，避免重复解析
                                String requestId = null;
                                try {
                                    java.net.URI u = new java.net.URI(url);
                                    String q = u.getQuery();
                                    if (q != null) {
                                        for (String part : q.split("&")) {
                                            int i = part.indexOf('=');
                                            if (i > 0 && "requestId".equals(part.substring(0, i))) {
                                                requestId = java.net.URLDecoder.decode(part.substring(i + 1), java.nio.charset.StandardCharsets.UTF_8);
                                                break;
                                            }
                                        }
                                    }
                                } catch (Exception ignored) {}
                                if (requestId != null && !requestId.isBlank() && processedRequestIds.contains(requestId)) {
                                    return;
                                }
                                if (text != null) {
                                    // 根据 Content-Type 粗判是否为 JSON
                                    boolean isJson = false;
                                    try {
                                        java.util.Map<String, String> headers = r.headers();
                                        if (headers != null) {
                                            String ct = headers.getOrDefault("content-type", headers.get("Content-Type"));
                                            if (ct != null && ct.toLowerCase().contains("json")) isJson = true;
                                        }
                                    } catch (Throwable ignored) {}
                                    if (isJson) {
                                        // 解析并保存到数据库
                                        job51Service.parseAndPersistJob51SearchJson(text);
                                        if (requestId != null && !requestId.isBlank()) processedRequestIds.add(requestId);
                                    } // 非JSON静默跳过
                                }
                            }
                        } catch (Throwable e) {
                            // 静默错误
                        }
                    };
                    page.onResponse(searchListener);
                } catch (Throwable e) {
                    // 静默错误
                }
            }

            // 导航到搜索页面
            int saved=cursor==null?1:cursor.page();
            boolean reuse=saved>1 && page.url().startsWith("https://we.51job.com/pc/search")
                    && cursor.anchor().matches("[0-9]+") && page.locator(".joblist-item-job[sensorsdata]").evaluateAll(
                       "(nodes,id)=>nodes.some(n=>{try{return String(JSON.parse(n.getAttribute('sensorsdata')).jobId)===id}catch{return false}})",
                       cursor.anchor()).equals(true) && (activePage()==0 || activePage()==saved);
            if(reuse)log.info("51job 按岗位编号定位到第{}页，继续原列表",saved);
            if(!reuse){
                page.navigate(searchUrl);

            }
            PlaywrightUtil.sleep(1);

            // 检查是否需要登录
            if (checkNeedLogin()) {
                requireReview("@waiting_login");
                return;
            }

            // 点击排序选项（选择第一个排序方式）
            try {
                Locator sortOptions = page.locator("div.ss");
                if (!reuse && sortOptions.count() > 0) {
                    sortOptions.first().click();
                    PlaywrightUtil.sleep(1);
                }
            } catch (Exception e) { /* 静默 */ }

            // 遍历页面投递
            consecutiveUnreadablePages=0;
            int resumePage=cursor==null?1:cursor.page();
            int startPage=reuse?resumePage:resumePage>1 && page.locator("#jump_page").count()>0?resumePage:1;
            for (int pageNum = startPage; pageNum <= DEFAULT_MAX_PAGE; pageNum++) {
                if(pageNum>resumePage && com.getjobs.worker.utils.DeliveryRoundBudget.reached())break;
                if (shouldStop()) {
                    sendProgress("用户取消投递", null, null);
                    return;
                }

                sendProgress(String.format("正在投递第%d页", pageNum), pageNum, DEFAULT_MAX_PAGE);
                currentPageNum = pageNum;

                // 跳转到指定页码
                if (pageNum > 1 && !(reuse && pageNum==resumePage) && !jumpToPage(pageNum)) {
                    if(pageNum<=resumePage && !requiresReview && !shouldStop()){
                        // Allow a fresh pass after the normal cooldown when the result set shrinks.
                        log.warn("51job 页码变化，保留投递回执，下一轮重新核对列表");
                    }
                    break;
                }

                if(pageNum<resumePage)continue;
                if(pageNum==resumePage && resumePage>1 && !reuse)
                    com.getjobs.worker.utils.DeliveryRoundBudget.begin();
                PlaywrightUtil.sleep(2);

                // 检查是否出现访问验证
                if (checkAccessVerification()) {
                    requireReview("51job 需要手动完成访问验证，请处理后继续");
                    return;
                }

                // 检测“无职位”文案，提前结束当前关键词
                try {
                    if (detectNoJobs51job()) {
                        sendProgress("该关键词暂无职位，提前结束", null, null);
                        break;
                    }
                } catch (Exception ignored) {}

                // 投递当前页面的所有职位
                if(cursor!=null)cursor.at(currentScope,pageNum,0,"@page");
                if (!deliverCurrentPage() || reachedDailyLimit) break;

                PlaywrightUtil.sleep(3);
            }

            // 关键词完成不输出日志
        } catch (Exception e) { requireReview("51job 搜索或翻页异常：" + e.getMessage()); }
    }

    /**
     * 投递当前页面的所有职位
     */
    private int consecutiveUnreadablePages;
    private boolean deliverCurrentPage() {
        if(unifiedCriteria==null && (ProductTechPolicy.ACTIVE || com.getjobs.worker.service.DeliveryCompanyFilter.enabled()))
            return requireReview("当前规则必须使用逐岗投递，请先应用统一条件");
        if(unifiedCriteria!=null){
            for(int read=0;read<3;read++){
                if(shouldStop())return false;
                if(checkAccessVerification())return requireReview("请在 51job 窗口完成验证");
                if(checkNeedLogin())return requireReview("@waiting_login");
                if(detectNoJobs51job())return true;
                if(page.locator(".joblist-item button.apply").count()>0){consecutiveUnreadablePages=0;return deliverIndividualCards();}
                if(page.locator(".joblist-item").count()>0)try{
                    page.locator(".joblist-item").first().hover(new Locator.HoverOptions().setTimeout(800));
                }catch(com.microsoft.playwright.PlaywrightException ignored){}
                page.waitForTimeout(600*(read+1));
            }
        }
        // New cards also contain checkboxes, which can appear after hovering or pagination.
        if (page.locator(".joblist-item button.apply").count() > 0) {
            return deliverIndividualCards();
        }
        if (unifiedCriteria != null) {
            if(++consecutiveUnreadablePages==1&&page.locator("button.btn-next:visible:enabled").count()==1){
                sendProgress("51job 本页没有可核对的逐岗按钮，跳过本页并尝试下一页",null,null);
                return true;
            }
            return requireReview("51job 暂未找到逐岗申请按钮，请核对列表后恢复该站。");
        }
        Locator eligible = page.locator("div.ick:visible:not(.sel-no):not(.sel-xyz)");
        Locator selected = eligible.and(page.locator(".sel-yes"));
        Locator applied = page.locator("div.ick.sel-no:visible");
        Locator receipt = page.locator(".el-dialog__body:visible")
                .filter(new Locator.FilterOptions().setHasText("投递成功")).first();

        try {
            if (receipt.isVisible()) {
                return requireReview("请先关闭上一批 51job 投递结果，再重新启动。");
            }
            for (Locator checkbox : eligible.all()) {
                if (shouldStop()) {
                    return false;
                }
                String css = checkbox.getAttribute("class");
                if (css == null || !css.contains("sel-yes")) {
                    checkbox.click(new Locator.ClickOptions().setTimeout(3000));
                }
            }
            int selectedCount = selected.count();
            if (selectedCount == 0) {
                if (eligible.count() == 0 && applied.count() == 0) {
                    com.getjobs.worker.utils.PlatformPageDiagnostics.capture(page, "51job");
                    return requireReview("51job 未识别到可选岗位，已记录页面结构并停止本轮。");
                }
                return true;
            }

            Locator batch = page.locator("button.all_apply:visible").first();
            if (!batch.isVisible() || !batch.isEnabled()) {
                return requireReview("51job 未找到可用的一键投递按钮，已停止本轮。");
            }

            int previouslyApplied = applied.count();
            batch.click(new Locator.ClickOptions().setTimeout(5000));
            try {
                page.waitForCondition(() -> receipt.isVisible()
                        || applied.count() - previouslyApplied == selectedCount
                        || shouldStop() || checkAccessVerification() || detectDailyLimitToast51job(),
                        new Page.WaitForConditionOptions().setTimeout(8000));
            } catch (com.microsoft.playwright.TimeoutError ignored) {
                // 页面仍可能已更新部分岗位，继续检查已确认的状态。
            }

            int appliedCount = applied.count() - previouslyApplied;
            boolean numericReceipt = false;
            if (receipt.isVisible()) {
                var match = RECEIPT_COUNT.matcher(receipt.innerText());
                if (match.find()) {
                    appliedCount = Integer.parseInt(match.group(1));
                    numericReceipt = true;
                }
            }
            if (appliedCount < 0 || appliedCount > selectedCount) {
                return requireReview("51job 回执与本批岗位数量不符，请检查投递记录。");
            }
            confirmedDeliveries += appliedCount;
            if (appliedCount > 0 || numericReceipt) {
                sendProgress("51job 本批已确认投递 " + appliedCount + " 个职位", null, null);
            }
            if (checkAccessVerification()) {
                return requireReview("51job 要求访问验证，请在平台页面手动完成。");
            }
            if (detectDailyLimitToast51job()) {
                reachedDailyLimit = true;
                sendProgress("51job 今日投递已达上限", null, null);
                return false;
            }
            if (!numericReceipt && appliedCount < selectedCount) {
                return requireReview("51job 尚未确认整批结果，请在平台核对后再启动。");
            }
            handleSeparateDeliveryDialog();
            closeAnyModalOverlays();
            return !shouldStop();
        } catch (Exception e) {
            log.warn("51job 批量投递未能完成", e);
            return requireReview("51job 本批投递中断，请在平台核对结果。");
        }
    }

    private boolean requireReview(String message) {
        requiresReview = true;
        stopReason = message;
        sendProgress(message, null, null);
        return false;
    }

    private long cardId(Locator card){
        String value=card.locator(".joblist-item-job[sensorsdata]").getAttribute("sensorsdata",new Locator.GetAttributeOptions().setTimeout(1000));
        return value==null?0:new org.json.JSONObject(value).optLong("jobId");
    }

    private boolean limitVisible(){
        if(!reachedDailyLimit)reachedDailyLimit=page.locator(".el-message:visible,.toast:visible,[role=alert]:visible,.el-notification:visible")
            .filter(new Locator.FilterOptions().setHasText(Pattern.compile("今日投递太多|休息一下明天再来|达到上限|次数过多|投递已达上限"))).count()>0;
        return reachedDailyLimit;
    }

    private boolean skipUnconfirmed(String jobId,String reason){
        if(attempts==null)return requireReview("51job 无法保存待核实记录");
        attempts.uncertain("51job",jobId,reason);
        if(shouldStop())return false;
        if(page.isClosed())return requireReview("51job 页面已关闭");
        if(checkAccessVerification())return requireReview("51job 需要完成访问验证");
        if(checkNeedLogin())return requireReview("@waiting_login");
        if(reachedDailyLimit || detectDailyLimitToast51job())return requireReview("51job 今日投递已达上限");
        if(page.locator(".el-dialog:visible, [role='dialog']:visible, .van-popup:visible, .el-message-box:visible").count()>0)
            return requireReview("51job 申请窗口仍在等待处理，请核对后继续");
        if(attempts.consecutiveUnconfirmed51()>=3)return requireReview("51job 连续三次申请未获确认，已暂停");
        sendProgress("51job 单条申请待核实，已跳过且不会重复发送 | jobId："+jobId,null,null);
        return true;
    }

    static boolean detailMatches(String url,long id){
        return url.matches("https://we[.]51job[.]com/pc/jobdetail[?](?:[^#]*&)?jobId="+id+"(?:[&#].*)?")
            || url.matches("https://jobs[.]51job[.]com/[a-zA-Z0-9_-]+/"+id+"[.]html(?:[?#].*)?");
    }

    private boolean deliverIndividualCards() {
        Locator cards = page.locator(".joblist-item");
        for (int i = 0; i < cards.count(); i++) {
            if (shouldStop()) return false;
            Locator card = cards.nth(i);
            String pending=null;
            String visited=null;
            try{
            long original=0;
            for(int n=0;n<2&&original<=0;n++)try{original=cardId(card);}catch(com.microsoft.playwright.PlaywrightException|org.json.JSONException ignored){}
            if(original<=0){log.info("筛选 51job | {} | 无编号",original);continue;}
            visited=String.valueOf(original);
            if(cursor!=null){
                cursor.at(currentScope,currentPageNum,i,visited);
                if(cursor.visited(visited)){log.info("筛选 51job | {} | 本轮重复",original);continue;}
            }
            if(com.getjobs.worker.utils.DeliveryRoundBudget.reached()){visited=null;return true;}
            String title = card.locator(".jname").innerText(new Locator.InnerTextOptions().setTimeout(1500)).strip();
            Locator metadata = card.locator(".joblist-item-job[sensorsdata]");
            if (metadata.count() != 1){log.info("筛选 51job | {} | 缺少元数据",original);continue;}
            org.json.JSONObject data = new org.json.JSONObject(metadata.getAttribute("sensorsdata"));
            long id = data.optLong("jobId", 0);
            if(id!=original){log.info("筛选 51job | {} | 编号变化",original);continue;}
            String company = card.locator(".cname").innerText(new Locator.InnerTextOptions().setTimeout(1500)).strip();
            if(com.getjobs.worker.service.DeliveryCompanyFilter.blocked(company,title,data.optString("companyName"),data.optString("fullCompanyName"),card.innerText())){log.info("筛选 51job | {} | 公司黑名单",original);continue;}
            String intro=data.optString("companyIntroduction","");
            if(ProductTechPolicy.ACTIVE && !ProductTechPolicy.ALL_EMPLOYERS && ProductTechPolicy.forbidden(company,intro)){
                log.info("筛选 51job | {} | 公司排除",id);continue;
            }
            if(ProductTechPolicy.ACTIVE && !ProductTechPolicy.role(title)){
                log.info("筛选 51job | {} | 非目标岗位",id);continue;
            }
            if (config.getKeywords().stream().noneMatch(keyword -> com.getjobs.worker.service.JobSearchCriteria.matches51Title(title, keyword))) {log.info("筛选 51job | {} | 岗位关键词",original);continue;}
            var job = new com.getjobs.application.entity.Job51Entity();
            job.setJobId(id);
            job.setJobTitle(title);
            job.setCompName(company);
            job.setJobSalaryText(data.optString("jobSalary"));
            job.setJobArea(data.optString("jobArea"));
            job.setJobLink("https://we.51job.com/pc/jobdetail?jobId=" + id);
            job51Service.batchInsertIfNotExists(List.of(job));
            if (unifiedCriteria != null) {
                String excluded = unifiedCriteria.exclusion51(title, job.getJobArea(), job.getJobSalaryText());
                if (excluded != null) { log.info("统一条件跳过 | {} | {}", title, excluded); continue; }
            }
            Locator apply = card.locator("button.apply");
            if (apply.count() == 0 && card.locator(".ick.sel-xyz").count() > 0) {log.info("筛选 51job | {} | 按钮不可用",original);continue;}
            if(apply.count()!=1||cardId(card)!=id){log.info("筛选 51job | {} | 按钮或编号异常",original);continue;}
            if (isApplied(apply)) {
                log.info("筛选 51job | {} | 已申请",id);
                job51Service.markDelivered(id);
                if(attempts!=null&&attempts.reconcileExisting("51job",String.valueOf(id),"恢复核验：岗位按钮已投递")){
                    confirmedDeliveries++;if(confirmedDeliveryCallback!=null)confirmedDeliveryCallback.run();
                }
                continue;
            }
            if (!apply.innerText().strip().equals("投递")) {log.info("筛选 51job | {} | 按钮状态未知",original);continue;}
            if(attempts!=null&&attempts.seen(matchContext,"51job",visited)){log.info("筛选 51job | {} | 历史记录",original);continue;}
            String jd="";
            if((ProductTechPolicy.ACTIVE && !ProductTechPolicy.titleSufficient(title)) || (matchContext!=null && attempts!=null && matchContext.rules().ai())){
                    try(Page details=page.context().newPage()){
                        String link=job.getJobLink();
                        String listed=job51Service.listedDetailLink(id);
                        if(listed!=null&&detailMatches(listed,id))link=listed;
                        Locator anchor=card.locator("a[href*='51job.com/']").first();
                        if(anchor.count()>0){
                            String href=anchor.getAttribute("href");
                            if(href!=null && detailMatches(href,id))link=href;
                        }
                        details.navigate(link,new Page.NavigateOptions().setTimeout(12000));
                        if(!detailMatches(details.url(),id)){
                            log.info("筛选 51job | {} | 详情跳转后编号不符",id);
                            continue;
                        }
                        var content=details.locator(".job-detail .describtion, .job-detail .job-des, .job_msg, .job-detail .job-description, .bmsg, .job_des, .job-description, .jobmsg, .job-detail-content").first();
                        content.waitFor(new Locator.WaitForOptions().setTimeout(5000));
                        String body=details.locator("body").innerText();
                        if(detailMatches(details.url(),id)
                                &&body.contains(title)&&body.contains(company))
                        {
                            jd=content.innerText();
                            if(ProductTechPolicy.ACTIVE && !ProductTechPolicy.ALL_EMPLOYERS){
                                var profile=details.locator(".company-introduction, .company_intro, .company-intro, .tmsg.inbox, .company-description, .company-info .description").first();
                                intro=ProductTechPolicy.evidence(intro,profile.count()>0?profile.innerText(new Locator.InnerTextOptions().setTimeout(1500)):"",jd);
                            }
                        } else {
                            log.info("筛选 51job | {} | 详情身份不匹配",id);
                            continue;
                        }
                    }catch(com.microsoft.playwright.PlaywrightException error){
                        log.info("筛选 51job | {} | 详情加载失败 {}",id,error.getClass().getSimpleName());
                        continue;
                    }
                if(ProductTechPolicy.ACTIVE && !ProductTechPolicy.matchesListing(company,intro,title,jd)){
                    log.info("筛选 51job | {} | {}",id,jd.isBlank()?"详情为空":
                        ProductTechPolicy.ALL_EMPLOYERS?"JD不符":ProductTechPolicy.forbidden(company,intro)?"公司排除":!ProductTechPolicy.company(company,intro)?"缺少自研证据":"JD不符");
                    continue;
                }
                if(jd.isBlank())return requireReview("51job 未能核实岗位详情，未执行本次 AI 投递");
            }
            if(matchContext!=null&&attempts!=null){
                var candidate=new com.getjobs.worker.service.MatchRules.Job(visited,title,company,job.getJobSalaryText(),
                    data.optString("workYearString",data.optString("workYear")),data.optString("degreeString",data.optString("degree")),
                    data.optString("industryType1Str",data.optString("industry")),jd);
                try{
                    if(!attempts.evaluate(matchContext,candidate,unifiedCriteria).allow()){log.info("筛选 51job | {} | 匹配规则",original);continue;}
                }catch(IllegalStateException ex){return requireReview(ex.getMessage());}
            }
            Locator receipt = page.locator(".el-dialog__body:visible, .el-message:visible, [role='dialog']:visible")
                    .filter(new Locator.FilterOptions().setHasText(java.util.regex.Pattern.compile("投递成功|申请成功"))).first();
            if (receipt.isVisible() && !closeConfirmedReceipt(receipt)) {
                return requireReview("请先关闭上一份51job申请结果。");
            }
            card.hover(new Locator.HoverOptions().setTimeout(3000));
            if(shouldStop()||cardId(card)!=id||!company.equals(card.locator(".cname").innerText().strip())||!title.equals(card.locator(".jname").innerText().strip())){log.info("筛选 51job | {} | 卡片变化",original);continue;}
            if(attempts!=null&&!attempts.begin(matchContext,"51job",String.valueOf(id),title,company,job.getJobLink())){log.info("筛选 51job | {} | 去重拦截",original);continue;}
            pending=String.valueOf(id);
            if (page.locator(".el-dialog:visible .attachment_list").count()!=0) return requireReview("投递前已存在附件弹窗，请核对");
            log.info("筛选 51job | {} | 开始申请",id);
            apply.click(new Locator.ClickOptions().setTimeout(5000));
            Locator fileDialog=page.locator(".el-dialog:visible").filter(new Locator.FilterOptions().setHasText("选择需要同步发送的附件简历"));
            try {
                page.waitForCondition(() -> isApplied(apply)||receipt.isVisible()||fileDialog.count()>0||shouldStop()||limitVisible(),
                        new Page.WaitForConditionOptions().setTimeout(8000));
            } catch(com.microsoft.playwright.TimeoutError ignored){}
            if(!reachedDailyLimit && fileDialog.count()>0 && !isApplied(apply) && !receipt.isVisible()){
                if(!sendVerifiedFile(fileDialog,card,id,company,title,apply)){
                    com.getjobs.worker.utils.PlatformPageDiagnostics.capture(page,"51job-attachment");
                    return requireReview("51job 未能唯一确认随投附件或岗位，已暂停");
                }
            }
            try {
                page.waitForCondition(() -> isApplied(apply) || receipt.isVisible() || shouldStop() || limitVisible(),
                        new Page.WaitForConditionOptions().setTimeout(8000));
            } catch (com.microsoft.playwright.TimeoutError ignored) {}
            if(cardId(card)!=id) {
                if(!skipUnconfirmed(pending,"列表发生变化，请核对原岗位申请记录"))return false;
                pending=null;
                continue;
            }
            boolean confirmed = isApplied(apply);
            if (!confirmed && receipt.isVisible() && (attempts==null || attempts.consecutiveUnconfirmed51()==0)) {
                var count = RECEIPT_COUNT.matcher(receipt.innerText());
                confirmed = !count.find() || Integer.parseInt(count.group(1)) == 1;
            }
            if (!confirmed) {
                if(!skipUnconfirmed(pending,"未取得已申请按钮或成功回执"))return false;
                pending=null;
                continue;
            }
            confirmedDeliveries++;
            if(attempts!=null)attempts.confirmed("51job",String.valueOf(id),isApplied(apply)?"岗位按钮已投递":receipt.innerText().strip());
            pending=null;
            job51Service.markDelivered(id);
            sendProgress("51job 已确认投递 | 公司：" + company + " | 岗位：" + title + " | jobId：" + id, null, null);
            if (confirmedDeliveryCallback != null) confirmedDeliveryCallback.run();
            if (receipt.isVisible() && !closeConfirmedReceipt(receipt)) {
                com.getjobs.worker.utils.PlatformPageDiagnostics.capture(page, "51job-result");
                return requireReview("这份51job申请已确认，请关闭结果窗口后继续。");
            }
            PlaywrightUtil.sleep(1);
            }catch(com.microsoft.playwright.PlaywrightException|org.json.JSONException error){
                if(pending!=null){
                    if(!skipUnconfirmed(pending,"申请操作中断，请核对网站结果"))return false;
                    pending=null;
                    continue;
                }
                if(page.isClosed())return requireReview("51job 页面已关闭");
                log.warn("跳过无法读取的 51job 岗位卡片 {}",i+1);
            }finally{
                if(pending!=null&&attempts!=null)attempts.uncertain("51job",pending,"提交中断，请核对本次申请");
                if(cursor!=null&&visited!=null&&pending==null&&!requiresReview&&!shouldStop())cursor.finish(visited);
            }
        }
        return !shouldStop();
    }

    private boolean sendVerifiedFile(Locator dialog,Locator card,long id,String company,String title,Locator apply) {
        if(shouldStop()||dialog.count()!=1||cardId(card)!=id)return false;
        String filename=System.getProperty("getjobs.51job.attachment","");
        if(filename.isBlank())return false;
        Locator items=dialog.locator(".attachment_item");
        Locator target=items.filter(new Locator.FilterOptions().setHas(page.getByText(filename,new Page.GetByTextOptions().setExact(true))));
        if(target.count()!=1||target.locator(".radio").count()!=1)return false;
        String selected=".radio.active,.radio.checked,.radio.is-checked,.radio.selected,.radio.on,.radio.select,.radio.cur,.radio.chosen,.radio.check,.radio.is-active,.radio.current,.radio.selected-radio,.radio.checked-radio,.radio[aria-checked='true'],.radio[aria-selected='true'],.attachment_item.active .radio,.attachment_item.selected .radio,.attachment_item.checked .radio";
        if(dialog.locator(selected).count()==0 && dialog.locator(".attachment_item[class='attachment_item'] .radio[class='radio']").count()==items.count()){
            target.locator(".radio").click(new Locator.ClickOptions().setTimeout(3000));
            page.waitForTimeout(350);
        }
        Locator send=dialog.getByText("发送",new Locator.GetByTextOptions().setExact(true));
        if(dialog.locator(selected).count()!=1||target.locator(selected).count()!=1||send.count()!=1||!send.isEnabled()||!send.isVisible())return false;
        if(shouldStop()||!company.equals(card.locator(".cname").innerText().strip())||
           !title.equals(card.locator(".jname").innerText().strip())||isApplied(apply)||cardId(card)!=id||
           com.getjobs.worker.service.DeliveryCompanyFilter.blocked(company,title,card.innerText()))return false;
        if(shouldStop()||target.locator(selected).count()!=1)return false;
        send.click(new Locator.ClickOptions().setTimeout(3000));
        log.info("51job 已选中本轮两页附件并点击发送，等待网站确认，岗位 {}",id);
        return true;
    }

    private boolean isApplied(Locator apply) {
        return Pattern.compile("已投递|已申请").matcher(apply.innerText()).find();
    }

    /** Dismiss only a confirmed receipt, never an unknown dialog's confirmation button. */
    private boolean closeConfirmedReceipt(Locator receipt) {
        if (!receipt.isVisible()) return true;
        if (!Pattern.compile("投递成功|申请成功").matcher(receipt.innerText()).find()) return false;
        Locator dialog = receipt.locator("xpath=ancestor-or-self::*[@role='dialog' or "
                + "contains(concat(' ', normalize-space(@class), ' '), ' van-popup ') or "
                + "contains(concat(' ', normalize-space(@class), ' '), ' el-dialog ')][1]");
        if (dialog.count() != 1) {
            log.warn("51job 已确认结果无法定位唯一窗口，匹配数={}", dialog.count());
            return false;
        }
        Locator close = dialog.locator("img.close-button[role='button']:visible").first();
        if (!close.isVisible()) close = dialog.locator("button.el-dialog__headerbtn:visible").first();
        if (!close.isVisible()) close = dialog.locator(".van-popup__close-icon:visible").first();
        if (!close.isVisible()) {
            log.warn("51job 已确认结果窗口没有可见关闭控件");
            return false;
        }
        com.microsoft.playwright.ElementHandle currentDialog = dialog.elementHandle();
        try {
            for (int attempt = 1; attempt <= 2; attempt++) {
                if (currentDialog.isHidden()) return true;
                try {
                    close.click(new Locator.ClickOptions().setTimeout(3000));
                    page.waitForCondition(currentDialog::isHidden, new Page.WaitForConditionOptions().setTimeout(5000));
                    return true;
                } catch (com.microsoft.playwright.PlaywrightException e) {
                    log.warn("51job 已确认结果关闭未完成，第{}次：{}", attempt, e.getMessage());
                }
            }
            return false;
        } finally {
            currentDialog.dispose();
        }
    }

    /**
     * 处理单独投递申请弹窗
     */
    private void handleSeparateDeliveryDialog() {
        try {
            Locator dialogContent = page.locator("//div[@class='el-dialog__body']/span");
            if (dialogContent.count() > 0) {
                String text = dialogContent.textContent();
                if (text != null && text.contains("需要到企业招聘平台单独申请")) {
                    log.info("检测到单独投递申请弹窗，关闭中...");
                    // 关闭弹窗
                    Locator closeButton = page.locator("#app > div > div.post > div > div > div.j_result > div > div:nth-child(2) > div > div:nth-child(2) > div:nth-child(2) > div > div.el-dialog__header > button > i");
                    if (closeButton.count() > 0) {
                        closeButton.click();
                        log.info("成功关闭单独投递申请弹窗");
                    }
                }
            }
        } catch (Exception e) {
            log.debug("未找到单独投递申请弹窗或处理失败: {}", e.getMessage());
        }
    }

    /**
     * 跳转到指定页码
     */
    private int activePage(){
        Locator current=page.locator(".el-pager li.active:visible, .el-pager li.is-active:visible, .el-pager [aria-current=page]:visible");
        if(current.count()!=1)return 0;
        try{return Integer.parseInt(current.innerText().strip());}catch(NumberFormatException ignored){return 0;}
    }

    private boolean jumpToPage(int pageNum) {
        for (int retry = 0; retry < 3; retry++) {
            try {
                if (shouldStop()) {
                    return false;
                }

                if(page.locator(".el-dialog:visible .attachment_list").count()>0)return requireReview("51job 附件尚未确认");

                Locator pageInput = page.locator("#jump_page");
                if (pageInput.count() == 0) {
                    Locator next = page.locator("button.btn-next:visible").first();
                    if(activePage()==pageNum)return true;
                    if(!next.isVisible()||!next.isEnabled()){
                        if(checkAccessVerification()||checkNeedLogin())return requireReview("51job 需要验证或登录");
                        page.waitForTimeout(800*(retry+1));
                        continue;
                    }
                    String before = (String) page.locator(".joblist-item-job[sensorsdata]").evaluateAll(
                            "nodes => nodes.map(node => node.getAttribute('sensorsdata')).join('|')");
                    next.click(new Locator.ClickOptions().setTimeout(4000));
                    com.microsoft.playwright.JSHandle changed = page.waitForFunction("""
                            previous => {
                              const nodes = [...document.querySelectorAll('.joblist-item-job[sensorsdata]')];
                              return nodes.length > 0 && nodes.map(node => node.getAttribute('sensorsdata')).join('|') !== previous;
                            }
                            """, before, new Page.WaitForFunctionOptions().setTimeout(8000));
                    changed.dispose();
                    int actual=activePage();
                    if(actual!=0 && actual!=pageNum)return false;
                    log.info("51job 已切换到第{}页并确认岗位列表更新", pageNum);
                    return true;
                }

                PlaywrightUtil.sleep(1);
                pageInput.click();
                pageInput.fill("");
                pageInput.fill(String.valueOf(pageNum));

                // 点击跳转按钮
                Locator jumpButton = page.locator("#app > div > div.post > div > div > div.j_result > div > div:nth-child(2) > div > div.bottom-page > div > div > span.jumpPage");
                if (jumpButton.count() > 0) {
                    jumpButton.click();
                }

                // 滚动到页面顶部
                page.evaluate("window.scrollTo(0, 0)");
                PlaywrightUtil.sleep(2);

                log.info("成功跳转到第{}页", pageNum);
                return true;
            } catch (Exception e) {
                log.warn("跳转到第{}页失败，重试第{}次: {}", pageNum, retry + 1, e.getMessage());
                PlaywrightUtil.sleep(1);

                // 检查是否出现异常，如果出现则刷新页面
                if (checkAccessVerification()) {
                    return false;
                }
                page.reload();
                PlaywrightUtil.sleep(2);
            }
        }
        return false;
    }

    /**
     * 统一关闭可能出现的弹框覆盖层（ElementUI/VanPopup 等）。
     */
    private void closeAnyModalOverlays() {
        try {
            boolean closedOnce = false;
            for (int t = 0; t < 3; t++) {
                boolean closedThisRound = false;
                Locator headerClose = page.locator("button.el-dialog__headerbtn, button[aria-label='Close']");
                if (headerClose.count() > 0 && headerClose.first().isVisible()) {
                    try {
                        headerClose.first().click(new Locator.ClickOptions().setForce(true).setTimeout(2000));
                        closedThisRound = true;
                    } catch (Exception ignored) {}
                }
                // 直接点击关闭图标或其父按钮
                Locator iconClose = page.locator("i.el-dialog__close.el-icon.el-icon-close");
                if (iconClose.count() > 0 && iconClose.first().isVisible()) {
                    try {
                        iconClose.first().evaluate("el => el.parentElement && el.parentElement.click()");
                        closedThisRound = true;
                    } catch (Exception ignored) {}
                }
                Locator okBtn = page.locator(".el-dialog__footer button:has-text('确定'), .el-message-box__btns button:has-text('确定')");
                if (okBtn.count() > 0 && okBtn.first().isVisible()) {
                    okBtn.first().click();
                    closedThisRound = true;
                }
                // JS 一次性点击所有可能的关闭按钮，作为强兜底
                if (!closedThisRound) {
                    try {
                        page.evaluate("document.querySelectorAll('button.el-dialog__headerbtn, button[aria-label=\\'Close\\']').forEach(b=>b.click())");
                    } catch (Exception ignored) {}
                }
                Locator popupClose = page.locator(".van-popup__close-icon, .van-icon-cross");
                if (popupClose.count() > 0 && popupClose.first().isVisible()) {
                    popupClose.first().click();
                    closedThisRound = true;
                }
                if (!closedThisRound) break;
                closedOnce = true;
                PlaywrightUtil.sleep(1);
            }
            if (closedOnce) {
                // 等待弹层移除
                try { page.waitForSelector(".el-dialog__wrapper, .van-popup", new Page.WaitForSelectorOptions().setState(WaitForSelectorState.DETACHED).setTimeout(2000)); } catch (Exception ignored) {}
            }
        } catch (Exception e) {
            log.debug("关闭弹框覆盖层失败: {}", e.getMessage());
        }
    }

    /**
     * 检查是否需要登录
     */
    private boolean checkNeedLogin() {
        try {
            Locator loginElement = page.locator("//a[contains(@class, 'uname')]");
            if (loginElement.count() > 0) {
                String text = loginElement.textContent();
                return text != null && text.contains("登录");
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 检测 51job 页面是否出现“日投递上限”提示的浮框（短暂存在，需及时检查）。
     */
    private boolean detectDailyLimitToast51job() {
        try {
            String[] kws = new String[]{
                    "今日投递太多", "您今日投递太多", "休息一下明天再来", "达到上限", "次数过多"
            };
            for (String kw : kws) {
                Locator textToast = page.locator("text=" + kw);
                if (textToast.count() > 0 && textToast.first().isVisible()) {
                    return true;
                }
            }
            Locator msg = page.locator(".el-message, .el-message--info, .toast, .message, div[role='alert'], .el-notification__content");
            if (msg.count() > 0) {
                java.util.List<String> texts = new java.util.ArrayList<>();
                try { texts = msg.allInnerTexts(); } catch (Exception ignored) {}
                for (String t : texts) {
                    if (t == null) continue;
                    String tt = t.replace('\n', ' ').trim();
                    for (String kw : kws) {
                        if (tt.contains(kw)) return true;
                    }
                }
            }
            Object foundObj = page.evaluate("() => { const kws = ['今日投递太多','您今日投递太多','休息一下明天再来','达到上限','次数过多']; const bodyText = document.body ? (document.body.innerText || '') : ''; return kws.some(k=>bodyText.includes(k)); }");
            if (foundObj instanceof Boolean) {
                return (Boolean) foundObj;
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 检查是否出现访问验证
     */
    private boolean checkAccessVerification() {
        try {
            Locator wafTitle = page.locator("//p[@class='waf-nc-title']");
            Locator wafScript = page.locator("script[name^='aliyunwaf_']");
            Locator verifyText = page.getByText(Pattern.compile("^(访问验证|请按住滑块.*)$")).first();
            if (wafTitle.first().isVisible() || wafScript.count() > 0 || verifyText.isVisible()) {
                log.error("出现访问验证，需要手动处理");
                return true;
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 检测 51job 页面是否显示“无职位/没有符合条件的职位”等提示。
     */
    private boolean detectNoJobs51job() {
        try {
            String[] kws = new String[]{
                    "暂无职位", "没有符合条件的职位", "暂无符合条件职位", "暂无符合职位", "暂无相关职位"
            };
            for (String kw : kws) {
                Locator t = page.locator("text=" + kw);
                if (t.count() > 0 && t.first().isVisible()) {
                    return true;
                }
            }
            // 常见空态容器（若存在则进一步通过文本确认）
            Locator empty = page.locator(".el-empty, .empty, .no-result, .no_res");
            if (empty.count() > 0) {
                java.util.List<String> texts = new java.util.ArrayList<>();
                try { texts = empty.allInnerTexts(); } catch (Exception ignored) {}
                for (String t : texts) {
                    if (t == null) continue;
                    String tt = t.replace('\n', ' ').trim();
                    for (String kw : kws) {
                        if (tt.contains(kw)) return true;
                    }
                }
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 构建搜索URL
     */
    private String buildSearchUrl(String keyword) {
        StringBuilder url = new StringBuilder(BASE_URL);
        url.append(JobUtils.appendListParam("jobArea", config.getJobArea()));
        if(!ProductTechPolicy.FLEXIBLE || unifiedCriteria==null)url.append(JobUtils.appendListParam("salary", config.getSalary()));
        url.append("&keyword=").append(keyword);
        return url.toString();
    }

    /**
     * 采集当前页所有岗位的 jobId（解析 jobdetail 链接/数据属性）
     */
    private List<Long> collectJobIdsOnPage() {
        List<Long> ids = new ArrayList<>();
        try {
            // 1) 解析常见 jobdetail 链接形态
            Locator anchors = page.locator(
                    "a[href*='/pc/jobdetail?jobId='], " +
                    "a[href*='/pc/jobdetail'], " +
                    "a[href*='jobs.51job.com/'], " +
                    "a.jname[href]"
            );
            int count = anchors.count();
            for (int i = 0; i < count; i++) {
                try {
                    String href = anchors.nth(i).getAttribute("href");
                    Long id = parseJobIdFromHref(href);
                    if (id != null) ids.add(id);
                } catch (Exception ignored) {}
            }

            // 2) 解析卡片上的数据属性（部分页面存在）
            try {
                Locator cards = page.locator("[data-jobid], [data-analysis-jobid], [data-job-id]");
                int c = cards.count();
                for (int i = 0; i < c; i++) {
                    try {
                        String v = null;
                        Locator card = cards.nth(i);
                        v = v == null ? card.getAttribute("data-jobid") : v;
                        v = v == null ? card.getAttribute("data-analysis-jobid") : v;
                        v = v == null ? card.getAttribute("data-job-id") : v;
                        if (v != null) {
                            try {
                                Long id = Long.parseLong(v.replaceAll("[^0-9]", ""));
                                if (id != null) ids.add(id);
                            } catch (Exception ignored) {}
                        }
                    } catch (Exception ignored) {}
                }
            } catch (Exception ignored) {}

            // 去重
            java.util.Set<Long> uniq = new java.util.LinkedHashSet<>(ids);
            ids = new java.util.ArrayList<>(uniq);

            // 记录采集到的数量与部分样例，便于诊断
            try {
                if (!ids.isEmpty()) {
                    String sample = ids.stream().limit(5).map(String::valueOf).collect(java.util.stream.Collectors.joining(", "));
                    log.info("[51job] 当前页采集到 {} 个 jobId, 示例: {}", ids.size(), sample);
                } else {
                    // 采集为空：按用户约定视为达到投递上限/页面结构变化，立即通知并停止
                    log.warn("[51job] 当前页未采集到任何 jobId，可能页面结构变化或选择器不匹配");
                    // 向前端推送警告，便于按钮重置
                    sendProgress("[51job] 当前页未采集到任何 jobId，可能页面结构变化或选择器不匹配", null, null);
                    // 设置达上限标记，外层循环将终止
                    reachedDailyLimit = true;
                }
            } catch (Exception ignored) {}
        } catch (Exception e) {
            log.debug("采集当前页 jobId 失败: {}", e.getMessage());
        }
        return ids;
    }

    private Long parseJobIdFromHref(String href) {
        if (href == null || href.isEmpty()) return null;
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("[?&]jobId=(\\d+)").matcher(href);
            if (m.find()) {
                return Long.parseLong(m.group(1));
            }
            java.util.regex.Matcher m2 = java.util.regex.Pattern.compile("/(\\d+)\\.html").matcher(href);
            if (m2.find()) {
                return Long.parseLong(m2.group(1));
            }
            // 兜底：从路径段中找较长数字片段
            java.util.regex.Matcher m3 = java.util.regex.Pattern.compile("(\\d{5,})").matcher(href);
            if (m3.find()) {
                return Long.parseLong(m3.group(1));
            }
        } catch (Exception ignored) {}
        return null;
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
        return JobUtils.reachedDeliveryLimit(confirmedDeliveries) || (shouldStopCallback != null && shouldStopCallback.get());
    }
}
