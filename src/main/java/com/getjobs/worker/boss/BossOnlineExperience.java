package com.getjobs.worker.boss;

import com.getjobs.application.service.OnlineExperienceService.*;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.WaitUntilState;
import com.microsoft.playwright.options.WaitForSelectorState;
import java.net.URI;
import java.util.*;
import java.util.regex.Pattern;

/** Uses the visible personal résumé page. This tab has no delivery actions. */
public final class BossOnlineExperience implements Site {
    public static final String URL = "https://www.zhipin.com/web/geek/resume";
    private static final String SECTIONS = ".item-primary";
    private static final String WORK_ROWS = "li[data-scroll][ka^='user-resume-edit-workexp']";
    private static final String PROJECT_ROWS = "li[data-scroll][ka^='user-resume-edit-project']";
    private static final String EDUCATION_ROWS = "li[data-scroll][ka^='user-resume-edit-eduexp']";
    private static final Pattern EDUCATION_TITLE = Pattern.compile("^\\s*教育经历\\s*(添加)?\\s*$");
    private static final Pattern PERIOD = Pattern.compile("(\\d{4}[.年/-]\\d{1,2}月?)\\s*[-–—~～至]\\s*(\\d{4}[.年/-]\\d{1,2}月?|至今)");
    private static final Pattern WORK_TITLE = Pattern.compile("^\\s*(工作/实习经历|工作经历)\\s*(添加)?\\s*$");
    private static final Pattern PROJECT_TITLE = Pattern.compile("^\\s*项目经历\\s*(添加)?\\s*$");
    private static final Pattern CHALLENGE = Pattern.compile("安全验证|请完成验证|请进行安全验证|访问受限|访问异常|人机验证|完成下方验证");
    private static final Pattern LOGIN = Pattern.compile("扫码登录|登录/注册|当前登录状态已失效");
    private static final Pattern NETWORK_ERROR = Pattern.compile("net::ERR_[A-Z_]+");
    private static final double TIMEOUT = 4500;

    private final Page page;
    private Entry editing;
    private Map<String, String> unrelatedBefore;
    private String priorIndustry;
    private String priorEducation;
    private String priorEducationCode;

    public BossOnlineExperience(Page page) { this.page = page; }
    public void checkIntention(com.getjobs.worker.service.JobSearchCriteria criteria){new BossJobIntention(page).check(criteria);}
    public void syncIntention(com.getjobs.worker.service.JobSearchCriteria criteria){new BossJobIntention(page).apply(criteria);}

    @Override public Snapshot read(boolean refresh) {
        requirePage();
        page.bringToFront();
        if (refresh) {
            try {
                if (page.url().startsWith(URL)) page.reload(new Page.ReloadOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(15000));
                else {
                    // Keep verification in the visible tab until the user completes it.
                    if (isResumeDomain(page.url()) && canRetryLoginPage()) guard();
                    navigate();
                }
            } catch (PlaywrightException error) {
                requirePage();
                if (!isResumeDomain(page.url())) {
                    var networkError = NETWORK_ERROR.matcher(String.valueOf(error.getMessage()));
                    String code = networkError.find() ? "（" + networkError.group() + "）" : "";
                    throw pause("unavailable", "BOSS 简历入口暂未能打开" + code + "。请检查浏览器和网络后重试。");
                }
            }
        }
        guard();
        try {
            page.locator(SECTIONS + " h3.title").filter(new Locator.FilterOptions().setHasText(WORK_TITLE))
                    .first().waitFor(new Locator.WaitForOptions().setTimeout(10000));
        } catch (PlaywrightException error) {
            guard();
            throw pause("unsupported_page", "当前网页没有显示可读取的工作与项目栏目。请确认已进入自己的在线简历。");
        }
        guard();
        Locator work = section(Kind.WORK);
        Locator projects = section(Kind.PROJECT);
        List<Existing> entries = new ArrayList<>();
        for (Locator row : work.locator(WORK_ROWS).all()) entries.add(readRow(row, Kind.WORK));
        for (Locator row : projects.locator(PROJECT_ROWS).all()) entries.add(readRow(row, Kind.PROJECT));
        Locator educationHeading = page.locator("h3.title").filter(new Locator.FilterOptions().setHasText(EDUCATION_TITLE));
        if (educationHeading.count() == 1) for (Locator row : section(Kind.EDUCATION).locator(EDUCATION_ROWS).all()) entries.add(readEducation(row));
        if (entries.stream().map(Existing::id).distinct().count() != entries.size()) {
            throw pause("unsupported_page", "无法区分网站已有条目，填写已暂停。");
        }
        Locator user = page.locator(".nav-figure .label-text:visible");
        Locator personalName = page.locator("[ka='user-resume-edit-base'], .item-base .name:visible").first();
        // Only used in memory to detect account changes between preview and write.
        String account = firstText(user) + "|" + firstText(personalName);
        return new Snapshot(account, List.copyOf(entries));
    }

