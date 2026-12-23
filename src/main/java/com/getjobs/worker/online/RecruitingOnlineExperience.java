package com.getjobs.worker.online;

import com.getjobs.application.service.OnlineExperienceService;
import com.getjobs.application.service.OnlineExperienceService.Change;
import com.getjobs.application.service.OnlineExperienceService.Entry;
import com.getjobs.application.service.OnlineExperienceService.Existing;
import com.getjobs.application.service.OnlineExperienceService.Kind;
import com.getjobs.application.service.OnlineExperienceService.Pause;
import com.getjobs.application.service.OnlineExperienceService.Site;
import com.getjobs.application.service.OnlineExperienceService.Snapshot;
import com.microsoft.playwright.ElementHandle;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.TimeoutError;
import com.microsoft.playwright.options.WaitUntilState;
import java.net.URI;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Edits existing résumés through the visible Liepin and Zhaopin web forms. */
public final class RecruitingOnlineExperience implements Site {
    private static final String LIEPIN_EDITORS = "[class*='workExpEdit--']:visible, [class*='projectExpEdit--']:visible";
    private static final String ZHILIAN_EDITORS = ".job-exp-edit-wrapper:visible, .project-exp-edit-wrapper:visible";
    private static final String ZHILIAN_INTERNSHIP = ".job-exp-edit-internship input[type='checkbox']";
    private static final Set<String> NAVIGATION_STATES = Set.of("external_page", "needs_navigation");
    private static final Pattern CHINESE_RESUME = Pattern.compile("(?:^|&)langKind=0(?:&|$)");
    private static final Pattern LIEPIN_PREVIEW_ID = Pattern.compile("(?:^|&)resId=[^&]+");
    private static final String FORM_STATE = """
            (form, excludes) => JSON.stringify({
              fields: [...form.querySelectorAll('input, textarea, select, [contenteditable=true]')]
                .filter(el => !excludes.some(selector => el.matches(selector)))
                .map(el => [el.tagName, el.id, el.name, el.type, el.value, el.checked, el.disabled,
                    el.selectedIndex, el.isContentEditable ? el.textContent : null]),
              selections: [...form.querySelectorAll('.panel-input__item, [class*="select-selection-item"]')]
                .map(el => el.textContent)
            })
            """;

    private final OnlineResumePortal portal;
    private final Page page;
    private final boolean liepin;
    private final String name;
    private String recentScope;
    private Locator adding;
    private String addedState;
    private String draftScope;
    private Change pending;
    private ElementHandle openedEditor;
    private String otherFields;

    public RecruitingOnlineExperience(OnlineResumePortal portal, boolean liepin) {
        this.portal = portal;
        this.page = portal.page();
        this.liepin = liepin;
        name = liepin ? "猎聘" : "智联招聘";
    }

    @Override public Snapshot read(boolean refresh) {
        if (portal.closed()) throw new Pause("browser_closed", name + "浏览器标签页已关闭。");
        if (NAVIGATION_STATES.contains(portal.inspect().status())) portal.open();
        requireResume();
        if(adding!=null&&!adding.isVisible()){adding=null;addedState=null;}
        if (hasOpenForm()) {
            throw new Pause("draft_open", "请在" + name + "处理已打开的编辑表单，再重新读取。");
        }
        // A failed or interrupted submission can leave the last editor handle alive after manual cancellation.
        releaseForm();
        String before = selectedResume().count() == 1 ? resumeKey() : null;
        if (refresh && before != null) {
            page.reload(new Page.ReloadOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(10000));
        }
        try {
            page.waitForCondition(() -> !onResume() || selectedResume().count() == 1
                            && OnlineResumeListing.hasRecruitingSections(page, liepin),
                    new Page.WaitForConditionOptions().setTimeout(9000));
        } catch (TimeoutError ignored) {
            // The next check reports a missing selection without using an empty résumé.
        }
        requireResume();
        String key = resumeKey();
        if (before != null && !before.equals(key)) throw stale();
        if (visibleEditors().count() > 0) {
            throw new Pause("draft_open", "请先关闭" + name + "编辑表单，再读取简历。");
        }
        List<Existing> rows = liepin ? OnlineResumeListing.liepin(page).entries() : OnlineResumeListing.zhilian(page);
        recentScope = key;
        return new Snapshot(key, rows, liepin ? "猎聘中文简历" : selectedResume().textContent().strip());
    }

