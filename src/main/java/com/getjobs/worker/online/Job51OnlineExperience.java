package com.getjobs.worker.online;

import com.getjobs.application.service.OnlineExperienceService.Change;
import com.getjobs.application.service.OnlineExperienceService.Entry;
import com.getjobs.application.service.OnlineExperienceService.Kind;
import com.getjobs.application.service.OnlineExperienceService.Pause;
import com.getjobs.application.service.OnlineExperienceService.Site;
import com.getjobs.application.service.OnlineExperienceService.Snapshot;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.TimeoutError;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.WaitForSelectorState;
import com.microsoft.playwright.options.WaitUntilState;
import java.net.URI;
import java.util.List;

import static com.getjobs.worker.online.OnlineResumeListing.JOB51_PROJECT_CARD;
import static com.getjobs.worker.online.OnlineResumeListing.JOB51_PROJECTS;
import static com.getjobs.worker.online.OnlineResumeListing.JOB51_SELECTED;
import static com.getjobs.worker.online.OnlineResumeListing.JOB51_WORK;
import static com.getjobs.worker.online.OnlineResumeListing.JOB51_WORK_CARD;

/** Applies description-only updates through the selected 51job résumé's visible edit form. */
public final class Job51OnlineExperience implements Site {
    private static final String EDITORS = ".editWorkExperience:visible, .project_edit:visible";
    private static final String FORM_FIELDS = """
            (form, includeDescription) => JSON.stringify([...form.querySelectorAll('input, select, textarea, [contenteditable=true]')]
                .filter(el => includeDescription || !el.matches('.textArea-input textarea'))
                .map(el => [el.tagName, el.type, el.name, el.value, el.checked, el.disabled,
                    el.selectedIndex, el.isContentEditable ? el.textContent : null]))
            """;
    private final OnlineResumePortal portal;
    private final Page page;
    private String resumeKey;
    private String otherFields;
    private String editorSelector;
    private String expectedDescription;
    private String recentResumeKey;

    public Job51OnlineExperience(OnlineResumePortal portal) {
        this.portal = portal;
        this.page = portal.page();
    }

    @Override public Snapshot read(boolean refresh) {
        if (portal.closed()) throw new Pause("browser_closed", "51job 浏览器标签页已关闭，请重新打开。");
        if (!"resume_open".equals(portal.inspect().status())) portal.open();
        requireResume();
        if (page.locator(EDITORS).count() != 0) {
            throw new Pause("draft_open", "请先处理浏览器里已经打开的 51job 编辑表单，再重新读取。");
        }
        Locator selected = page.locator(JOB51_SELECTED);
        String keyBeforeReload = refresh && selected.count() == 1 ? OnlineResumeListing.job51ResumeKey(selected) : null;
        if (refresh) page.reload(new Page.ReloadOptions().setTimeout(12000).setWaitUntil(WaitUntilState.DOMCONTENTLOADED));
        try {
            page.waitForCondition(() -> !"resume_open".equals(portal.inspect().status())
                            || appRequired() || page.locator(JOB51_SELECTED).count() == 1
                            && page.locator(JOB51_WORK).count() == 1 && page.locator(JOB51_PROJECTS).count() == 1,
                    new Page.WaitForConditionOptions().setTimeout(9000));
        } catch (TimeoutError timeout) {
            // The listing reader reports the specific missing section or résumé selection.
        }
        requireResume();
        Snapshot snapshot = OnlineResumeListing.job51(page);
        if (keyBeforeReload != null && !keyBeforeReload.equals(snapshot.account())) {
            throw new Pause("choose_resume", "51job 重新读取后切换了当前简历。请在网站确认要使用的简历。");
        }
        recentResumeKey = snapshot.account();
        return snapshot;
    }

    @Override public void edit(Change change) {
        String expectedResume = recentResumeKey;
        Snapshot current = read(false);
        int index = current.entries().indexOf(change.before());
        if (index < 0 || !current.account().equals(expectedResume)) throw stale();
        boolean project = change.before().entry().kind() == Kind.PROJECT;
        Locator work = page.locator(JOB51_WORK).locator(JOB51_WORK_CARD);
        Locator cards = project ? page.locator(JOB51_PROJECTS).locator(JOB51_PROJECT_CARD) : work;
        Locator card = cards.nth(project ? index - work.count() : index);
        if (!OnlineResumeListing.job51Entry(card, project).equals(change.before().entry())) throw stale();
        resumeKey = current.account();
        card.hover(new Locator.HoverOptions().setTimeout(5000));
        Locator edit = card.locator(project ? ".projectContinerOperate .projectOperate" : ".workExperience_clickType .workExperience_edit")
                .getByText("编辑", new Locator.GetByTextOptions().setExact(true));
        edit.click(new Locator.ClickOptions().setTimeout(5000));
        try {
            page.waitForCondition(() -> page.locator(EDITORS).count() != 0
                            || !"resume_open".equals(portal.inspect().status()) || appRequired(),
                    new Page.WaitForConditionOptions().setTimeout(6500));
        } catch (TimeoutError timeout) {
            throw new Pause("unsupported_page", "51job 未打开可识别的编辑表单，请在网站查看此条经历。");
        }
        requireResume();
        editorSelector = project ? ".project_edit:visible" : ".editWorkExperience:visible";
        Locator form = editor();
        String header = project ? ".project_editheader" : ".careerObjective_editheader";
        if (form.locator(header).count() != 1 || !form.locator(header).innerText().strip().startsWith("编辑")) throw stale();
        Locator description = description(form);
        if (!description.inputValue().equals(change.before().entry().description())) {
            throw new Pause("stale", "51job 编辑表单中的描述与预览不一致，请重新读取。");
        }
        otherFields = fieldState(form, false);
        expectedDescription = change.after().description();
        description.fill(expectedDescription, new Locator.FillOptions().setTimeout(5000));
    }

