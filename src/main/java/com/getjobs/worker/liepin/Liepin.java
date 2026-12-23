package com.getjobs.worker.liepin;

import com.getjobs.worker.utils.PlaywrightUtil;
import com.getjobs.application.service.LiepinService;
import com.getjobs.application.entity.LiepinEntity;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Response;
import com.microsoft.playwright.options.WaitForSelectorState;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;

// 移除保存页面源码相关的导入
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.function.Supplier;

import static com.getjobs.worker.liepin.Locators.*;


/**
 * @author loks666
 * 项目链接: <a href="https://github.com/loks666/get_jobs">https://github.com/loks666/get_jobs</a>
 */
@Slf4j
@Component
@Scope("prototype")
public class Liepin {
    @Setter private com.getjobs.worker.service.JobSearchCriteria unifiedCriteria;
    @Setter private com.getjobs.worker.service.MatchRules.Context matchContext;
    @Setter private com.getjobs.worker.service.SearchCursor cursor;
    private String currentScope;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.getjobs.worker.service.DeliveryAttemptStore attempts;
    static {
        // 在类加载时就设置日志文件名，确保Logger初始化时能获取到正确的属性
        System.setProperty("log.name", "liepin");
    }

    private int maxPage = 50;
    private final List<String> resultList = new ArrayList<>();
    private final List<LiepinEntity> lastApiEntities = new ArrayList<>();
    private java.util.function.Consumer<Response> listener;
    private int currentPage;
    @Getter private String stopReason;
    @Setter private Runnable confirmedDeliveryCallback;
    @Setter
    private LiepinConfig config;
    @Getter
    private Date startDate;
    @Setter
    private Page page;
    @Autowired
    private LiepinService liepinService;

    public interface ProgressCallback {
        void onProgress(String message, Integer current, Integer total);
    }

    @Setter
    private ProgressCallback progressCallback;
    @Setter
    private Supplier<Boolean> shouldStopCallback;

    public void prepare() {
        this.startDate = new Date();
        this.resultList.clear();
        this.stopReason = null;

        // 监控猎聘接口请求与返回，输出被拦截的URL（精确匹配PC搜索相关接口）
        if (page != null && listener==null) {
            listener=response -> {
                try {
                    String url = response.url();
                    if (url != null && response.status() == 200 &&
                            url.contains("com.liepin.searchfront4c.pc-search-job") &&
                            !url.contains("com.liepin.searchfront4c.pc-search-job-cond-init")) {
                        log.info("[拦截][响应] {}", url);
                        String contentType = null;
                        try { contentType = response.headers().get("content-type"); } catch (Exception ignored) {}
                        if (contentType == null || contentType.contains("application/json")) {
                            String text = response.text();
                            if (text != null && !text.isEmpty()) {
                                // 尝试解析，若结构不符合则在方法内直接返回
                                parseAndPersistLiepinData(text);
                            }
                        }
                    }
                } catch (Exception e) {
                    log.warn("监控猎聘接口响应时发生错误: {}", e.getMessage());
                }
            };
            page.onResponse(listener);
        }
    }

    public int execute() {
        if (page == null) {
            throw new IllegalStateException("Liepin.page 未设置");
        }
        if (config == null) {
            throw new IllegalStateException("Liepin.config 未设置");
        }

        // 在开始执行前确保已注册接口监听
        prepare();
        try { return runKeywords(); }
        finally {
            if(listener!=null&&!page.isClosed())page.offResponse(listener);
            listener=null;
        }
    }

    private int runKeywords(){
        List<String> keywords = config.getKeywords();
        if (keywords == null || keywords.isEmpty()) {
            log.warn("未配置关键词，执行结束");
            return 0;
        }

        for (int k=0;k<keywords.size();k++) {
            String keyword=keywords.get(k);
            if(com.getjobs.worker.utils.DeliveryRoundBudget.reached())break;
            currentScope=keyword+"|"+getSearchUrl();
            if(cursor!=null&&!cursor.accepts(currentScope))continue;
            if (shouldStop() || requiresSmsVerification() || !submit(keyword)) {
                if (!shouldStop() && stopReason == null) stopReason = "猎聘本轮未能核实申请结果，请检查当前窗口与投递记录";
                break;
            }
            if(cursor!=null&&!com.getjobs.worker.utils.DeliveryRoundBudget.yielded())
                cursor.nextScope(k+1<keywords.size()?keywords.get(k+1)+"|"+getSearchUrl():null);
        }
        if(cursor!=null&&stopReason==null&&!shouldStop()&&!com.getjobs.worker.utils.DeliveryRoundBudget.yielded())cursor.complete();
        return resultList.size();
    }