    @Override public void edit(Change change) {
        String expectedScope = recentScope;
        Snapshot snapshot = read(false);
        if(change.before()==null){
            if(!snapshot.account().equals(expectedScope))throw stale();
            beginInsert(change,snapshot);
            return;
        }
        if(change.after().kind()==Kind.EDUCATION)throw new Pause("needs_input","请先在网站核对已有教育记录。");
        int index = snapshot.entries().indexOf(change.before());
        if (index < 0 || !snapshot.account().equals(expectedScope)) throw stale();
        boolean project = change.before().entry().kind() == Kind.PROJECT;
        Locator work = cards(false);
        Locator card = project ? cards(true).nth(index - work.count()) : work.nth(index);
        Entry selected = liepin ? OnlineResumeListing.liepinEntry(card, project) : OnlineResumeListing.zhilianEntry(card, project);
        if (!selected.equals(change.before().entry())) throw stale();

        Locator edit = liepin ? card.locator("[class*='listItemViewInner--']")
                : card.locator(project ? ".project-exp-pre-item-edit" : ".job-exp-pre-item-edit");
        if (!liepin) card.hover(new Locator.HoverOptions().setTimeout(5000));
        edit.click(new Locator.ClickOptions().setTimeout(5000));
        try {
            page.waitForCondition(() -> visibleEditors().count() != 0 || !onResume(),
                    new Page.WaitForConditionOptions().setTimeout(6500));
        } catch (TimeoutError failure) {
            throw new Pause("unsupported_page", name + "未打开可识别的经历表单。");
        }
        requireResume();
        draftScope = expectedScope;
        pending = change;
        Locator form = form();
        openedEditor = form.elementHandle(new Locator.ElementHandleOptions().setTimeout(4000));
        Locator box = description(form);
        if (!box.inputValue().equals(selected.description()) || !editorMatches(form, selected)) {
            throw new Pause("stale", name + "表单中的原值与预览不同，请重新核对。");
        }
        otherFields = fields(form, false);
        if (correctsInternship()) {
            Locator checkbox = form.locator(".job-exp-edit-internship");
            checkbox.click(new Locator.ClickOptions().setTimeout(5000));
            if (!form.locator(ZHILIAN_INTERNSHIP).isChecked()) {
                throw new Pause("unsupported_page", "智联实习选项无法确认，请在网站查看。");
            }
        }
        if (!box.inputValue().equals(change.after().description())) {
            box.fill(change.after().description(), new Locator.FillOptions().setTimeout(5000));
        }
        // Recheck displayed options after both form events, even if the frontend rerenders the row.
        ensureUnchanged(form);
    }

