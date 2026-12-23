package com.getjobs.worker;

import com.microsoft.playwright.*;
import com.microsoft.playwright.options.AriaRole;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "GETJOBS_UI_TEST", matches = "1")
class FrontendDeliveryStatusTest {
    Playwright playwright;
    Browser browser;
    Page page;
    AtomicReference<String> phase = new AtomicReference<>("queued");
    java.util.List<String> pageErrors = new java.util.concurrent.CopyOnWriteArrayList<>();

    @BeforeEach void open() throws Exception {
        System.setProperty("playwright.cli.dir", Path.of("build/patchright-driver").toAbsolutePath().toString());
        playwright = Playwright.create();
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setChannel("chrome").setHeadless(true));
        page = browser.newPage();
        page.onPageError(pageErrors::add);
        page.setDefaultTimeout(10_000);
        Path root = Path.of(System.getenv().getOrDefault("GETJOBS_UI_DIRECTORY", "front/out")).toAbsolutePath().normalize();
        page.route("**/*", route -> {
            String urlPath = URI.create(route.request().url()).getPath();
            if (urlPath.startsWith("/api/")) {
                String body;
                if (urlPath.endsWith("/status")) {
                    String state = phase.get();
                    body = "{\"success\":true,\"isLoggedIn\":true,\"isRunning\":" + (!state.equals("blocked"))
                            + ",\"phase\":\"" + state + "\",\"message\":\"测试任务状态\",\"confirmedThisRun\":2}";
                } else if (urlPath.endsWith("/config")) {
                    body = "{\"config\":{\"keywords\":\"[\\\"ai产品经理\\\"]\",\"sendImgResume\":0},\"options\":{\"city\":[],\"jobArea\":[],\"salary\":[],\"industry\":[],\"experience\":[],\"degree\":[],\"scale\":[],\"stage\":[],\"jobType\":[],\"salaryCode\":[]}}";
                } else if (urlPath.contains("blacklist")) body = "[]";
                else body = "{\"success\":true,\"isLoggedIn\":true,\"exists\":false}";
                route.fulfill(new Route.FulfillOptions().setContentType("application/json").setBody(body));
                return;
            }
            Path base = root.resolve(urlPath.substring(1)).normalize();
            if (!base.startsWith(root)) { route.abort(); return; }
            Path file = java.util.List.of(base, Path.of(base + ".html"), base.resolve("index.html")).stream()
                    .filter(Files::isRegularFile).findFirst().orElse(null);
            if (file == null) { route.fulfill(new Route.FulfillOptions().setStatus(404).setBody("")); return; }
            String name = file.toString();
            String type = name.endsWith(".html") ? "text/html" : name.endsWith(".js") ? "application/javascript"
                    : name.endsWith(".css") ? "text/css" : name.endsWith(".json") ? "application/json" : "application/octet-stream";
            try { route.fulfill(new Route.FulfillOptions().setContentType(type).setBodyBytes(Files.readAllBytes(file))); }
            catch (Exception e) { throw new RuntimeException(e); }
        });
    }

    @AfterEach void close() {
        if (!pageErrors.isEmpty()) System.out.println("Frontend errors: " + pageErrors);
        if (browser != null) browser.close(); if (playwright != null) playwright.close();
    }

    @ParameterizedTest @ValueSource(strings = {"boss", "51job", "zhilian", "liepin"})
    void refreshAndLivePollingReflectTheBackendRatherThanLocalButtonState(String platform) {
        page.navigate("http://getjobs.test/" + platform);
        assertThat(page.getByRole(AriaRole.STATUS).filter(new Locator.FilterOptions().setHasText("等待执行"))).isVisible();
        phase.set("waiting");
        assertThat(page.getByRole(AriaRole.STATUS).filter(new Locator.FilterOptions().setHasText("等待下一轮"))).isVisible();
        phase.set("blocked");
        assertThat(page.getByRole(AriaRole.STATUS).filter(new Locator.FilterOptions().setHasText("需要核对"))).isVisible();
        page.reload();
        assertThat(page.getByRole(AriaRole.STATUS).filter(new Locator.FilterOptions().setHasText("需要核对"))).isVisible();
    }

    @Test void unifiedTaskPageDistinguishesTheBrowserQueueFromActualExecution() {
        page.navigate("http://getjobs.test/applications");
        assertThat(page.getByText("等待执行", new Page.GetByTextOptions().setExact(true)).first()).isVisible();
        assertThat(page.getByText("本次确认 2 条", new Page.GetByTextOptions().setExact(true)).first()).isVisible();
        phase.set("running");
        assertThat(page.getByText("正在投递", new Page.GetByTextOptions().setExact(true)).first()).isVisible(
                new com.microsoft.playwright.assertions.LocatorAssertions.IsVisibleOptions().setTimeout(15000));
    }

    @Test void oneClickStartsAllFourPlatformsAndRepeatedClicksKeepExistingTasks() throws Exception {
        var states = new java.util.concurrent.ConcurrentHashMap<String,String>();
        var writes = routeQuickStart(states, java.util.Set.of(), java.util.Set.of(), false);
        page.navigate("http://getjobs.test/applications");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("一键开投").setExact(true)).click();
        Locator results = page.locator("section[aria-label='一键开投结果']");
        assertThat(results).containsText("已加入队列 4 个平台");
        org.junit.jupiter.api.Assertions.assertEquals(java.util.Set.of("/api/boss/start", "/api/liepin/start",
                "/api/51job/start", "/api/zhilian/start"), new java.util.HashSet<>(writes));
        org.junit.jupiter.api.Assertions.assertEquals(4, writes.size());
        Files.createDirectories(Path.of("outputs/delivery-recovery-20261204/one-click"));
        page.screenshot(new Page.ScreenshotOptions().setPath(Path.of("outputs/delivery-recovery-20261204/one-click/ui.png")).setFullPage(true));
        page.reload();
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("一键开投").setExact(true)).click();
        assertThat(results).containsText("已加入队列 0 个平台");
        assertThat(results.locator("p").filter(new Locator.FilterOptions().setHasText("已在队列中"))).hasCount(4);
        org.junit.jupiter.api.Assertions.assertEquals(4, writes.size());
    }

    @Test void oneClickSkipsActiveAndLoggedOutPlatformsAndContinuesAfterAnError() {
        var states = new java.util.concurrent.ConcurrentHashMap<String,String>(); states.put("boss", "queued");
        var writes = routeQuickStart(states, java.util.Set.of("zhilian"), java.util.Set.of("liepin"), false);
        page.navigate("http://getjobs.test/applications");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("一键开投").setExact(true)).click();
        Locator results = page.locator("section[aria-label='一键开投结果']");
        assertThat(results).containsText("已加入队列 1 个平台");
        assertThat(results).containsText("已在队列中");
        assertThat(results).containsText("测试平台暂不可用");
        assertThat(results).containsText("51job：已加入投递队列");
        assertThat(results).containsText("需要登录");
        org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of("/api/liepin/start", "/api/51job/start"), writes);
    }

    @Test void oneClickRequiresReviewForUnknownResultsAndExplicitImageAttachments() {
        var states = new java.util.concurrent.ConcurrentHashMap<String,String>();
        states.put("liepin", "blocked"); states.put("51job", "queued"); states.put("zhilian", "queued");
        var writes = routeQuickStart(states, java.util.Set.of(), java.util.Set.of(), true);
        page.navigate("http://getjobs.test/applications");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("一键开投").setExact(true)).click();
        Locator results = page.locator("section[aria-label='一键开投结果']");
        assertThat(results).containsText("已加入队列 0 个平台");
        assertThat(results).containsText("请通过新建投递先确认图片附件");
        assertThat(results).containsText("需要先核对当前申请");
        org.junit.jupiter.api.Assertions.assertTrue(writes.isEmpty());
    }

    @Test void bossTextOnlyPreparationCanStartWithAPreviouslySelectedPdf() {
        var writes = routeQuickStart(new java.util.concurrent.ConcurrentHashMap<>(), java.util.Set.of(), java.util.Set.of(), false);
        page.addInitScript("localStorage.setItem('getjobs.delivery.preparation.v1',JSON.stringify({platform:'boss',fileId:'previous-file'}))");
        page.navigate("http://getjobs.test/applications?prepare=1");
        Locator start = page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("确认并开始").setExact(true));
        assertThat(start).isEnabled(); start.click();
        assertThat(page.getByRole(AriaRole.DIALOG, new Page.GetByRoleOptions().setName("准备投递").setExact(true))).isHidden();
        assertThat(page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("一键开投").setExact(true))).isVisible();
        org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of("/api/boss/start"), writes);
    }

    @Test void onlineExperienceStartsABatchAndPageReloadRestoresTheSameServerTask() {
        var starts = new java.util.concurrent.atomic.AtomicInteger();
        routeOnlineBatch(false, starts);
        page.navigate("http://getjobs.test/resume");
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("在线经历").setExact(true)).click();
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("录入经历").setExact(true)).click();
        page.getByLabel("经历类型").selectOption("PROJECT");
        page.getByLabel("项目名称").fill("个人项目验收");
        page.getByLabel("项目角色").fill("项目负责人");
        page.getByLabel("开始年月").fill("2025-01");page.getByLabel("结束年月").fill("2025-03");
        page.getByLabel("项目描述").fill("已核对的个人项目描述");
        page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName(java.util.regex.Pattern.compile("检查并预览"))).click();
        page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("开始连续填写（1项）").setExact(true)).click();
        assertThat(page.locator("section[aria-label='连续填写进度']")).containsText("已完成 0/1");
        org.junit.jupiter.api.Assertions.assertEquals(1,starts.get());
        page.reload();
        page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("在线经历").setExact(true)).click();
        assertThat(page.locator("section[aria-label='连续填写进度']")).containsText("已完成 0/1");
        org.junit.jupiter.api.Assertions.assertEquals(1,starts.get());
    }

    @Test void onlineExperienceRestoresBackendProgressAndPauseResumeDoNotStartAnotherTask() throws Exception {
        var starts=new java.util.concurrent.atomic.AtomicInteger();routeOnlineBatch(true,starts);
        page.addInitScript("localStorage.setItem('getjobs.online-experience.task','old-completed')");
        page.navigate("http://getjobs.test/resume");
        page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("在线经历").setExact(true)).click();
        Locator progress=page.locator("section[aria-label='连续填写进度']");assertThat(progress).containsText("已完成 3/10");
        page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("暂停").setExact(true)).click();
        assertThat(progress).containsText("已暂停");
        page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("继续填写").setExact(true)).click();
        assertThat(progress).containsText("已完成 4/10");
        org.junit.jupiter.api.Assertions.assertEquals(0,starts.get());
        java.nio.file.Files.createDirectories(Path.of("outputs/online-experience-continuous-20261210"));
        page.screenshot(new Page.ScreenshotOptions().setPath(Path.of("outputs/online-experience-continuous-20261210/ui-resumed.png")).setFullPage(true));
    }

    @Test void commonConditionsAreSavedAppliedAndLimitOneClickToTheSelectedPlatform() throws Exception {
        var writes=routeQuickStart(new java.util.concurrent.ConcurrentHashMap<>(),java.util.Set.of(),java.util.Set.of(),false);
        var json=new com.fasterxml.jackson.databind.ObjectMapper();
        var value=new java.util.LinkedHashMap<String,Object>();value.put("revision",0);value.put("criteria",null);value.put("cities",java.util.List.of("全国","北京"));value.put("mappings",java.util.List.of());value.put("appliedPlatforms",java.util.List.of());
        var stages=new java.util.ArrayList<String>();
        page.route("**/api/job-search/preferences**",route->{
            org.junit.jupiter.api.Assertions.assertEquals("1",route.request().headers().get("x-getjobs-preferences"));
            try {
                if(route.request().method().equals("PUT")){
                    var body=json.readTree(route.request().postData());value.put("criteria",body.get("criteria"));value.put("revision",1);
                    value.put("mappings",java.util.List.of(java.util.Map.of("platform","51job","ready",true,"notes",java.util.List.of())));stages.add("saved");
                }else if(route.request().method().equals("POST")){
                    org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of("saved"),stages);stages.add("applied");value.put("appliedPlatforms",java.util.List.of("51job"));
                }
                route.fulfill(new Route.FulfillOptions().setContentType("application/json").setBody(json.writeValueAsString(value)));
            }catch(Exception e){throw new RuntimeException(e);}
        });
        page.navigate("http://getjobs.test/applications");page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("求职条件").setExact(true)).click();
        page.getByLabel("岗位关键词",new Page.GetByLabelOptions().setExact(true)).fill("AI产品经理、Agent产品经理");
        page.getByLabel("城市",new Page.GetByLabelOptions().setExact(true)).fill("北京");page.getByLabel("最低",new Page.GetByLabelOptions().setExact(true)).fill("15000");page.getByLabel("最高",new Page.GetByLabelOptions().setExact(true)).fill("30000");
        page.locator("details").filter(new Locator.FilterOptions().setHasText("投递平台")).locator("summary").click();
        page.getByLabel("Boss直聘",new Page.GetByLabelOptions().setExact(true)).uncheck();page.getByLabel("猎聘",new Page.GetByLabelOptions().setExact(true)).uncheck();page.getByLabel("智联招聘",new Page.GetByLabelOptions().setExact(true)).uncheck();
        page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("保存并应用").setExact(true)).click();
        assertThat(page.getByRole(AriaRole.STATUS).filter(new Locator.FilterOptions().setHasText("已应用到 1 个平台"))).isVisible();
        Files.createDirectories(Path.of("outputs/one-click-implementation-20261211"));page.screenshot(new Page.ScreenshotOptions().setPath(Path.of("outputs/one-click-implementation-20261211/common-preferences-ui.png")));
        page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("关闭求职条件").setExact(true)).click();
        page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("一键开投").setExact(true)).click();
        assertThat(page.locator("section[aria-label='一键开投结果']")).containsText("已加入队列 1 个平台");
        org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of("/api/51job/start"),writes);
        org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of("saved","applied"),stages);
        org.junit.jupiter.api.Assertions.assertTrue(pageErrors.isEmpty());
    }

    @Test void unreadableCommonConditionsDoNotFallBackToStartingEveryPlatform(){
        var writes=routeQuickStart(new java.util.concurrent.ConcurrentHashMap<>(),java.util.Set.of(),java.util.Set.of(),false);
        page.route("**/api/job-search/preferences",route->route.fulfill(new Route.FulfillOptions().setStatus(500).setContentType("application/json").setBody("{\"message\":\"条件读取失败\"}")));
        page.navigate("http://getjobs.test/applications");page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("一键开投").setExact(true)).click();
        assertThat(page.getByRole(AriaRole.ALERT).filter(new Locator.FilterOptions().setHasText("条件读取失败"))).isVisible();org.junit.jupiter.api.Assertions.assertTrue(writes.isEmpty());
    }

    @Test void confirmedEducationCorrectionsAreReloadedFromTheSameProfileWithoutChangingTheSource() throws Exception {
        var json=new com.fasterxml.jackson.databind.ObjectMapper();
        String content="教育背景\n示例大学｜2019-2024\n建筑学（五年制）\n工作经历\n示例公司｜产品经理｜2025.01–2025.03\n• 保留原文  两个空格。";
        var profile=new java.util.concurrent.atomic.AtomicReference<com.fasterxml.jackson.databind.node.ObjectNode>();
        var saves=new java.util.concurrent.atomic.AtomicInteger();
        page.route("**/api/**",route->{try{
            String path=URI.create(route.request().url()).getPath();Object result;
            if(path.equals("/api/resumes"))result=java.util.Map.of("documents",java.util.List.of(java.util.Map.of("id","source","revision",17,"kind","MASTER","title","原始简历","content",content)),"reviews",java.util.List.of());
            else if(path.equals("/api/resumes/online-experience/platforms"))result=java.util.List.of(java.util.Map.of("id","51job","name","51job","status","edit_trial","message","","url","https://www.51job.com/resume/center?lang=c"));
            else if(path.equals("/api/resumes/online-experience/tasks"))result=java.util.List.of();
            else if(path.equals("/api/resumes/profiles")){
                assertEquals("POST",route.request().method());var input=json.readTree(route.request().postData());assertEquals("source",input.path("documentId").asText());assertEquals(17,input.path("sourceRevision").asInt());
                if(profile.get()==null){var p=json.createObjectNode();p.put("id","profile").put("revision",1).put("sourceCurrent",true);p.set("items",input.get("items").deepCopy());profile.set(p);for(var row:p.withArray("items")){((com.fasterxml.jackson.databind.node.ObjectNode)row.get("source")).put("profileId","profile").put("profileRevision",1);}}
                result=profile.get();
            }else if(path.equals("/api/resumes/profiles/profile")){
                assertEquals("PUT",route.request().method());var input=json.readTree(route.request().postData());assertEquals(1,input.path("revision").asInt());saves.incrementAndGet();var p=profile.get();p.put("revision",2);
                for(var row:p.withArray("items")){for(var edit:input.path("entries"))if(edit.path("entryId").asText().equals(row.path("source").path("entryId").asText()))((com.fasterxml.jackson.databind.node.ObjectNode)row).set("entry",edit.get("entry"));((com.fasterxml.jackson.databind.node.ObjectNode)row.get("source")).put("profileRevision",2);}result=p;
            }else{route.fallback();return;}
            route.fulfill(new Route.FulfillOptions().setContentType("application/json").setBody(json.writeValueAsString(result)));
        }catch(Exception e){throw new RuntimeException(e);}});
        page.navigate("http://getjobs.test/resume");page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("在线经历").setExact(true)).click();
        assertThat(page.getByRole(AriaRole.DIALOG,new Page.GetByRoleOptions().setName("招聘网站在线经历").setExact(true))).isVisible();
        page.getByLabel("平台",new Page.GetByLabelOptions().setExact(true)).selectOption("51job");page.getByLabel("经历来源",new Page.GetByLabelOptions().setExact(true)).selectOption("source");
        page.getByLabel("示例大学",new Page.GetByLabelOptions().setExact(true)).check();page.getByText("核对字段",new Page.GetByTextOptions().setExact(true)).click();
        page.getByLabel("入学年月",new Page.GetByLabelOptions().setExact(true)).fill("2019-09");page.getByLabel("毕业年月",new Page.GetByLabelOptions().setExact(true)).fill("2024-06");page.getByLabel("学历",new Page.GetByLabelOptions().setExact(true)).fill("本科");
        page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("关闭招聘网站在线经历").setExact(true)).click();
        assertThat(page.getByRole(AriaRole.DIALOG,new Page.GetByRoleOptions().setName("招聘网站在线经历").setExact(true))).isHidden();assertEquals(1,saves.get());
        page.reload();page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("在线经历").setExact(true)).click();page.getByLabel("平台",new Page.GetByLabelOptions().setExact(true)).selectOption("51job");page.getByLabel("经历来源",new Page.GetByLabelOptions().setExact(true)).selectOption("source");
        page.getByLabel("示例大学",new Page.GetByLabelOptions().setExact(true)).check();page.getByText("核对字段",new Page.GetByTextOptions().setExact(true)).click();
        assertThat(page.getByLabel("入学年月",new Page.GetByLabelOptions().setExact(true))).hasValue("2019-09");assertThat(page.getByLabel("毕业年月",new Page.GetByLabelOptions().setExact(true))).hasValue("2024-06");assertEquals(1,saves.get());
        assertTrue(pageErrors.isEmpty(),pageErrors.toString());
    }

    private void routeOnlineBatch(boolean existing, java.util.concurrent.atomic.AtomicInteger starts) {
        var json=new com.fasterxml.jackson.databind.ObjectMapper();
        var task=new java.util.LinkedHashMap<String,Object>();task.put("id","persistent-batch");task.put("platform","boss");
        task.put("status",existing?"running":"queued");task.put("message","正在处理本批经历");task.put("total",existing?10:1);
        task.put("verified",existing?3:0);task.put("unchanged",0);task.put("blocked",0);task.put("items",java.util.List.of());
        var created=new java.util.concurrent.atomic.AtomicBoolean(existing);
        page.route("**/api/**",route->{
            try {
            String path=URI.create(route.request().url()).getPath();Object result;
            if(path.equals("/api/resumes"))result=java.util.Map.of("documents",java.util.List.of(),"reviews",java.util.List.of());
            else if(path.equals("/api/resumes/online-experience/platforms"))result=java.util.List.of(java.util.Map.of("id","boss","name","BOSS直聘","status","trial","message","","url","https://www.zhipin.com/web/geek/resume"));
            else if(path.equals("/api/resumes/online-experience/preview")||path.equals("/api/resumes/online-experience/preflight")){
                var input=json.readTree(route.request().postData());
                if(path.endsWith("/preflight"))input=input.get("selections").get(0);
                var change=new java.util.LinkedHashMap<String,Object>();change.put("index",0);change.put("action","ADD");change.put("before",null);
                change.put("after",input.get("entries").get(0).get("entry"));change.put("message",null);
                result=java.util.Map.of("status","ready","token","batch-token","existing",java.util.List.of(),"changes",java.util.List.of(change));
            }else if(path.equals("/api/resumes/online-experience/tasks")){
                if(route.request().method().equals("POST")){starts.incrementAndGet();created.set(true);result=task;}
                else if(created.get()&&existing){
                    var old=new java.util.LinkedHashMap<String,Object>(task);old.put("id","old-completed");old.put("status","completed");old.put("verified",10);
                    result=java.util.List.of(old,task);
                }else result=created.get()?java.util.List.of(task):java.util.List.of();
            }else if(path.startsWith("/api/resumes/online-experience/tasks/persistent-batch")){
                if(path.endsWith("/pause"))task.put("status","paused");
                if(path.endsWith("/resume")){task.put("status","running");task.put("verified",4);}
                result=task;
            }else{route.fallback();return;}
            if(path.endsWith("/preflight"))result=java.util.Map.of("platforms",java.util.List.of(java.util.Map.of("platform","boss","preview",result)),"gaps",java.util.List.of());
            route.fulfill(new Route.FulfillOptions().setContentType("application/json").setBody(json.writeValueAsString(result)));
            } catch (com.fasterxml.jackson.core.JsonProcessingException error) { throw new IllegalStateException(error); }
        });
    }

    private java.util.List<String> routeQuickStart(java.util.Map<String,String> states, java.util.Set<String> loggedOut,
                                                  java.util.Set<String> failures, boolean bossImage) {
        var writes = new java.util.concurrent.CopyOnWriteArrayList<String>();
        page.route("**/api/**", route -> {
            String path = URI.create(route.request().url()).getPath();
            String platform = path.split("/")[2];
            if (!route.request().method().equals("GET")) writes.add(path);
            String body;
            if (path.endsWith("/status")) {
                String state = states.getOrDefault(platform, "idle");
                body = "{\"isLoggedIn\":" + !loggedOut.contains(platform) + ",\"isRunning\":" + state.equals("queued")
                        + ",\"phase\":\"" + state + "\",\"confirmedThisRun\":0}";
            } else if (path.endsWith("/config")) {
                body = "{\"config\":{\"keywords\":[\"AI产品经理\"],\"cityCode\":\"010\",\"sendImgResume\":"
                        + (platform.equals("boss") && bossImage ? 1 : 0) + "}}";
            } else if (path.endsWith("/start")) {
                org.junit.jupiter.api.Assertions.assertNull(route.request().postData(), "Reuse saved settings without replacing the attachment or filters");
                if (failures.contains(platform)) {
                    route.fulfill(new Route.FulfillOptions().setStatus(500).setContentType("application/json")
                            .setBody("{\"message\":\"测试平台暂不可用\"}")); return;
                }
                states.put(platform, "queued"); body = "{\"success\":true,\"status\":\"started\"}";
            } else if (path.equals("/api/resumes/artifacts")) {
                body = "[{\"id\":\"previous-file\",\"title\":\"已确认简历.pdf\",\"pages\":2,\"sha256\":\"test\"}]";
            } else { route.fallback(); return; }
            route.fulfill(new Route.FulfillOptions().setContentType("application/json").setBody(body));
        });
        return writes;
    }
}