    // ========== 解析接口JSON并保存到数据库 ==========
    private void parseAndPersistLiepinData(String json) {
        try {
            ObjectMapper mapper = new ObjectMapper();
            JsonNode root = mapper.readTree(json);
            // 兼容两种结构：data.data.jobCardList 或 data.jobCardList
            JsonNode cardList = root.path("data").path("data").path("jobCardList");
            if (!cardList.isArray()) {
                cardList = root.path("data").path("jobCardList");
            }
            if (!cardList.isArray()) {
                log.warn("猎聘搜索响应未包含职位列表，code={}，message={}",
                        root.path("code").asText(""), root.path("msg").asText(root.path("message").asText("")));
                return;
            }
            lastApiEntities.clear();
            for (JsonNode item : cardList) {
                JsonNode job = item.path("job");
                JsonNode comp = item.path("comp");
                JsonNode recruiter = item.path("recruiter");

                Long jobId = readLong(job.path("jobId"));
                if (jobId == null) {
                    continue;
                }

                LiepinEntity entity = new LiepinEntity();
                entity.setJobId(jobId);
                entity.setJobTitle(readText(job.path("title")));
                entity.setJobLink(readText(job.path("link")));
                entity.setJobSalaryText(readText(job.path("salary")));
                entity.setJobArea(readText(job.path("dq")));
                entity.setJobEduReq(readText(job.path("requireEduLevel")));
                entity.setJobExpReq(readText(job.path("requireWorkYears")));
                entity.setJobPublishTime(readText(job.path("refreshTime")));

                entity.setCompId(readLong(comp.path("compId")));
                entity.setCompName(readText(comp.path("compName")));
                entity.setCompIndustry(readText(comp.path("compIndustry")));
                entity.setCompScale(readText(comp.path("compScale")));

                entity.setHrId(readText(recruiter.path("recruiterId")));
                entity.setHrName(readText(recruiter.path("recruiterName")));
                entity.setHrTitle(readText(recruiter.path("recruiterTitle")));
                entity.setHrImId(readText(recruiter.path("imId")));

                // 缓存到内存供页面投递显示使用（避免从页面读取文本）
                lastApiEntities.add(entity);
            }
            // 批量持久化：仅不存在时插入，默认 delivered=0
            try {
                liepinService.insertSnapshotsIfNotExistsBatch(lastApiEntities);
            } catch (Exception e) {
                log.warn("批量保存猎聘岗位数据失败: {}", e.getMessage());
            }
        } catch (Exception e) {
            log.warn("解析猎聘JSON失败: {}", e.getMessage());
        }
    }