    private void beginInsert(Change change,Snapshot snapshot){
        Entry e=change.after();
        if(snapshot.entries().stream().anyMatch(x->x.entry().name().equals(e.name())&&x.entry().start().equals(e.start())))
            throw new Pause("needs_review","已有同名同月经历，请先核对");
        var section=OnlineResumeListing.section(page,liepin,e.kind());
        if(section.count()!=1)throw new Pause("needs_input","无法确认简历栏目，请在网站补充后回读");
        var open=IntentionForm.button(section,"添加|新增|添加(?:工作|项目|教育)经历|新增(?:工作|项目|教育)经历");
        if(open.count()!=1)throw new Pause("needs_input","未识别唯一的新增入口，请在网站补充后回读");
        open.click(new Locator.ClickOptions().setTimeout(3000));
        String heading=switch(e.kind()){case EDUCATION->"教育";case PROJECT->"项目";default->"工作";};
        var editor=section.locator("form:visible").or(page.locator("[role=dialog]:visible")
                .filter(new Locator.FilterOptions().setHasText(heading+"经历")));
        editor.waitFor(new Locator.WaitForOptions().setTimeout(4000));
        if(editor.count()!=1||!snapshot.account().equals(resumeKey()))throw stale();
        pending=change;
        draftScope=snapshot.account();
        adding=editor;
        if(e.kind()==Kind.EDUCATION){
            IntentionForm.fill(editor,"学校名称|毕业院校|就读学校",e.name());
            IntentionForm.fill(editor,"专业名称|所学专业",e.major());
            IntentionForm.fill(editor,"学历",e.degree());
            IntentionForm.fill(editor,"就读形式|学习形式|教育类型",e.educationType());
            IntentionForm.fill(editor,"在校经历|在校表现|教育描述",e.description());
        }else{
            IntentionForm.fill(editor,e.kind()==Kind.PROJECT?"项目名称":"公司名称|所在公司",e.name());
            IntentionForm.fill(editor,e.kind()==Kind.PROJECT?"项目角色|担任角色":"职位名称|担任职位",e.role());
            if(e.kind()==Kind.INTERNSHIP){
                var internship=editor.getByRole(com.microsoft.playwright.options.AriaRole.CHECKBOX,
                        new Locator.GetByRoleOptions().setName(Pattern.compile("实习")));
                if(internship.count()!=1)throw new Pause("needs_input","缺少可核实的实习选项");
                internship.check(new Locator.CheckOptions().setTimeout(2500));
            }
            IntentionForm.fill(editor,"工作内容|工作描述|职责业绩|项目描述|项目信息",e.description());
            IntentionForm.fill(editor,"所属行业",e.industry());
            IntentionForm.fill(editor,"工作业绩|项目业绩",e.achievement());
        }
        IntentionForm.fill(editor,"入职时间|开始时间|入学时间",e.start());
        if(e.end().equals("至今"))editor.getByLabel("至今").check(new Locator.CheckOptions().setTimeout(2500));
        else IntentionForm.fill(editor,"离职时间|结束时间|毕业时间",e.end());
        addedState=insertState();
    }

    private String insertState(){
        if(adding==null||!adding.isVisible()||!resumeKey().equals(draftScope))throw stale();
        return String.valueOf(adding.evaluate(FORM_STATE,List.of()));
    }
    @Override public List<String> missing(Entry expected) {
        if(adding!=null)return expected.equals(pending.after())&&insertState().equals(addedState)
            &&adding.locator(":invalid,[aria-invalid=true]").count()==0?List.of():List.of("请核对新增表单必填项");
        Locator form = form();
        ensureUnchanged(form);
        if (correctsInternship() && !form.locator(ZHILIAN_INTERNSHIP).isChecked()) return List.of("本经历是实习经历");
        return description(form).inputValue().equals(expected.description()) ? List.of() : List.of(liepin ? "描述或职责业绩" : "描述");
    }

    @Override public boolean hasOpenForm() { return !portal.closed() && (adding!=null&&adding.isVisible()||visibleEditors().count()>0); }

    @Override public String formState() {
        if(adding!=null)return insertState();
        Locator form = form();
        ensureUnchanged(form);
        return fields(form, true);
    }