    private void navigate() {
        page.navigate(URL, new Page.NavigateOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(15000));
    }

    private boolean canRetryLoginPage() {
        String url = page.url().toLowerCase(Locale.ROOT);
        return url.contains("captcha") || url.contains("security-check") || url.contains("verify");
    }

    private Locator section(Kind kind) {
        Pattern title = kind == Kind.EDUCATION ? EDUCATION_TITLE : kind == Kind.PROJECT ? PROJECT_TITLE : WORK_TITLE;
        Locator headings = page.locator("h3.title").filter(new Locator.FilterOptions().setHasText(title));
        Locator found = page.locator(SECTIONS + ":visible").filter(new Locator.FilterOptions().setHas(headings));
        if (found.count() != 1) throw pause("unsupported_page", "无法唯一定位对应的简历栏目。");
        return found;
    }

    private Existing readRow(Locator row, Kind sectionKind) {
        boolean project = sectionKind == Kind.PROJECT;
        Kind kind = project ? Kind.PROJECT :
                row.locator(".internship-experence-tag").count() > 0 ? Kind.INTERNSHIP : Kind.WORK;
        String id = row.getAttribute("data-scroll");
        String name = firstText(row.locator(".text-block-main .name"));
        String role = firstText(row.locator(project ? ".role-name" : ".position-name"));
        String date = firstText(row.locator(".period"));
        var match = PERIOD.matcher(date);
        String start = match.matches() ? match.group(1) : date;
        String end = match.matches() ? match.group(2) : "";
        if (id == null || id.isBlank() || name.isBlank()) {
            throw pause("unsupported_page", "有网站条目无法完整识别，填写已暂停。");
        }
        return new Existing((project ? "project:" : "work:") + id,
                new Entry(kind, name, role, start, end, textPart(row, "内容："), textPart(row, "业绩："), "", false));
    }

    private String textPart(Locator row, String label) {
        Locator type = page.getByText(label, new Page.GetByTextOptions().setExact(true));
        return firstText(row.locator(".info-text").filter(new Locator.FilterOptions().setHas(type)).locator(".text-desc"));
    }

    private Existing readEducation(Locator row) {
        String name = firstText(row.locator(".school-name"));
        String dates = firstText(row.locator(".school-period"));
        var range = Pattern.compile("(\\d{4})\\s*[-–—~～至]\\s*(\\d{4}|至今)").matcher(dates);
        Locator attributes = row.locator(".school-attr-list > li");
        String degree = attributes.count() > 1 ? attributes.nth(1).innerText().strip().replaceAll("[（(].*?[）)]", "") : "";
        if (name.isBlank() || !range.matches()) throw pause("unsupported_page", "教育经历的学校或年份未能完整读取。");
        return new Existing("education:" + row.getAttribute("data-scroll"), new Entry(Kind.EDUCATION, name, "", range.group(1), range.group(2),
                textPart(row, "经历："), "", "", false, degree, attributes.count() > 0 ? attributes.first().innerText().strip() : "", ""));
    }