    private String readText(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) return null;
        String v = node.asText();
        return (v == null || v.isEmpty()) ? null : v;
    }

    private Long readLong(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) return null;
        try {
            if (node.isNumber()) {
                long v = node.asLong();
                return v == 0 ? null : v;
            }
            if (node.isTextual()) {
                String t = node.asText();
                if (t == null || t.isEmpty()) return null;
                long v = Long.parseLong(t.trim());
                return v == 0 ? null : v;
            }
        } catch (Exception ignored) {}
        return null;
    }

    private String safeText(String s) {
        if (s == null) return null;
        return s.replaceAll("\n", " ").replaceAll("【 ", "[").replaceAll(" 】", "]");
    }

    private boolean shouldStop() {
        return com.getjobs.worker.utils.JobUtils.reachedDeliveryLimit(resultList.size()) || (shouldStopCallback != null && Boolean.TRUE.equals(shouldStopCallback.get()));
    }

    private void info(String msg) {
        if (progressCallback != null) {
            progressCallback.onProgress(msg, null, null);
        } else {
            log.info(msg);
        }
    }

    private boolean requiresSmsVerification() {
        if (!page.locator("#smsCode:visible").first().isVisible()) {
            return false;
        }
        stopReason = "猎聘要求短信验证，请在现有窗口完成验证后继续";
        info(stopReason);
        return true;
    }

    private boolean submit(String keyword) {
        // 清洗关键词：去掉前后引号与多余空白
        String cleanKeyword = keyword == null ? "" : keyword.replace("\"", "").trim();
        lastApiEntities.clear();
        page.navigate(getSearchUrl() + "&key=" + java.net.URLEncoder.encode(cleanKeyword, java.nio.charset.StandardCharsets.UTF_8),
                new Page.NavigateOptions().setWaitUntil(com.microsoft.playwright.options.WaitUntilState.DOMCONTENTLOADED).setTimeout(20000));
        
        // 有些结果页只有一页或延迟挂载分页；先等待实际职位，分页不存在时仍处理当前页。
        try {
            page.waitForSelector(JOB_CARDS, new Page.WaitForSelectorOptions()
                    .setState(WaitForSelectorState.ATTACHED).setTimeout(20000));
        } catch (Exception e) {
            com.getjobs.worker.utils.PlatformPageDiagnostics.capture(page, "liepin-list");
            if(page.url().contains("liepin.com/login"))stopReason="@waiting_login";
            info("猎聘未加载出可核对的职位列表，已停止本轮；保留当前登录页面供检查。");
            return false;
        }
        Locator paginationBox = page.locator(PAGINATION_BOX);
        Locator lis = paginationBox.locator("li");
        setMaxPage(lis);
        
        for (int i = 0; i < maxPage; i++) {
            if(com.getjobs.worker.utils.DeliveryRoundBudget.reached())break;
            if (shouldStop() || requiresSmsVerification()) {
                info("收到停止指令，结束分页循环");
                return false;
            }
            try {
                // 尝试关闭订阅弹窗
                Locator closeBtn = page.locator(SUBSCRIBE_CLOSE_BTN);
                if (closeBtn.count() > 0) {
                    closeBtn.click();
                }
            } catch (Exception ignored) {
            }
            
        // 等待岗位卡片挂载（不要求可见，避免因遮挡造成超时）
        page.waitForSelector(
            JOB_CARDS,
            new Page.WaitForSelectorOptions()
                .setState(WaitForSelectorState.ATTACHED)
                .setTimeout(15000)
        );
            // 接口响应在卡片渲染前就已到达并被 onResponse 处理，这里不能再等 30 秒默认超时，
            // 否则每页白白卡住半分钟。lastApiEntities 为空时才短暂等一下。
            if (lastApiEntities.isEmpty()) {
                try {
                    page.waitForResponse(r -> {
                        try {
                            String u = r.url();
                            return u != null && u.contains("com.liepin.searchfront4c.pc-search-job") && r.status() == 200;
                        } catch (Exception ignored) { return false; }
                    }, new Page.WaitForResponseOptions().setTimeout(3000), () -> {});
                } catch (Exception ignored) {}
            }
            info(String.format("正在投递【%s】第【%d】页...", cleanKeyword, i + 1));
            int before = resultList.size();
            currentPage=i+1;
            if(cursor!=null&&currentPage>=cursor.page())cursor.at(currentScope,currentPage,0,"@page");
            if ((cursor==null||currentPage>=cursor.page())&&!submitJob() || shouldStop()) {
                return false;
            }
            if (resultList.size() == before) {
                com.getjobs.worker.utils.PlatformPageDiagnostics.capture(page, "liepin-list");
            }
            
            // 查找下一页按钮（AntD v5 结构）
            paginationBox = page.locator(PAGINATION_BOX);
            Locator nextLi = paginationBox.locator(NEXT_PAGE);
            if (nextLi.count() > 0) {
                String cls = nextLi.first().getAttribute("class");
                boolean disabled = cls != null && cls.contains("ant-pagination-disabled");
                if (!disabled) {
                    lastApiEntities.clear(); // 下一页接口数据到达前不要沿用上一页的
                    Locator btn = nextLi.first().locator("button.ant-pagination-item-link");
                    if (btn.count() > 0) {
                        btn.first().click();
                    } else {
                        nextLi.first().click();
                    }
                } else {
                    break;
                }
            } else {
                break;
            }
        }
        info(String.format("【%s】关键词投递完成！", cleanKeyword));
        return true;
    }

    private String getSearchUrl() {
        String baseUrl = "https://www.liepin.com/zhaopin/?";
        StringBuilder sb = new StringBuilder(baseUrl);
        // 直接拼接参数，参数为空则忽略
        if (config.getCityCode() != null && !config.getCityCode().isEmpty()) {
            sb.append("city=").append(config.getCityCode()).append("&");
            sb.append("dq=").append(config.getCityCode()).append("&");
        }
        if (config.getSalary() != null && !config.getSalary().isEmpty()) {
            sb.append("salary=").append(config.getSalary()).append("&");
        }
        sb.append("currentPage=0");
        return sb.toString();
    }

    private void setMaxPage(Locator lis) {
        try {
            int count = lis.count();
            if (count >= 2) {
                String pageText = lis.nth(count - 2).textContent();
                int page = Integer.parseInt(pageText);
                if (page > 1) {
                    maxPage = page;
                }
            }
        } catch (Exception ignored) {
        }
    }

    private boolean submitJob() {
        // The initial server HTML still uses legacy cards; React replaces it with the split view.
        try {
            page.locator("#lp-search-job-list .search-job-card").first()
                    .waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED).setTimeout(4000));
        } catch (com.microsoft.playwright.TimeoutError ignored) { /* legacy view */ }
        if (page.locator("#lp-search-job-list .search-job-card").count() > 0) {
            info("已识别猎聘分栏职位列表，按职位ID核对后发起沟通。");
            return submitSplitJobs();
        }
        if(matchContext!=null){
            stopReason=page.url().contains("liepin.com/login")?"@waiting_login":"猎聘旧列表无法逐条核对岗位编号，请切换分栏列表";
            return false;
        }
        // 获取hr数量
        Locator jobCards = page.locator(JOB_CARDS);
        int count = jobCards.count();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) {
            if(com.getjobs.worker.utils.DeliveryRoundBudget.reached())return true;
            if (shouldStop() || requiresSmsVerification()) {
                return false;
            }
            // 获取当前岗位卡片（用于后续操作与缺省展示）
            Locator currentJobCard = page.locator(JOB_CARDS).nth(i);
            // 从接口数据获取展示所需字段，若接口数据缺失则使用缺省占位，仍尝试打招呼
            String jobName = null;
            String companyName = null;
            String salary = null;
            String location = null;
            String recruiterName = null;
            if (i < lastApiEntities.size()) {
                LiepinEntity apiEntity = lastApiEntities.get(i);
                jobName = safeText(apiEntity.getJobTitle());
                companyName = safeText(apiEntity.getCompName());
                salary = safeText(apiEntity.getJobSalaryText());
                location = safeText(apiEntity.getJobArea());
                recruiterName = safeText(apiEntity.getHrName());
            }
            if (recruiterName == null) recruiterName = "HR";
            if (jobName == null) jobName = "岗位";
            if (companyName == null) companyName = "公司";
            if (salary == null) salary = "";
            if ("岗位".equals(jobName) || "公司".equals(companyName)) {
                com.getjobs.worker.utils.PlatformPageDiagnostics.capture(page, "liepin-list");
                info("猎聘未能核对岗位和公司信息，已停止本轮。");
                return false;
            }
            if (unifiedCriteria != null) {
                String excluded = unifiedCriteria.exclusion(jobName, location, salary);
                if (excluded != null) { log.info("统一条件跳过 | {} | {}", jobName, excluded); continue; }
                Long cardId = extractJobIdFromCard(currentJobCard);
                if (cardId == null || i >= lastApiEntities.size() || !cardId.equals(lastApiEntities.get(i).getJobId())) {
                    stopReason = "猎聘岗位卡片与筛选数据未能按编号核对，已停止本轮。";
                    info(stopReason);
                    return false;
                }
            }
            String verifiedTitle = jobName;
            if (config.getKeywords().stream().noneMatch(keyword -> com.getjobs.worker.utils.JobUtils.matchesRequestedTitle(verifiedTitle, keyword))) continue;
            
            try {
                // 使用JavaScript滚动到卡片位置，更稳定
                try {
                    // 先滚动到卡片位置
                    page.evaluate("(element) => element.scrollIntoView({behavior: 'instant', block: 'center'})", currentJobCard.elementHandle());
                    // PlaywrightUtil.sleep(1); // 等待滚动完成
                    
                    // 再次确保元素在视窗中
                    page.evaluate("(element) => { const rect = element.getBoundingClientRect(); if (rect.top < 0 || rect.bottom > window.innerHeight) { element.scrollIntoView({behavior: 'instant', block: 'center'}); } }", currentJobCard.elementHandle());
                    // PlaywrightUtil.sleep(1);
                } catch (Exception scrollError) {
                    log.warn("JavaScript滚动失败，尝试页面滚动: {}", scrollError.getMessage());
                    // 备用方案：滚动页面到大概位置
                    page.evaluate("window.scrollBy(0, " + (i * 200) + ")");
                    // PlaywrightUtil.sleep(1);
                }
                
                // 查找HR区域 - 尝试多种可能的HR标签选择器
                Locator hrArea = null;
                String[] hrSelectors = {
                    ".recruiter-info-box",  // 根据页面源码，这是主要的HR区域类名
                    ".recruiter-info, .hr-info, .contact-info",
                    "[class*='recruiter'], [class*='hr-'], [class*='contact']",
                    ".job-card-footer, .card-footer",
                    ".job-bottom, .bottom-info"
                };
                
                for (String selector : hrSelectors) {
                    Locator tempHrArea = currentJobCard.locator(selector);
                    if (tempHrArea.count() > 0) {
                        hrArea = tempHrArea.first();
                        log.debug("找到HR区域，使用选择器: {}", selector);
                        break;
                    }
                }
                
                // 如果找不到特定的HR区域，使用整个卡片
                if (hrArea == null) {
                    log.debug("未找到特定HR区域，使用整个岗位卡片");
                    hrArea = currentJobCard;
                }
                
                // 鼠标悬停到HR区域，触发按钮显示 - 简化悬停逻辑
                boolean hoverSuccess = false;
                int hoverRetries = 3;
                for (int retry = 0; retry < hoverRetries; retry++) {
                    try {
                        // 检查HR区域是否可见，如果不可见则跳过悬停
                        if (!hrArea.isVisible()) {
                            log.debug("HR区域不可见，跳过悬停操作");
                            hoverSuccess = true; // 设为成功，继续后续流程
                            break;
                        }
                        
                        // 直接悬停，不再进行复杂的微调
                        hrArea.hover(new Locator.HoverOptions().setTimeout(5000));
                        hoverSuccess = true;
                        break;
                    } catch (Exception hoverError) {
                        log.warn("第{}次悬停失败: {}", retry + 1, hoverError.getMessage());
                        if (retry < hoverRetries - 1) {
                            // 重试前重新滚动确保元素可见
                            try {
                                page.evaluate("(element) => element.scrollIntoView({behavior: 'instant', block: 'center'})", currentJobCard.elementHandle());
                                Thread.sleep(500); // 等待滚动完成
                            } catch (Exception e) {
                                log.warn("重试前滚动失败: {}", e.getMessage());
                            }
                        }
                    }
                }
                
                if (!hoverSuccess) {
                    log.warn("悬停操作失败，但继续查找按钮");
                    // 不再跳过，而是继续查找按钮，因为有些按钮可能不需要悬停就能显示
                }
                
                // PlaywrightUtil.sleep(1); // 等待按钮显示
                
                // 获取hr名字
                // 已从接口获取 HR 名字，无需再从页面读
                
            } catch (Exception e) {
                log.error("处理岗位卡片失败: {}", e.getMessage());
                continue;
            }
            
            // 查找聊一聊按钮
            Locator button = null;
            String buttonText = "";
            try {
                // 在当前岗位卡片中查找按钮，尝试多种选择器
                
                String[] buttonSelectors = {
                    "button.ant-btn.ant-btn-primary.ant-btn-round",
                    "button.ant-btn.ant-btn-round.ant-btn-primary", 
                    "button[class*='ant-btn'][class*='primary']",
                    "button[class*='ant-btn'][class*='round']",
                    "button[class*='chat'], button[class*='talk']",
                    ".chat-btn, .talk-btn, .contact-btn",
                    "button:has-text('聊一聊')",
                    "button" // 最后尝试所有按钮
                };
                
                for (String selector : buttonSelectors) {
                    try {
                        Locator tempButtons = currentJobCard.locator(selector);
                        int buttonCount = tempButtons.count();
                        log.debug("选择器 '{}' 找到 {} 个按钮", selector, buttonCount);
                        
                        for (int j = 0; j < buttonCount; j++) {
                            Locator tempButton = tempButtons.nth(j);
                            try {
                                if (tempButton.isVisible()) {
                                    String text = tempButton.textContent();
                                    log.debug("按钮文本: '{}'", text);
                                    if (text != null && !text.trim().isEmpty()) {
                                        button = tempButton;
                                        buttonText = text.trim();
                                        // 只关注"聊一聊"按钮
                                        if (text.contains("聊一聊")) {
                                            log.debug("找到目标按钮: '{}'", text);
                                            break;
                                        }
                                    }
                                }
                            } catch (Exception ignore) {
                                log.debug("获取按钮文本失败: {}", ignore.getMessage());
                            }
                        }
                        
                        if (button != null && buttonText.contains("聊一聊")) {
                            break;
                        }
                    } catch (Exception e) {
                        log.debug("选择器 '{}' 查找失败: {}", selector, e.getMessage());
                    }
                }
                
            } catch (Exception e) {
                log.error("查找按钮失败: {}", e.getMessage());
                // 不再保存页面源码
                continue;
            }
            
            // 提取 jobId（用于更新投递状态）
            Long jobIdForUpdate = null;
            if (i < lastApiEntities.size()) {
                jobIdForUpdate = lastApiEntities.get(i).getJobId();
            }
            if (jobIdForUpdate == null) {
                jobIdForUpdate = extractJobIdFromCard(currentJobCard);
            }

            // 检查按钮文本并点击
            if (button != null && buttonText.contains("聊一聊")) {
                try {
                    // 在点击按钮前进行鼠标微调，先向右移动2像素，再向左移动2像素
                    try {
                        var boundingBox = button.boundingBox();
                        if (boundingBox != null) {
                            double centerX = boundingBox.x + boundingBox.width / 2;
                            double centerY = boundingBox.y + boundingBox.height / 2;
                            
                            // 先移动到按钮中心
                            page.mouse().move(centerX, centerY);
                            Thread.sleep(50);
                            
                            // 向右移动2像素
                            page.mouse().move(centerX + 2, centerY);
                            Thread.sleep(50);
                            
                            // 向左移动2像素（回到中心再向左2像素）
                            page.mouse().move(centerX - 2, centerY);
                            Thread.sleep(50);
                            
                            // 回到中心位置
                            page.mouse().move(centerX, centerY);
                            Thread.sleep(50);
                            
                            log.debug("完成鼠标微调，准备点击按钮");
                        }
                    } catch (Exception moveError) {
                        log.warn("鼠标微调失败，直接点击按钮: {}", moveError.getMessage());
                    }
                    
                    button.click(new Locator.ClickOptions().setTimeout(5000));
                    
                    // 猎聘会自动发送打招呼语，所以我们只需要关闭聊天窗口
                    try {
                        // 等待聊天界面加载
                        page.locator(CHAT_HEADER + ":visible, #smsCode:visible").first()
                                .waitFor(new Locator.WaitForOptions().setTimeout(5000));
                        if (requiresSmsVerification()) {
                            return false;
                        }
                    } catch (Exception e) {
                        info("未能确认猎聘已打开聊天，任务已停止。请检查站内沟通记录。");
                        return false;
                    }

                    PlaywrightUtil.sleep(1);
                    com.getjobs.worker.utils.PlatformPageDiagnostics.capture(page, "liepin-chat");
                    Locator receipt = page.getByText(java.util.regex.Pattern.compile("简历已发送|已发送简历|简历投递成功|招呼已发送|打招呼成功"))
                            .and(page.locator(":visible")).first();
                    if (!receipt.isVisible() && !hasConfirmedCurrentGreeting(jobName, companyName)) {
                        stopReason = "猎聘已打开聊天，但发送结果待核实";
                        info(stopReason);
                        return false;
                    }
                    resultList.add(sb.append("【").append(companyName).append(" ").append(jobName).append(" ").append(salary).append(" ").append(recruiterName).append(" ").append("】").toString());
                    sb.setLength(0);
                    if (jobIdForUpdate != null) {
                        liepinService.markDelivered(jobIdForUpdate);
                    }
                    if (confirmedDeliveryCallback != null) confirmedDeliveryCallback.run();

                    if (!closeConfirmedChat()) {
                        stopReason = "猎聘本条申请已确认，聊天窗口未关闭，请核对后继续";
                        info(stopReason);
                        return false;
                    }
                    
                } catch (Exception e) {
                    if (requiresSmsVerification()) {
                        return false;
                    }
                    log.error("点击按钮失败: {}", e.getMessage());
                }
            } else {
                // 如果按钮是“继续聊”，视为已投递
                if (button != null && buttonText.contains("继续聊") && jobIdForUpdate != null) {
                    liepinService.markDelivered(jobIdForUpdate);
                }
                if (button != null) {
                    log.debug("跳过岗位（按钮文本不匹配）: 【{}】的【{}·{}】岗位，按钮文本: '{}'", companyName, jobName, salary, buttonText);
                } else {
                    // 不再保存页面源码
                }
            }
        }
        return true;
    }

    /** New split view: identify each card by jobId, then verify the selected detail before contacting. */
    private boolean submitSplitJobs() {
        Locator cards = page.locator("#lp-search-job-list .search-job-card");
        for (int i = 0; i < cards.count(); i++) {
            if(com.getjobs.worker.utils.DeliveryRoundBudget.reached())return true;
            if (shouldStop() || requiresSmsVerification()) return false;
            Locator card = cards.nth(i);
            String title = card.locator(".search-job-card-name-text").innerText().trim();
            String company = card.locator(".search-job-card-comp-name").innerText().trim();
            if (config.getKeywords().stream().noneMatch(keyword -> com.getjobs.worker.utils.JobUtils.matchesRequestedTitle(title, keyword))) continue;
            Long id = extractJobIdFromCard(card);
            LiepinEntity verified = lastApiEntities.stream().filter(job -> job.getJobId().equals(id)).findFirst().orElse(null);
            if (verified == null || !title.equals(verified.getJobTitle()) || !company.equals(verified.getCompName())) {
                info("猎聘卡片与接口中的岗位信息不一致，已停止本轮。");
                com.getjobs.worker.utils.PlatformPageDiagnostics.capture(page, "liepin-list");
                return false;
            }
            if (unifiedCriteria != null) {
                String excluded = unifiedCriteria.exclusion(title, verified.getJobArea(), verified.getJobSalaryText());
                if (excluded != null) { log.info("统一条件跳过 | {} | {}", title, excluded); continue; }
            }
            String key=String.valueOf(id);
            if(cursor!=null){
                cursor.at(currentScope,currentPage,i,key);
                if(cursor.visited(key))continue;
            }
            if(matchContext!=null&&attempts.seen(matchContext,"liepin",key)) continue;
            boolean begun=false;
            try {
                card.click(new Locator.ClickOptions().setTimeout(5000));
                Locator detail = page.locator(".search-job-detail-card");
                page.waitForCondition(() -> {
                    if (detail.count() == 1) {
                        // Anonymous headhunter clients have no employer name in the right pane.
                        // The site's detail component exposes the actual selected job ID instead.
                        return String.valueOf(id).equals(detail.getAttribute("data-job-id"))
                                && "ready".equals(detail.getAttribute("data-status"))
                                && detail.getByRole(com.microsoft.playwright.options.AriaRole.HEADING,
                                new Locator.GetByRoleOptions().setName(title).setExact(true)).isVisible();
                    }
                    if (!page.getByRole(com.microsoft.playwright.options.AriaRole.HEADING,
                            new Page.GetByRoleOptions().setName(title).setExact(true)).first().isVisible()) return false;
                    Locator companies = page.getByText(company, new Page.GetByTextOptions().setExact(true));
                    for (int j = 0; j < companies.count(); j++) {
                        Locator candidate = companies.nth(j);
                        if (candidate.isVisible() && candidate.locator("xpath=ancestor::*[@id='lp-search-job-list']").count() == 0) return true;
                    }
                    return false;
                }, new Page.WaitForConditionOptions().setTimeout(7000));
                Locator chatButton = (detail.count() == 1 ? detail : page.locator("body"))
                        .getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
                        new Locator.GetByRoleOptions().setName(java.util.regex.Pattern.compile("^(聊一聊|继续聊|继续沟通)$")))
                        .and(page.locator(":visible")).first();
                chatButton.waitFor(new Locator.WaitForOptions().setTimeout(3000));
                if (!chatButton.innerText().trim().equals("聊一聊")) continue;
                if(matchContext!=null){
                    if(detail.count()!=1||!key.equals(detail.getAttribute("data-job-id"))) continue;
                    var job=new com.getjobs.worker.service.MatchRules.Job(key,title,company,verified.getJobSalaryText(),
                            verified.getJobExpReq(),verified.getJobEduReq(),verified.getCompIndustry(),detail.innerText());
                    if(!attempts.evaluate(matchContext,job,unifiedCriteria).allow()) continue;
                    if(shouldStop())return false;
                    if(!key.equals(detail.getAttribute("data-job-id"))||!"ready".equals(detail.getAttribute("data-status"))
                            ||!"聊一聊".equals(chatButton.innerText().trim()))continue;
                    begun=attempts.begin(matchContext,"liepin",key,title,company,java.util.Objects.toString(verified.getJobLink(),""));
                    if(!begun)continue;
                }
                chatButton.click(new Locator.ClickOptions().setTimeout(5000));
                Locator chatReady = page.locator(CHAT_HEADER + ":visible, button.im-ui-basic-send-btn:visible, button.ant-im-drawer-close:visible, #smsCode:visible").first();
                try {
                    chatReady.waitFor(new Locator.WaitForOptions().setTimeout(7000));
                } catch (com.microsoft.playwright.TimeoutError e) {
                    // Opening an established conversation is safe to retry; do not resend a greeting.
                    if (!chatButton.innerText().strip().equals("继续聊")) throw e;
                    chatButton.click(new Locator.ClickOptions().setTimeout(4000));
                    chatReady.waitFor(new Locator.WaitForOptions().setTimeout(10000));
                }
                if (requiresSmsVerification()) return false;
                page.waitForTimeout(1000);
                com.getjobs.worker.utils.PlatformPageDiagnostics.capture(page, "liepin-chat");
                // An open chat alone does not prove an application was sent.
                Locator receipt = page.getByText(java.util.regex.Pattern.compile("简历已发送|已发送简历|简历投递成功|招呼已发送|打招呼成功"))
                        .and(page.locator(":visible")).first();
                try {
                    page.waitForCondition(() -> receipt.isVisible() || hasConfirmedCurrentGreeting(title, company) || shouldStop(),
                            new Page.WaitForConditionOptions().setTimeout(10000));
                } catch (com.microsoft.playwright.TimeoutError ignored) {}
                if (!receipt.isVisible() && !hasConfirmedCurrentGreeting(title, company)) {
                    info("猎聘已打开对应岗位的聊天，尚未取得明确发送回执，已停止本轮并保留窗口供核对。");
                    return false;
                }
                if(begun){
                    if(!key.equals(detail.getAttribute("data-job-id")))return false;
                    attempts.confirmed("liepin",key,"猎聘已确认当前岗位发送");
                    begun=false;
                }
                liepinService.markDelivered(id);
                resultList.add(company + "｜" + title + "｜" + id);
                if (confirmedDeliveryCallback != null) confirmedDeliveryCallback.run();
                info("猎聘已确认发送｜" + company + "｜" + title + "｜jobId=" + id);
                if (!closeConfirmedChat()) {
                    stopReason = "猎聘本条申请已确认，聊天窗口未关闭，请核对后继续";
                    info(stopReason);
                    return false;
                }
            } catch (Exception e) {
                com.getjobs.worker.utils.PlatformPageDiagnostics.capture(page, "liepin-submit");
                log.warn("猎聘所选岗位 {} 投递中断：{}", id, e.getMessage());
                info("猎聘当前岗位未取得可核对的发送结果，已停止本轮。");
                return false;
            } finally {
                if(begun)attempts.uncertain("liepin",key,"已尝试沟通，请核对猎聘消息");
                else if(cursor!=null&&!shouldStop()&&stopReason==null)cursor.finish(key);
            }
        }
        return true;
    }

    /** Retry only the close control after a verified send; never repeat a greeting. */
    private boolean closeConfirmedChat() {
        Locator close = page.locator(CHAT_CLOSE).and(page.locator(":visible")).first();
        if (!close.isVisible()) return true;
        com.microsoft.playwright.ElementHandle currentClose = close.elementHandle();
        try {
            for (int attempt = 1; attempt <= 2; attempt++) {
                if (currentClose.isHidden()) return true;
                try {
                    close.click(new Locator.ClickOptions().setTimeout(4000).setNoWaitAfter(true));
                    page.waitForCondition(currentClose::isHidden, new Page.WaitForConditionOptions().setTimeout(3000));
                    return true;
                } catch (com.microsoft.playwright.PlaywrightException e) {
                    if (currentClose.isHidden()) return true;
                    log.warn("猎聘已确认聊天关闭未完成，第{}次：{}", attempt, e.getMessage());
                }
            }
            return false;
        } finally {
            currentClose.dispose();
        }
    }

    private boolean hasConfirmedCurrentGreeting(String title, String company) {
        Locator send = page.locator("button.im-ui-basic-send-btn:visible").first();
        if (!send.isVisible()) return false;
        // Scope to the current conversation, excluding the background job list and old contacts.
        return Boolean.TRUE.equals(send.evaluate("""
                (send, expected) => {
                  for (let node = send.parentElement; node && node !== document.body; node = node.parentElement) {
                    const texts = Array.from(node.querySelectorAll('*')).filter(el => el.getBoundingClientRect().height > 0)
                      .map(el => (el.textContent || '').trim());
                    if (node.querySelector('#lp-search-job-list') || texts.includes('我的沟通')) return false;
                    if (texts.includes(expected[0]) && texts.includes(expected[1])
                        && texts.includes('希望能进一步了解该职位。')
                        && (texts.includes('未读') || texts.includes('已读'))) return true;
                  }
                  return false;
                }
                """, List.of(title, company)));
    }

    // 从岗位卡片的 data 属性中提取 jobId（兼容 lastApiEntities 缺失场景）
    private Long extractJobIdFromCard(Locator card) {
        try {
            // 新版页面：jobId 在"聊一聊"容器的 data-tlg-ext 里（%7B%22jobId%22%3A%22...）
            Locator chatBox = card.locator("[data-tlg-elem-id='c_pc_search_job_listcard_chat_btn']");
            if (chatBox.count() > 0) {
                String chatExt = chatBox.first().getAttribute("data-tlg-ext");
                if (chatExt != null && !chatExt.isEmpty()) {
                    String decoded = java.net.URLDecoder.decode(chatExt, java.nio.charset.StandardCharsets.UTF_8);
                    String id = new com.fasterxml.jackson.databind.ObjectMapper().readTree(decoded).path("jobId").asText(null);
                    if (id != null && !id.isEmpty()) {
                        return Long.parseLong(id);
                    }
                }
            }
        } catch (Exception ignore) {}
        try {
            String ext = card.getAttribute("data-tlg-ext");
            if (ext != null && !ext.isEmpty()) {
                try {
                    String decoded = java.net.URLDecoder.decode(ext, java.nio.charset.StandardCharsets.UTF_8);
                    com.fasterxml.jackson.databind.JsonNode node = new com.fasterxml.jackson.databind.ObjectMapper().readTree(decoded);
                    String jobIdStr = node.path("jobId").asText(null);
                    if (jobIdStr != null && !jobIdStr.isEmpty()) {
                        return Long.parseLong(jobIdStr);
                    }
                } catch (Exception ignore) {
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\\\\"jobId\\\\\":\\\\\"(\\d+)\\\\\"").matcher(ext);
                    if (m.find()) {
                        return Long.parseLong(m.group(1));
                    }
                }
            }
            String scm = card.getAttribute("data-tlg-scm");
            if (scm != null) {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("jobId=(\\d+)").matcher(scm);
                if (m.find()) {
                    return Long.parseLong(m.group(1));
                }
            }
        } catch (Exception ignore) {}
        return null;
    }
}