    @Override public void save() {
        if(adding!=null){
            if(!missing(pending.after()).isEmpty())throw stale();
            IntentionForm.button(adding,"保存|完成").click(new Locator.ClickOptions().setTimeout(3000));
            adding.waitFor(new Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN).setTimeout(7000));
            adding=null;addedState=null;
            return;
        }
        Locator form = form();
        if (!missing(pending.after()).isEmpty()) throw stale();
        try {
            locatorButton(form, true).click(new Locator.ClickOptions().setTimeout(5000));
            Locator error = form.locator("[class*='form-item-explain-error']:visible, .form-error-tip:visible");
            try {
                page.waitForCondition(() -> !form.isVisible() || error.count() > 0 || !onResume(),
                        new Page.WaitForConditionOptions().setTimeout(9000));
            } catch (TimeoutError failure) {
                throw new Pause("save_uncertain", name + "表单未关闭，请查看网站是否保存。");
            }
            requireResume();
            if (form.isVisible()) {
                throw new Pause("save_failed", name + "表单还有校验提示，请在网站查看。");
            }
        } finally {
            releaseForm();
        }
    }

    @Override public boolean verifyHiddenFields(Existing saved, Entry expected) {
        return verifyHiddenFields(saved, expected, pending == null ? null : pending.before());
    }

    @Override public boolean verifyHiddenFields(Existing saved, Entry expected, Existing before) {
        if(before==null)return (expected.industry().isBlank()||saved.entry().industry().equals(expected.industry()))
                &&(expected.educationType().isBlank()||expected.educationType().equals(saved.entry().educationType()));
        return before != null && saved.entry().industry().equals(before.entry().industry());
    }

    @Override public void show() { if (!portal.closed()) page.bringToFront(); }

    @Override public void close() {
        try {
            if (openedEditor != null && !portal.closed() && onResume() && resumeKey().equals(draftScope)
                    && visibleEditors().count() == 1) {
                Locator form = form();
                locatorButton(form, false).click(new Locator.ClickOptions().setTimeout(4000));
            }
        } finally {
            releaseForm();
            pending = null;
        }
    }

    private Locator cards(boolean project) {
        return liepin ? OnlineResumeListing.liepinCards(page, project) : OnlineResumeListing.zhilianCards(page, project);
    }

    private Locator visibleEditors() { return page.locator(liepin ? LIEPIN_EDITORS : ZHILIAN_EDITORS); }

    private Locator form() {
        requireResume();
        if (!resumeKey().equals(draftScope) || visibleEditors().count() != 1) throw stale();
        boolean project = pending.before().entry().kind() == Kind.PROJECT;
        String selector = liepin ? project ? "[class*='projectExpEdit--']:visible" : "[class*='workExpEdit--']:visible"
                : project ? ".project-exp-edit-wrapper:visible" : ".job-exp-edit-wrapper:visible";
        Locator inner = page.locator(selector);
        if (inner.count() != 1) throw stale();
        Locator form = liepin ? inner.locator("..") : inner;
        if (openedEditor != null && !Boolean.TRUE.equals(form.evaluate("(el, original) => el === original", openedEditor))) {
            throw stale();
        }
        return form;
    }

    private Locator description(Locator form) {
        Locator box = form.locator(descriptionSelector());
        if (box.count() != 1 || !box.isVisible() || !box.isEditable()) {
            throw new Pause("unsupported_page", name + "描述输入框未能单独确认。");
        }
        return box;
    }

    private String descriptionSelector() {
        if (liepin) return pending.before().entry().kind() == Kind.PROJECT ? "textarea#desc" : "textarea#duty";
        return pending.before().entry().kind() == Kind.PROJECT ? "textarea[placeholder^='更完善的项目信息']"
                : "textarea[placeholder^='请输入工作内容']";
    }

    private boolean editorMatches(Locator form, Entry existing) {
        boolean project = existing.kind() == Kind.PROJECT;
        if (liepin) {
            String heading = project ? "编辑项目经历" : "编辑工作经历";
            return form.getByText(heading, new Locator.GetByTextOptions().setExact(true)).count() == 1
                    && input(form, project ? "input#name" : "input#compName").equals(existing.name())
                    && (project || input(form, "input#title").equals(existing.role()))
                    && monthMatches(form, "input#startDate", existing.start())
                    && monthMatches(form, "input#endDate", existing.end());
        }
        if (!input(form, project ? "input[placeholder='必填']" : "input[placeholder='请输入公司名称']").equals(existing.name())
                || !monthMatches(form, project ? "input[placeholder='选择开始时间']" : "input[placeholder='入职时间']", existing.start())) return false;
        if (!project) {
            Locator checkbox = form.locator(ZHILIAN_INTERNSHIP);
            if (checkbox.count() != 1 || checkbox.isChecked() != (existing.kind() == Kind.INTERNSHIP)) return false;
        }
        if (!existing.end().equals("至今")) {
            return monthMatches(form, project ? "input[placeholder='选择结束时间']" : "input[placeholder='离职时间']", existing.end());
        }
        Locator ongoing = form.getByRole(com.microsoft.playwright.options.AriaRole.CHECKBOX,
                new Locator.GetByRoleOptions().setName("至今").setExact(true));
        return ongoing.count() == 1 && ongoing.isChecked();
    }

    private static String input(Locator form, String selector) {
        Locator field = form.locator(selector);
        return field.count() == 1 ? field.inputValue() : "";
    }

    private static boolean monthMatches(Locator form, String selector, String expected) {
        return OnlineExperienceService.cleanMonth(input(form, selector)).equals(expected);
    }

    private Locator locatorButton(Locator form, boolean save) {
        String selector;
        if (liepin) selector = save ? "button[data-nick='resume-form-submit']" : "button[data-nick='resume-form-cancel']";
        else selector = save ? "button.job-exp-edit-btns-sure, button.project-exp-edit-btns-sure"
                : "button.job-exp-edit-btns-cancel, button.project-exp-edit-btns-cancel";
        return form.locator(selector);
    }

    private boolean correctsInternship() {
        return !liepin && pending.before().entry().kind() == Kind.WORK && pending.after().kind() == Kind.INTERNSHIP;
    }

    private String fields(Locator form, boolean all) {
        List<String> excluded = all ? List.of() : correctsInternship()
                ? List.of(descriptionSelector(), ZHILIAN_INTERNSHIP) : List.of(descriptionSelector());
        return String.valueOf(form.evaluate(FORM_STATE, excluded));
    }

    private void ensureUnchanged(Locator form) {
        if (!fields(form, false).equals(otherFields)) {
            throw new Pause("stale", name + "表单的其他字段已改变，请重新读取。");
        }
    }

    private void releaseForm() {
        if (openedEditor != null) openedEditor.dispose();
        openedEditor = null;
    }

    private Locator selectedResume() {
        return page.locator(liepin ? "a[href*='/resume/preview?'][href*='resId=']:visible" : ".resume-tabs-item-active");
    }

    private String resumeKey() {
        Locator selected = selectedResume();
        if (selected.count() != 1) throw new Pause("choose_resume", "请打开" + name + "要核对的在线简历。");
        if (liepin) {
            URI preview = URI.create(selected.getAttribute("href"));
            String query = preview.getRawQuery();
            if (query == null || !LIEPIN_PREVIEW_ID.matcher(query).find() || !CHINESE_RESUME.matcher(query).find()) {
                throw new Pause("choose_resume", "请在猎聘选择中文简历。");
            }
            return query;
        }
        return String.valueOf(selected.evaluate("""
                el => JSON.stringify([[...el.parentElement.children].indexOf(el), el.getAttribute('title'), el.textContent.trim()])
                """));
    }

    private void requireResume() {
        if (portal.closed()) throw new Pause("browser_closed", name + "浏览器标签页已关闭。");
        var state = portal.inspect();
        if (!onResume()) {
            if (!state.status().equals("editor_unverified")) throw new Pause(state.status(), state.message());
            throw new Pause("needs_navigation", "请打开" + name + "个人简历编辑页。");
        }
    }

    private boolean onResume() {
        if (portal.closed()) return false;
        var state = portal.inspect();
        if (!state.status().equals("editor_unverified")) return false;
        URI url = URI.create(page.url());
        return liepin ? "c.liepin.com".equals(url.getHost()) && "/resume/edit".equals(url.getPath())
                : "i.zhaopin.com".equals(url.getHost()) && "/resume".equals(url.getPath());
    }

    private Pause stale() { return new Pause("stale", name + "当前简历或条目已变化，请重新读取。"); }

}