    @Override public String unsupported(Change change) {
        if (change.before() == null || change.before().entry().kind() == change.after().kind()
                || !Set.of(Kind.WORK, Kind.INTERNSHIP).contains(change.after().kind())) return null;
        Entry previous = editing;
        editing = change.after();
        try {
            openForm(change.before());
            return internship().count() == 1 ? null : "BOSS 当前条目没有提供工作/实习类型切换，已保留原条目；其余经历继续填写。";
        } finally {
            if (form().count() == 1) clickUnique(form().locator("button[ka='resume_form_work_cancel']"), "请关闭类型核验表单。");
            editing = previous;
        }
    }
    @Override public Change nativeChange(Change change){
        if(change.action()!=Action.UPDATE||change.before()==null||change.before().entry().kind()!=Kind.WORK
                ||change.after().kind()!=Kind.INTERNSHIP||!change.after().role().contains("实习"))return change;
        Entry previous=editing;editing=change.after();
        try{
            openForm(change.before());
            if(internship().count()==1)return change;
            Entry e=change.after();
            Entry nativeEntry=new Entry(Kind.WORK,e.name(),e.role(),e.start(),e.end(),e.description(),e.achievement(),e.industry(),e.simulated(),e.degree(),e.major(),e.educationType());
            return new Change(change.index(),nativeEntry.equals(change.before().entry())?Action.UNCHANGED:Action.UPDATE,change.before(),nativeEntry,
                    "实习保留在网站共用工作栏目，职称明确标注实习；此既有记录的类型标记未提供编辑入口。",change.source());
        }finally{
            if(form().count()==1)clickUnique(form().locator("button[ka='resume_form_work_cancel']"),"请关闭类型核验表单。");editing=previous;
        }
    }

    @Override public void edit(Change change) {
        guard();
        if (page.locator(".item-form:visible").count() != 0) {
            throw pause("stale", "网站里已有待编辑的表单，请重新读取简历后再试。");
        }
        editing = change.after();
        boolean project = editing.kind() == Kind.PROJECT;
        openForm(change.before());
        if (editing.kind() == Kind.EDUCATION) {
            priorEducation = educationSelection(); priorEducationCode = educationCode(); unrelatedBefore = unrelated();
            fill(field("学校名称", "input"), editing.name());
            fill(field("专业", "input"), editing.major());
            setEducationSelection(editing);
            setEducationYear(0, editing.start()); setEducationYear(1, editing.end());
            fill(field("在校经历（选填）", "textarea"), editing.description());
            return;
        }
        priorIndustry = project || change.before() == null ? null : controlValue(field("所属行业", "input"));
        unrelatedBefore = unrelated();
        fill(field(project ? "项目名称" : "公司名称", "input"), editing.name());
        if (project) fill(field("项目角色", "input"), editing.role());
        fill(field(project ? "项目描述" : "工作内容", "textarea, [contenteditable='true']"), editing.description());
        if (!editing.achievement().isEmpty()) {
            fill(field(project ? "项目业绩（选填）" : "工作业绩（选填）", "textarea, [contenteditable='true']"), editing.achievement());
        }
        setDate(0, editing.start());
        setDate(1, editing.end());
        if (!project) {
            Locator check = internship();
            if (check.count() == 1 && check.isChecked() != (editing.kind() == Kind.INTERNSHIP)) {
                try { check.setChecked(editing.kind() == Kind.INTERNSHIP, new Locator.SetCheckedOptions().setTimeout(900)); }
                catch (PlaywrightException ignored) { /* Recheck reports the field for manual input. */ }
            }
        }
    }

    private void openForm(Existing existing) {
        boolean project = editing.kind() == Kind.PROJECT;
        boolean education = editing.kind() == Kind.EDUCATION;
        Locator section = section(editing.kind());
        if (existing == null) {
            Locator add = section.locator(education ? "[ka='user-resume-add-eduexp']" : project ? "[ka='user-resume-add-project']" : "[ka='user-resume-add-workexp']");
            clickUnique(add, "网站当前未提供此栏目的添加入口。");
        } else {
            String id = existing.id().split(":", 2)[1];
            List<Locator> matches = section.locator(education ? EDUCATION_ROWS : project ? PROJECT_ROWS : WORK_ROWS).all().stream()
                    .filter(row -> id.equals(row.getAttribute("data-scroll"))).toList();
            if (matches.size() != 1) throw pause("stale", "无法唯一定位要编辑的网站条目。");
            if (education) {
                matches.getFirst().hover(new Locator.HoverOptions().setTimeout(TIMEOUT));
                matches.getFirst().locator("a.link-edit").waitFor(new Locator.WaitForOptions().setTimeout(TIMEOUT));
            }
            clickUnique(matches.getFirst().locator(education ? "a.link-edit" : ".text-block-main .name"), "网站当前未提供此条目的编辑入口。");
        }
        try {
            submit().waitFor(new Locator.WaitForOptions().setTimeout(TIMEOUT));
        } catch (PlaywrightException error) {
            guard();
            throw pause("unsupported_page", "网站未打开预期的经历编辑表单。");
        }
    }