    @Override public List<String> missing(Entry expected) {
        Locator form = editor();
        ensureOtherFields(form);
        return description(form).inputValue().equals(expected.description()) ? List.of() : List.of("描述");
    }

    @Override public boolean hasOpenForm() { return !portal.closed() && page.locator(EDITORS).count() > 0; }

    @Override public String formState() {
        Locator form = editor();
        ensureOtherFields(form);
        return fieldState(form, true);
    }

    @Override public void save() {
        Locator form = editor();
        ensureOtherFields(form);
        if (!description(form).inputValue().equals(expectedDescription)) throw stale();
        Locator save = button(form, "保存");
        if (save.count() == 0) save = button(form, "完成");
        save.click(new Locator.ClickOptions().setTimeout(5000));
        try {
            page.waitForCondition(() -> !form.isVisible() || form.locator(".el-form-item__error:visible").count() > 0
                            || !"resume_open".equals(portal.inspect().status()) || appRequired(),
                    new Page.WaitForConditionOptions().setTimeout(9000));
        } catch (TimeoutError timeout) {
            throw new Pause("save_uncertain", "51job 表单仍然打开。");
        }
        requireResume();
        if (form.isVisible()) {
            throw new Pause("save_failed", "51job 表单仍有校验提示。请在网站处理或取消当前表单后重新读取。");
        }
        editorSelector = null;
    }

    @Override public void show() { if (!portal.closed()) page.bringToFront(); }

    @Override public void close() {
        // This is a dedicated tab. Close it only if this adapter opened the draft.
        if (!portal.closed() && editorSelector != null && page.locator(editorSelector).count() == 1
                && "resume_open".equals(portal.inspect().status())) page.close();
        editorSelector = null;
    }

    private Locator editor() {
        requireResume();
        if (editorSelector == null || !resumeKey.equals(OnlineResumeListing.job51ResumeKey(OnlineResumeListing.job51Selected(page)))) {
            throw stale();
        }
        Locator form = page.locator(editorSelector);
        if (form.count() != 1 || page.locator(EDITORS).count() != 1) throw stale();
        return form;
    }

    private Locator description(Locator form) {
        Locator textbox = form.locator(".textArea-input textarea:visible");
        if (textbox.count() != 1 || !textbox.isEditable()) {
            throw new Pause("unsupported_page", "51job 描述输入框无法单独确认，请在网站查看。");
        }
        return textbox;
    }

    private static Locator button(Locator form, String label) {
        return form.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName(label).setExact(true));
    }

    private void ensureOtherFields(Locator form) {
        if (!otherFields.equals(fieldState(form, false))) {
            throw new Pause("stale", "51job 表单的其他字段发生变化，请重新读取。");
        }
    }

    private static String fieldState(Locator form, boolean includeDescription) {
        return String.valueOf(form.evaluate(FORM_FIELDS, includeDescription));
    }

    private void requireResume() {
        if (portal.closed()) throw new Pause("browser_closed", "51job 浏览器标签页已关闭。");
        var state = portal.inspect();
        if (!"resume_open".equals(state.status())) throw new Pause(state.status(), state.message());
        URI address = URI.create(page.url());
        if (!"www.51job.com".equals(address.getHost()) || !"/resume/center".equals(address.getPath())) {
            throw new Pause("unsupported_page", "请在 51job 简历中心选择正确的在线简历。");
        }
        if (appRequired()) throw new Pause("website_app_required", "51job 要求在 App 中继续。请先在网站或 App 处理。");
    }

    private boolean appRequired() {
        if (page.locator(".goAppTrans-dialog:visible").count() != 0) return true;
        return page.locator(".el-dialog__wrapper:visible, [role=dialog]:visible")
                .filter(new Locator.FilterOptions().setHasText(java.util.regex.Pattern.compile("扫码.{0,20}App|前往.{0,20}App|下载.{0,20}App",
                        java.util.regex.Pattern.CASE_INSENSITIVE))).count() > 0;
    }

    private static Pause stale() { return new Pause("stale", "51job 当前简历或条目已变化，请重新读取。"); }
}
