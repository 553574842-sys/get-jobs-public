package com.getjobs.worker.online;

import com.getjobs.application.service.OnlineExperienceService.Entry;
import com.getjobs.application.service.OnlineExperienceService.Existing;
import com.getjobs.application.service.OnlineExperienceService.Kind;
import com.getjobs.application.service.OnlineExperienceService.Pause;
import com.getjobs.application.service.OnlineExperienceService.Snapshot;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/** Reads the rendered cards of the résumé currently open in the portal tab. */
public final class OnlineResumeListing {
    private static final Pattern PERIOD = Pattern.compile(
            "(\\d{4}[./年-]\\d{1,2}月?)\\s*(?:[-–—~～]|至)\\s*(\\d{4}[./年-]\\d{1,2}月?|至今|今|present)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern WORK_HEADING = Pattern.compile("^\\s*(工作经历|工作/实习经历)\\s*$");
    private static final Pattern PROJECT_HEADING = Pattern.compile("^\\s*项目经历\\s*$");

    static final String JOB51_SELECTED = ".moduleRight-top .resumeOptions li.active:visible, .moduleRight-top [role=tab][aria-selected=true]:visible";
    static final String JOB51_WORK = ".workExperience_container:visible";
    static final String JOB51_PROJECTS = "#ProjectExperience .projectContiner:visible";
    static final String JOB51_WORK_CARD = ".workExperience_card:visible";
    static final String JOB51_PROJECT_CARD = ".projectContent:visible";

    private OnlineResumeListing() {}

    public static Snapshot job51(Page page) {
        Locator selected = job51Selected(page);
        Locator work = page.locator(JOB51_WORK);
        Locator projects = page.locator(JOB51_PROJECTS);
        requireSections(work, projects);
        // The website replaces the dates with editing actions while a card is hovered.
        if (page.locator(".workExperience_clickType:visible, .projectContinerOperate:visible").count() > 0) {
            page.mouse().move(0, 0);
            page.waitForCondition(()->page.locator(".workExperience_clickType:visible, .projectContinerOperate:visible").count()==0,
                    new Page.WaitForConditionOptions().setTimeout(2500));
        }
        List<Entry> rows = new ArrayList<>();
        for (Locator card : work.locator(JOB51_WORK_CARD).all()) rows.add(job51Entry(card, false));
        for (Locator card : projects.locator(JOB51_PROJECT_CARD).all()) rows.add(job51Entry(card, true));
        for (Locator card : page.locator("#EducationalExperience .educationalExperienceHover:visible").all()) rows.add(job51Education(card));
        return new Snapshot(job51ResumeKey(selected), identified(rows, true), selected.innerText().strip());
    }

    static Entry job51Entry(Locator card, boolean project) {
        if (!project) {
            String type = text(card, ".workType");
            return entry(type.equals("实习") ? Kind.INTERNSHIP : Kind.WORK,
                    text(card, ".workExperience_headerTitle"), text(card, ".workExperience_name"),
                    text(card, ".workExperience_time"), description(card, ".workExperience_jobInfo"));
        }
        String content = description(card, ".projectDesDetail");
        // The project's list template wraps the description with one space on each side.
        if (content.length() >= 2 && content.startsWith(" ") && content.endsWith(" ")) {
            content = content.substring(1, content.length() - 1);
        }
        return entry(Kind.PROJECT, text(card, ".projectNameDes"), "", text(card, ".projectTimes"), content);
    }

    static Entry job51Education(Locator card) {
        String name = text(card, ".educationalExperiencefont");
        var range = PERIOD.matcher(text(card, ".educationalExperiencefontCol"));
        Locator details = card.locator(".educationalExperiencefontS > span");
        if (name.isBlank() || !range.matches() || details.count() < 2) throw unreadable();
        return new Entry(Kind.EDUCATION, name, "", range.group(1), range.group(2), "", "", "", false,
                details.nth(1).textContent().strip(), details.first().textContent().strip(),
                details.count() > 2 ? details.nth(2).textContent().replaceFirst("^[·\\s]+", "").strip() : "");
    }

    static Locator job51Selected(Page page) {
        Locator selected = page.locator(JOB51_SELECTED);
        if (selected.count() != 1 || selected.innerText().isBlank()) {
            throw new Pause("choose_resume", "请登录 51job，并在简历中心打开要核对的一份在线简历。");
        }
        return selected;
    }

    static String job51ResumeKey(Locator selected) {
        return String.valueOf(selected.evaluate("""
                el => JSON.stringify([
                    [...el.parentElement.children].indexOf(el),
                    el.id, el.getAttribute('aria-controls'), el.innerText.trim()
                ])
                """));
    }

    public static Snapshot liepin(Page page) {
        List<Entry> rows = new ArrayList<>();
        for (Locator card : liepinCards(page, false).all()) rows.add(liepinEntry(card, false));
        for (Locator card : liepinCards(page, true).all()) rows.add(liepinEntry(card, true));
        education(page,rows,true);
        return new Snapshot("猎聘当前在线简历", identified(rows, true));
    }

    static Locator liepinCards(Page page, boolean project) {
        Locator work = liepinSection(page, WORK_HEADING);
        Locator projects = liepinSection(page, PROJECT_HEADING);
        requireSections(work, projects);
        return (project ? projects : work).locator("div[class*='listItemView--']:visible");
    }

    static Entry liepinEntry(Locator card, boolean project) {
        if (card.locator(project ? "[class*='projectExpHeaderContent--']" : "[class*='workExpHeaderContent--']").count() != 1) {
            throw unreadable();
        }
        String role = "";
        Locator roleLine = card.locator("[class*='itemContentTitle--']");
        if (roleLine.count() != 1) throw unreadable();
        String[] parts = ownText(roleLine).split(" · ", -1);
        if ((!project && parts.length == 1) || parts.length == 2) role = parts[parts.length - 1].strip();
        if (role.endsWith("...") || role.endsWith("…")) role = "";
        Kind kind = project ? Kind.PROJECT
                : card.locator("[class*='itemContentWorkType--']").count() == 1 ? Kind.INTERNSHIP : Kind.WORK;
        return entry(kind, text(card, "[class*='itemTitle--']"), role,
                text(card, "[class*='itemTitleTime--']"), description(card, "[class*='itemContentDuty--']"));
    }

    static List<Existing> zhilian(Page page) {
        Locator work = page.locator(".job-exp-pre-wrapper");
        Locator projects = page.locator(".project-exp-pre-wrapper");
        requireSections(work, projects);
        for (Locator section : List.of(work, projects)) {
            Locator expand = section.locator(".show-all:visible")
                    .filter(new Locator.FilterOptions().setHasText(Pattern.compile("^\\s*查看全部\\s*$")));
            if (expand.count() > 1) throw unreadable();
            if (expand.count() == 1) {
                expand.click(new Locator.ClickOptions().setTimeout(4000));
                section.locator(".show-all:visible").filter(new Locator.FilterOptions()
                        .setHasText(Pattern.compile("^\\s*收起\\s*$")))
                        .waitFor(new Locator.WaitForOptions().setTimeout(4000));
            }
        }
        List<Entry> rows = new ArrayList<>();
        for (Locator card : zhilianCards(page, false).all()) rows.add(zhilianEntry(card, false));
        for (Locator card : zhilianCards(page, true).all()) rows.add(zhilianEntry(card, true));
        education(page,rows,false);
        return identified(rows, true, true);
    }

    static Locator section(Page page,boolean liepin,Kind kind){
        if(liepin)return liepinSection(page,switch(kind){
            case EDUCATION->Pattern.compile("^\\s*教育(经历|背景)\\s*$");
            case PROJECT->PROJECT_HEADING;
            default->WORK_HEADING;
        });
        return page.locator(switch(kind){
            case EDUCATION->".education-exp-pre-wrapper:visible,.edu-exp-pre-wrapper:visible,.education-pre-wrapper:visible";
            case PROJECT->".project-exp-pre-wrapper:visible";
            default->".job-exp-pre-wrapper:visible";
        });
    }
    private static void education(Page page,List<Entry> entries,boolean liepin){
        var section=section(page,liepin,Kind.EDUCATION);
        if(section.count()==0)return;
        if(section.count()!=1)throw unreadable();
        var cards=section.locator(liepin?"div[class*='listItemView--']:visible":
                ".edu-exp-pre-item:visible,.education-exp-pre-item:visible,.education-pre-item:visible");
        if(cards.count()==0 && PERIOD.matcher(section.innerText()).find())throw unreadable();
        for(var card:cards.all()){
            var range=PERIOD.matcher(card.innerText());
            if(!range.find())throw unreadable();
            String school=text(card,"[class*='itemTitle--'],[class*='school-name'],[class*='title-name']");
            var degree=Pattern.compile("博士|硕士|本科|大专|中专|高中").matcher(card.innerText());
            if(school.isBlank()||!degree.find())throw unreadable();
            String major=text(card,"[class*='major'],[class*='specialty']");
            var type=Pattern.compile("非全日制|全日制").matcher(card.innerText());
            entries.add(new Entry(Kind.EDUCATION,school,"",range.group(1),range.group(2),"","","",false,
                    degree.group(),major,type.find()?type.group():""));
        }
    }

    static Locator zhilianCards(Page page, boolean project) {
        return page.locator(project ? ".project-exp-pre-wrapper .project-exp-pre-item:visible"
                : ".job-exp-pre-wrapper .job-exp-pre-item:visible");
    }

    static Entry zhilianEntry(Locator card, boolean project) {
        if (project) return entry(Kind.PROJECT, text(card, ".project-exp-pre-item-title span[title]"), "",
                text(card, ".project-exp-pre-item-time"), description(card, ".project-exp-pre-item-detail pre"));
        Kind kind = card.locator(".job-exp-pre-item-title__internship").count() == 1 ? Kind.INTERNSHIP : Kind.WORK;
        var row = entry(kind, text(card, ".job-exp-pre-item-title-name[title]:not([title=''])"),
                text(card, ".job-exp-pre-item-salary > span[title]"), text(card, ".job-exp-pre-item-time"),
                description(card, ".job-exp-pre-item-detail pre"));
        Locator industry = card.locator(".job-exp-pre-item-job").filter(new Locator.FilterOptions()
                .setHasText(Pattern.compile("^\\s*所属行业[：:]")));
        return new Entry(row.kind(), row.name(), row.role(), row.start(), row.end(), row.description(), "",
                text(industry, ".job-exp-pre-item-value"), false);
    }

    static boolean hasRecruitingSections(Page page, boolean liepin) {
        if (liepin) return liepinSection(page, WORK_HEADING).count() == 1 && liepinSection(page, PROJECT_HEADING).count() == 1;
        return page.locator(".job-exp-pre-wrapper").count() == 1 && page.locator(".project-exp-pre-wrapper").count() == 1;
    }

    private static Locator liepinSection(Page page, Pattern heading) {
        return page.locator("div[class*='section--']:visible").filter(new Locator.FilterOptions()
                .setHas(page.locator("[class*='sectionTitle--']").filter(new Locator.FilterOptions().setHasText(heading))));
    }

    private static void requireSections(Locator work, Locator projects) {
        if (work.count() != 1 || projects.count() != 1) {
            throw new Pause("unsupported_page", "当前页面未显示可识别的工作和项目栏目。请打开本人在线简历后再试。");
        }
    }

    private static Entry entry(Kind kind, String name, String role, String period, String description) {
        var match = PERIOD.matcher(period);
        if (name.isBlank() || !match.matches()) throw unreadable();
        String end = match.group(2);
        if (end.equals("今") || end.equalsIgnoreCase("present")) end = "至今";
        return new Entry(kind, name, role, match.group(1), end, description, "", "", false);
    }

    private static Pause unreadable() {
        return new Pause("unsupported_page", "有一条经历的名称或日期未能完整读取，请在网站查看。");
    }

    private static String ownText(Locator label) {
        return String.valueOf(label.evaluate("el => [...el.childNodes].filter(node => node.nodeType === 3).map(node => node.textContent).join('')")).strip();
    }

    private static String text(Locator card, String selector) {
        return description(card, selector).strip();
    }

    private static String description(Locator card, String selector) {
        Locator field = card.locator(selector);
        if (field.count() > 1) throw unreadable();
        return field.count() == 0 ? "" : field.textContent();
    }

    private static List<Existing> identified(List<Entry> rows, boolean stableForDescriptionEdit) {
        return identified(rows, stableForDescriptionEdit, false);
    }

    private static List<Existing> identified(List<Entry> rows, boolean stableForDescriptionEdit, boolean allowKindChange) {
        List<Existing> result = new ArrayList<>();
        Map<String, Integer> occurrences = new HashMap<>();
        for (Entry row : rows) {
            String kind = allowKindChange && row.kind() == Kind.INTERNSHIP ? Kind.WORK.name() : row.kind().name();
            String identity = stableForDescriptionEdit
                    ? List.of(kind, row.name(), row.role(), row.start(), row.end()).stream()
                            .map(value -> value.length() + ":" + value).reduce("", String::concat)
                    : row.toString();
            String contentId = UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)).toString();
            int occurrence = occurrences.merge(contentId, 1, Integer::sum);
            result.add(new Existing(contentId + ":" + occurrence, row));
        }
        return List.copyOf(result);
    }
}