    @Override public List<String> missing(Entry expected) {
        guardForm();
        if (expected.kind() == Kind.EDUCATION) {
            List<String> fields = new ArrayList<>();
            check(fields, "学校名称", "input", expected.name()); check(fields, "专业", "input", expected.major());
            check(fields, "在校经历（选填）", "textarea", expected.description());
            if (!educationSelection().split("\\s*/\\s*")[0].equals(expected.degree())) fields.add("学历");
            if (!expected.educationType().isEmpty() && !educationSelection().endsWith(expected.educationType())) fields.add("就读形式");
            if (!educationYear(0).equals(expected.start())) fields.add("入学年份");
            if (!educationYear(1).equals(expected.end())) fields.add("毕业年份");
            if (!unrelatedBefore.equals(unrelated())) fields.add("表单中其他字段（请恢复网站原值）");
            return List.copyOf(fields);
        }
        boolean project = expected.kind() == Kind.PROJECT;
        List<String> fields = new ArrayList<>();
        check(fields, project ? "项目名称" : "公司名称", "input", expected.name());
        check(fields, project ? "项目角色" : "职位名称", "input", expected.role());
        check(fields, project ? "项目描述" : "工作内容", "textarea, [contenteditable='true']", expected.description());
        check(fields, project ? "项目业绩（选填）" : "工作业绩（选填）", "textarea, [contenteditable='true']", expected.achievement());
        if (!date(0).equals(expected.start())) fields.add("开始年月");
        if (!date(1).equals(expected.end())) fields.add("结束年月");
        if (!project) {
            Locator check = internship();
            boolean internship = check.count() == 1 && check.isChecked();
            if (internship != (expected.kind() == Kind.INTERNSHIP)) fields.add("实习标记");
            String industry = controlValue(field("所属行业", "input"));
            String expectedIndustry = expected.industry().isEmpty() ? priorIndustry : expected.industry();
            if (industry == null || industry.isBlank() || !industry.equals(expectedIndustry)) fields.add("所属行业");
        }
        if (!unrelatedBefore.equals(unrelated())) fields.add("表单中其他字段（请恢复网站原值）");
        return List.copyOf(fields);
    }

    @Override public String priorIndustry() { return priorIndustry; }
    @Override public String verificationState() { return editing != null && editing.kind() == Kind.EDUCATION
            ? "education:" + priorEducation + "|code=" + priorEducationCode : priorIndustry; }
    @Override public void restoreVerificationState(String state) {
        if (state != null && state.startsWith("education:")) {
            String value = state.substring(10); int marker = value.indexOf("|code=");
            priorEducation = marker < 0 ? value : value.substring(0, marker);
            priorEducationCode = marker < 0 ? "" : value.substring(marker + 6);
        }
        else priorIndustry = state;
    }

    @Override public boolean verifyHiddenFields(Existing saved, Entry expected) {
        if (expected.kind() == Kind.PROJECT) return true;
        if (expected.kind() == Kind.EDUCATION) {
            editing = expected; openForm(saved);
            try {
                String mode = expected.educationType();
                if (mode.isEmpty() && priorEducation != null && priorEducation.contains("/")) mode = priorEducation.substring(priorEducation.indexOf('/') + 1).strip();
                if (!mode.isEmpty()) return educationSelection().equals(expected.degree() + " / " + mode);
                // Some legacy records have a degree code but no study-mode value. Preserve that
                // observed code and degree instead of inventing a full-time/part-time choice.
                return priorEducationCode != null && !priorEducationCode.isEmpty()
                        && educationCode().equals(priorEducationCode) && educationSelection().equals(expected.degree());
            } finally { clickUnique(form().locator("button[ka='resume_form_education_cancel']"), "请关闭教育核验表单。"); }
        }
        String expectedIndustry = expected.industry().isEmpty() ? priorIndustry : expected.industry();
        editing = expected;
        openForm(saved);
        try {
            return Objects.equals(expectedIndustry, controlValue(field("所属行业", "input")));
        } finally {
            clickUnique(form().locator("button[ka='resume_form_work_cancel']"), "请手动关闭只读核验表单。");
        }
    }

    @Override public boolean hasOpenForm() { return !page.isClosed() && page.locator(".item-form:visible").count() > 0; }

    @Override public String formState() {
        guardForm();
        return String.valueOf(form().evaluate("""
                form => [...form.querySelectorAll('input, textarea, select, [contenteditable=true]')]
                  .filter(el => el.getClientRects().length)
                  .map(el => [el.tagName, el.type, el.value ?? el.innerText, el.checked, el.getAttribute('aria-checked')])
                """)) + "|" + (editing.kind() == Kind.EDUCATION ? educationYear(0) + "|" + educationYear(1) + "|" + educationSelection() : date(0) + "|" + date(1));
    }

    @Override public void save() {
        guardForm();
        submit().click(new Locator.ClickOptions().setTimeout(TIMEOUT));
        try {
            submit().waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN).setTimeout(12000));
        } catch (PlaywrightException error) {
            guard();
            Locator errorText = form().locator(".form-error, .ui-form-item-error-tip, .error-message, .form-item-error-tip");
            if (errorText.count() > 0 && errorText.first().isVisible()) {
                throw pause("save_failed", "BOSS 表单显示校验错误。请检查网页后重新预览。");
            }
            throw pause("save_uncertain", "BOSS 未给出明确的保存结果。");
        }
        guard();
    }

    @Override public void show() {
        if (!page.isClosed()) page.bringToFront();
    }

    @Override public void close() {
        if (!page.isClosed()) page.close();
    }

    private String educationSelection() {
        Locator degree = field("学历", "input").locator("xpath=ancestor::*[contains(concat(' ',normalize-space(@class),' '),' ui-cascader ')][1]");
        String label = degree.locator(".ui-cascader-label").textContent().strip();
        if (!label.isEmpty()) return label;
        Locator selected = degree.locator(".ui-cascader-menu").first()
                .locator(":scope > .ui-dropdown-list > .ui-select-item-temp, :scope > .ui-dropdown-list > .ui-select-item-selected");
        return !educationCode().isEmpty() && selected.count() == 1 ? selected.textContent().strip() : "";
    }

    private String educationCode() {
        Locator code = form().locator(".ui-cascader-selection > input[type=hidden]");
        return code.count() == 1 ? code.inputValue() : "";
    }

    private void setEducationSelection(Entry entry) {
        String current = educationSelection();
        String mode = entry.educationType();
        if (mode.isEmpty() && current.contains("/")) mode = current.substring(current.indexOf('/') + 1).strip();
        String wanted = entry.degree() + " / " + mode;
        if (current.equals(wanted)) return;
        if (mode.isEmpty()) return; // Collected as a missing field before a new education is approved.
        Locator input = field("学历", "input");
        input.click(new Locator.ClickOptions().setTimeout(TIMEOUT));
        Locator options = form().locator(".ui-cascader .ui-select-item:visible");
        clickExactOption(options, entry.degree(), "请选择实际学历。");
        clickExactOption(options, mode, "请选择实际就读形式。");
    }

    private String educationYear(int index) {
        return form().locator(".scope-selecter .scope-select input[type=hidden]").nth(index).inputValue();
    }

    private void setEducationYear(int index, String value) {
        if (educationYear(index).equals(value)) return;
        Locator select = form().locator(".scope-selecter .scope-select").nth(index);
        select.locator(".ui-select-selection").click(new Locator.ClickOptions().setTimeout(TIMEOUT));
        clickExactOption(select.locator(".ui-select-item:visible"), value, "请选择实际在校年份。");
    }

    private void clickExactOption(Locator options, String value, String message) {
        Locator selected = options.and(page.getByText(value, new Page.GetByTextOptions().setExact(true)));
        selected.waitFor(new Locator.WaitForOptions().setTimeout(TIMEOUT));
        clickUnique(selected, message);
    }

    private Locator form() {
        return page.locator(".item-form:visible").filter(new Locator.FilterOptions().setHas(submit()));
    }

    private Locator submit() {
        String key = editing.kind() == Kind.EDUCATION ? "resume_form_education_ok" : editing.kind() == Kind.PROJECT ? "resume_form_project_ok" : "resume_form_work_ok";
        return page.locator("button[type=submit][ka='" + key + "']:visible");
    }

    private Locator field(String name, String selector) {
        Locator label = form().locator(".label-name").and(page.getByText(name, new Page.GetByTextOptions().setExact(true)));
        // The UI library owns the form-item wrapper. Select the nearest wrapper that contains the control.
        String filter = Arrays.stream(selector.split(", ")).map(css ->
                switch (css) {
                    case "input" -> ".//input";
                    case "textarea" -> ".//textarea";
                    default -> ".//*[@contenteditable='true']";
                }).reduce((a, b) -> a + " or " + b).orElseThrow();
        return label.locator("xpath=ancestor::*[" + filter + "][1]").locator(selector).filter(new Locator.FilterOptions().setVisible(true));
    }

    private Locator internship() {
        return form().getByText("本段经历是实习经历", new Locator.GetByTextOptions().setExact(true))
                .locator("xpath=ancestor-or-self::*[.//input[@type='checkbox']][1]").locator("input[type='checkbox']");
    }

    private void setDate(int index, String value) {
        if (date(index).equals(value)) return;
        Locator controls = form().locator(".date-scope input:visible");
        if (controls.count() != 2) return;
        try {
            controls.nth(index).click(new Locator.ClickOptions().setTimeout(900));
            Locator yearPanel = page.locator(".datepicker-year:visible");
            Locator monthPanel = page.locator(".datepicker-month:visible");
            if (value.equals("至今")) {
                page.locator(".datepicker-pannel:visible .totoday").click(new Locator.ClickOptions().setTimeout(900));
                return;
            }
            if (monthPanel.count() == 1) monthPanel.locator(".month-year-btn").click(new Locator.ClickOptions().setTimeout(900));
            String year = value.substring(0, 4);
            int desiredYear = Integer.parseInt(year);
            for (int decade = 0; decade < 15; decade++) {
                var years = yearPanel.locator(".cell.year").allTextContents().stream().map(String::strip)
                        .filter(text -> text.matches("\\d{4}")).mapToInt(Integer::parseInt).toArray();
                if (years.length == 0) return;
                Locator cell = yearPanel.locator(".cell.year:not(.disabled)").filter(new Locator.FilterOptions()
                        .setHasText(Pattern.compile("^\\s*" + year + "\\s*$")));
                if (cell.count() == 1) {
                    cell.click(new Locator.ClickOptions().setTimeout(900));
                    Locator months = monthPanel.locator(".cell.month");
                    if (months.count() == 12) {
                        Locator month = months.nth(Integer.parseInt(value.substring(5)) - 1);
                        if (!String.valueOf(month.getAttribute("class")).contains("disabled")) month.click(new Locator.ClickOptions().setTimeout(900));
                    }
                    return;
                }
                if (desiredYear >= years[0] && desiredYear <= years[years.length - 1]) return;
                Locator navigation = yearPanel.locator(desiredYear < years[0] ? ".prev:not(.disabled)" : ".next:not(.disabled)");
                navigation.click(new Locator.ClickOptions().setTimeout(900));
            }
        } catch (PlaywrightException ignored) {
            // The operator can select the exact date in the browser.
        } finally {
            if (page.locator(".datepicker-pannel:visible").count() > 0) {
                page.keyboard().press("Escape");
                form().locator("h3.title").first().click(new Locator.ClickOptions().setTimeout(900));
            }
        }
    }

    private String date(int index) {
        Locator controls = form().locator(".date-scope input:visible");
        if (controls.count() != 2) return "";
        if (index == 1 && form().locator(".date-scope .prefix-totoday:visible").allTextContents().stream().map(String::strip).anyMatch("至今"::equals)) return "至今";
        return com.getjobs.application.service.OnlineExperienceService.cleanMonth(controls.nth(index).inputValue());
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> unrelated() {
        return (Map<String, String>) form().evaluate("""
                form => Object.fromEntries(
                  [...form.querySelectorAll('input, textarea, select, [contenteditable=true]')]
                    .filter(el => el.getClientRects().length || el.type === 'checkbox')
                    .map(el => {
                      let container = el;
                      while (container !== form && !container.matches('label') && !container.querySelector('.label-name, label')) container = container.parentElement;
                      const heading = container.matches('label') ? container : container.querySelector('.label-name, label');
                      const label = (heading?.innerText ?? '').trim();
                      return { el, label };
                    })
                    .filter(({el,label}) => !el.closest('.date-scope')
                      && !el.closest('.scope-selecter')
                      && !/^(学历|学校名称|专业|在校经历（选填）|公司名称|所属行业|职位名称|工作内容|工作业绩（选填）|项目名称|项目角色|项目描述|项目业绩（选填）|本段经历是实习经历)$/.test(label)
                      && !(el.type === 'checkbox' && el.parentElement?.innerText.includes('本段经历是实习经历')))
                    .map(({el,label}, index) => [label + '#' + index, String(el.type === 'checkbox' ? el.checked : el.value ?? el.innerText)])
                )
                """);
    }

    private void guardForm() {
        guard();
        if (editing == null || submit().count() != 1 || form().count() != 1) {
            throw pause("stale", "待保存的表单已关闭或变化。请重新预览。");
        }
    }

    private void guard() {
        requirePage();
        URI address = URI.create(page.url());
        String path = Optional.ofNullable(address.getPath()).orElse("");
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.contains("security-check") || lower.contains("captcha") || lower.contains("verify")
                || (page.locator(SECTIONS).count() == 0 && page.getByText(CHALLENGE).first().isVisible())) {
            throw pause("verification_required", "BOSS 要求验证。请在已打开的浏览器中完成验证，再重试。");
        }
        if (isResumeDomain(page.url()) && (lower.startsWith("/web/user/") || lower.contains("login")
                || page.getByText(LOGIN).filter(new Locator.FilterOptions().setVisible(true)).count() > 0)) {
            throw pause("login_required", "请在已打开的浏览器中登录 BOSS，再重试读取。");
        }
        if (!"https".equals(address.getScheme()) || !"www.zhipin.com".equalsIgnoreCase(address.getHost()) || !"/web/geek/resume".equals(path)) {
            throw pause("unsupported_page", "浏览器未停留在 BOSS 在线简历。请返回简历页面后重试。");
        }
    }

    private void requirePage() {
        if (page.isClosed()) throw pause("browser_closed", "招聘网站浏览器已关闭。请重新读取。");
    }

    private static boolean isResumeDomain(String url) {
        String host = URI.create(url).getHost();
        return host != null && (host.equalsIgnoreCase("zhipin.com") || host.toLowerCase(Locale.ROOT).endsWith(".zhipin.com"));
    }

    private void check(List<String> missing, String name, String selector, String value) {
        String actual = controlValue(field(name, selector));
        if (!(actual == null ? value.isEmpty() : actual.equals(value))) missing.add(name);
    }

    private static String controlValue(Locator input) {
        if (input.count() != 1) return null;
        return (String) input.evaluate("el => el.value ?? el.innerText");
    }

    private static void fill(Locator input, String value) {
        if (input.count() == 1 && !value.equals(controlValue(input)) && input.isEditable()) {
            try { input.fill(value, new Locator.FillOptions().setTimeout(1800)); }
            catch (PlaywrightException ignored) { /* The subsequent form readback checks the field. */ }
        }
    }

    private static void clickUnique(Locator element, String message) {
        if (element.count() != 1 || !element.isVisible()) throw pause("unsupported_page", message);
        element.click(new Locator.ClickOptions().setTimeout(TIMEOUT));
    }

    private static String firstText(Locator locator) {
        return locator.count() == 0 ? "" : locator.first().textContent().replace("\r\n", "\n");
    }

    private static Pause pause(String status, String message) { return new Pause(status, message); }
}
