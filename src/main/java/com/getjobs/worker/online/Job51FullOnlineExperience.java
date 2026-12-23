package com.getjobs.worker.online;

import com.getjobs.application.service.OnlineExperienceService;
import com.getjobs.application.service.OnlineExperienceService.*;
import com.microsoft.playwright.*;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.WaitForSelectorState;
import java.util.*;

/** Full forms observed in the current 51job résumé center; legacy description updates stay delegated. */
public final class Job51FullOnlineExperience implements Site {
    private static final double TIMEOUT = 5000;
    private static final String EDITORS = ".editWorkExperience:visible, .project_edit:visible, #EducationalExperience .careerObjective_editTitle:visible";
    private final OnlineResumePortal portal;
    private final Page page;
    private final Job51OnlineExperience descriptions;
    private Snapshot recent;
    private Change pending;
    private boolean full;
    private String scope, selector, otherFields, workType;

    public Job51FullOnlineExperience(OnlineResumePortal portal) {
        this.portal = portal; page = portal.page(); descriptions = new Job51OnlineExperience(portal);
    }

    @Override public Snapshot read(boolean refresh) {
        if (!portal.closed() && page.locator("#EducationalExperience .careerObjective_editTitle:visible").count() > 0)
            throw new Pause("draft_open", "请先处理 51job 已打开的教育表单。");
        recent = descriptions.read(refresh); return recent;
    }

    @Override public void edit(Change change) {
        full = needsFullForm(change);
        if (!full) { pending = change; descriptions.edit(change); return; }
        Snapshot current = read(false);
        if (recent == null || change.before() != null && !current.entries().contains(change.before())) throw stale();
        scope = current.account(); pending = change;
        open(change.before(), change.after().kind());
        Locator form = form(); otherFields = otherFields(form);
        Entry e = change.after();
        if (e.kind() == Kind.EDUCATION) {
            fill(field("学校名称", "input"), e.name());
            choose(field("学历", "input"), e.degree());
            choose(field("专业", "input"), e.major());
            choose(field("学制类型", "input"), e.educationType());
        } else {
            fill(field(e.kind() == Kind.PROJECT ? "项目名称" : "公司名称", "input"), e.name());
            if (e.kind() != Kind.PROJECT) {
                choose(field("职位", "input"), e.role());
                Locator selectedType = form.locator("input[type=radio][name=workType]:checked, input[type=radio]:checked");
                workType = change.before()!=null && change.before().entry().kind()==e.kind() && selectedType.count()==1
                        ? selectedType.inputValue() : e.kind()==Kind.INTERNSHIP?"2":"0";
                String typeName = switch(workType){case "0"->"全职";case "1"->"兼职";case "2"->"实习";default->throw new Pause("needs_input","51job 工作类型尚未确认。");};
                Locator type = form.getByText(typeName, new Locator.GetByTextOptions().setExact(true));
                type.click(new Locator.ClickOptions().setTimeout(TIMEOUT));
                if (!e.industry().isBlank()) choose(field("所属行业(选填)", "input"), e.industry());
            }
            fill(field(e.kind() == Kind.PROJECT ? "项目描述" : "工作描述", "textarea"), e.description());
        }
        month(0, e.start()); month(1, e.end());
    }

    private boolean needsFullForm(Change c) {
        if (c.before() == null || c.after().kind() == Kind.EDUCATION) return true;
        Entry a=c.after(), b=c.before().entry();
        return a.kind()!=b.kind() || !a.name().equals(b.name()) || !a.role().equals(b.role())
                || !a.start().equals(b.start()) || !a.end().equals(b.end()) || !a.industry().isEmpty();
    }

    private void open(Existing before, Kind kind) {
        requireResume();
        if (page.locator(EDITORS).count()!=0) throw new Pause("draft_open", "请先处理 51job 已打开的表单。");
        boolean edu=kind==Kind.EDUCATION, project=kind==Kind.PROJECT;
        selector=edu?"#EducationalExperience .careerObjective_editTitle:visible":project?".project_edit:visible":".editWorkExperience:visible";
        if (before==null) {
            Locator section=page.locator(edu?"#EducationalExperience":project?"#ProjectExperience":"#workExperience");
            Locator heading=section.locator(edu?".educationalExperienceIcon":project?".projectContinerHeader":".workExperience_add");
            (heading.count()==1?heading:section).hover(new Locator.HoverOptions().setTimeout(TIMEOUT));
            // The empty section and populated section use different wrappers for the same action.
            Locator add=section.getByText("新增",new Locator.GetByTextOptions().setExact(true)).filter(new Locator.FilterOptions().setVisible(true));
            add.waitFor(new Locator.WaitForOptions().setTimeout(TIMEOUT));
            if(add.count()!=1)throw new Pause("unsupported_page","51job 新增入口未能唯一确认。");
            add.click(new Locator.ClickOptions().setTimeout(TIMEOUT));
        } else {
            Locator card=card(before);
            card.hover(new Locator.HoverOptions().setTimeout(TIMEOUT));
            Locator edit=card.locator(edu?".educationalExperienceRtEdit":project?".projectContinerOperate .projectOperate":".workExperience_clickType .workExperience_edit");
            if (!edu) edit=edit.filter(new Locator.FilterOptions().setHasText("编辑"));
            if (edit.count()!=1) throw new Pause("unsupported_page", "51job 编辑入口未能唯一识别。");
            edit.click(new Locator.ClickOptions().setTimeout(TIMEOUT));
        }
        page.locator(selector).waitFor(new Locator.WaitForOptions().setTimeout(TIMEOUT));
        if(before!=null){
            // The editor is mounted before the website's detail response hydrates its inputs.
            // Reading or overwriting it at that point sees empty defaults instead of saved values.
            page.waitForCondition(()->{
                Locator f=form(),name=field(edu?"学校名称":project?"项目名称":"公司名称","input");
                Locator dates=f.locator(".el-date-editor input:visible");
                return name.count()==1&&name.inputValue().equals(before.entry().name())&&dates.count()==2
                        &&!dates.first().inputValue().isBlank()&&!dates.nth(1).inputValue().isBlank();
            },new Page.WaitForConditionOptions().setTimeout(7000));
        }
    }

    private Locator card(Existing selected) {
        Kind kind=selected.entry().kind();
        List<Existing> same=recent.entries().stream().filter(row->sectionKind(row.entry().kind())==sectionKind(kind)).toList();
        int index=same.indexOf(selected); if(index<0)throw stale();
        return page.locator(kind==Kind.EDUCATION?"#EducationalExperience .educationalExperienceHover:visible":kind==Kind.PROJECT
                ?"#ProjectExperience .projectContent:visible":".workExperience_container .workExperience_card:visible").nth(index);
    }

    private static Kind sectionKind(Kind kind) { return kind==Kind.INTERNSHIP?Kind.WORK:kind; }

    @Override public List<String> missing(Entry e) {
        if (!full) return descriptions.missing(e);
        Locator f=form(); List<String> fields=new ArrayList<>();
        if(e.kind()==Kind.EDUCATION){
            check(fields,"学校名称","input",e.name()); check(fields,"学历","input",e.degree());
            check(fields,"专业","input",e.major()); check(fields,"学制类型","input",e.educationType());
        }else{
            check(fields,e.kind()==Kind.PROJECT?"项目名称":"公司名称","input",e.name());
            check(fields,e.kind()==Kind.PROJECT?"项目描述":"工作描述","textarea",e.description());
            if(e.kind()!=Kind.PROJECT){
                check(fields,"职位","input",e.role());
                String wanted=workType==null?(e.kind()==Kind.INTERNSHIP?"2":"0"):workType;
                if(f.locator("input[type=radio][value='"+wanted+"']").count()!=1 || !f.locator("input[type=radio][value='"+wanted+"']").isChecked())fields.add("工作类型");
                if(!e.industry().isBlank())check(fields,"所属行业(选填)","input",e.industry());
            }
        }
        Locator dates=f.locator(".el-date-editor input:visible");
        if(dates.count()!=2 || !OnlineExperienceService.cleanMonth(dates.nth(0).inputValue()).equals(e.start()))fields.add("开始年月");
        if(dates.count()!=2 || !OnlineExperienceService.cleanMonth(dates.nth(1).inputValue()).equals(e.end()))fields.add("结束年月");
        if(!Objects.equals(otherFields,otherFields(f)))fields.add("网站其他字段发生变化");
        return List.copyOf(fields);
    }

    @Override public String formState(){return full?String.valueOf(form().evaluate("el=>[...el.querySelectorAll('input,textarea,select')].map(x=>[x.type,x.value,x.checked])")):descriptions.formState();}
    @Override public boolean hasOpenForm(){return !portal.closed()&&(page.locator(EDITORS).count()>0||descriptions.hasOpenForm());}

    @Override public void save(){
        if(!full){descriptions.save();return;}
        Locator f=form();if(!missing(pending.after()).isEmpty())throw new Pause("needs_input","51job 表单仍有待补字段。");
        button(f,"完成").click(new Locator.ClickOptions().setTimeout(TIMEOUT));
        try{page.waitForCondition(()->page.locator(selector).count()==0||f.locator(".el-form-item__error:visible").count()>0,
                new Page.WaitForConditionOptions().setTimeout(10000));}
        catch(TimeoutError e){throw new Pause("save_uncertain","51job 保存结果尚未确认，先回读，未重复保存。");}
        if(page.locator(selector).count()>0)throw new Pause("save_failed","51job 拒绝保存，请核对表单提示。");
    }

    @Override public String verificationState(){return full?"51full2:"+(workType==null?"":workType)+":"+otherFields:null;}
    @Override public void restoreVerificationState(String state){
        if(state!=null&&state.startsWith("51full2:")){String[] parts=state.substring(8).split(":",2);full=true;workType=parts[0].isEmpty()?null:parts[0];otherFields=parts[1];}
        else if(state!=null&&state.startsWith("51full:")){full=true;workType=null;otherFields=state.substring(7);}
    }
    @Override public boolean verifyHiddenFields(Existing saved,Entry expected){
        return verifyHiddenFields(saved,expected,pending==null?null:pending.before());
    }
    @Override public boolean verifyHiddenFields(Existing saved,Entry expected,Existing before){
        if(!full)return true;
        String preserved=otherFields;scope=recent.account();pending=new Change(0,Action.UPDATE,saved,expected,null);
        open(saved,expected.kind());
        try{
            String actual=otherFields(form());
            // For a newly typed employer the site removes its default company-blocking switch
            // after save when it cannot resolve an employer ID. No pre-existing field was edited.
            // Existing records keep the strict check, including their privacy settings.
            if(before==null&&form().locator("input[type=checkbox]").count()==0&&newCompanyDefaults(preserved,actual))otherFields=actual;
            return missing(expected).isEmpty()&&Objects.equals(otherFields,actual);
        }finally{button(form(),"取消").click(new Locator.ClickOptions().setTimeout(TIMEOUT));otherFields=preserved;}
    }
    static boolean newCompanyDefaults(String expected,String actual){
        if(expected==null||actual==null)return false;
        try{var fields=new org.json.JSONArray(expected);if(fields.isEmpty())return false;var last=fields.getJSONArray(fields.length()-1);
            if(last.length()!=3||!last.getString(0).equals("checkbox")||!last.getString(1).equals("on")||!last.getBoolean(2))return false;
            fields.remove(fields.length()-1);return fields.similar(new org.json.JSONArray(actual));
        }catch(org.json.JSONException e){return false;}
    }
    @Override public void show(){if(!portal.closed())page.bringToFront();}
    @Override public void close(){
        if(!full){descriptions.close();return;}
        if(!portal.closed()&&selector!=null&&page.locator(selector).count()==1){button(page.locator(selector),"取消").click(new Locator.ClickOptions().setTimeout(TIMEOUT));}
        selector=null;
    }

    private void requireResume(){
        if(portal.closed())throw new Pause("browser_closed","51job 简历标签页已关闭。");
        var state=portal.inspect();if(!state.status().equals("resume_open"))throw new Pause(state.status(),state.message());
    }
    private Locator form(){requireResume();if(scope==null||!scope.equals(OnlineResumeListing.job51ResumeKey(OnlineResumeListing.job51Selected(page)))
            ||selector==null||page.locator(selector).count()!=1)throw stale();return page.locator(selector);}
    private Locator field(String label,String type){return form().locator(".el-form-item").filter(new Locator.FilterOptions().setHas(
            page.locator("label.el-form-item__label").and(page.getByText(label,new Page.GetByTextOptions().setExact(true)))))
            .locator(type+":visible");}
    private void fill(Locator field,String value){
        if(field.count()==1&&!field.inputValue().equals(value)){
            field.fill(value,new Locator.FillOptions().setTimeout(TIMEOUT));
            // Company/school suggestions can cover the next field. Commit typed text by
            // blurring it, then close any date panel opened by the next focus target.
            if(!field.evaluate("el=>el.tagName").equals("TEXTAREA")){field.press("Tab");page.keyboard().press("Escape");}
        }
    }
    private void check(List<String> result,String label,String type,String value){Locator input=field(label,type);if(input.count()!=1||!(label.equals("职位")?compact(input.inputValue()).equals(compact(value)):input.inputValue().equals(value)))result.add(label);}
    private static Locator button(Locator f,String text){return f.getByRole(AriaRole.BUTTON,new Locator.GetByRoleOptions().setName(text).setExact(true));}

    void choose(Locator input,String value){
        if(value.isEmpty()||input.count()!=1||compact(input.inputValue()).equals(compact(value)))return;
        try{input.click(new Locator.ClickOptions().setTimeout(1200));}
        catch(TimeoutError error){input.locator("xpath=..").click(new Locator.ClickOptions().setTimeout(TIMEOUT));}
        Locator dialog=page.locator(".el-dialog__wrapper:visible:not([class*='leave-'])");
        // Vue mounts the dictionary after the click returns; reading count immediately can miss it.
        try{page.waitForCondition(()->dialog.count()>0||page.locator(".el-select-dropdown:visible").count()>0,
                new Page.WaitForConditionOptions().setTimeout(TIMEOUT));}catch(TimeoutError ignored){}
        if(dialog.count()==1){
            Locator search=dialog.locator("input[placeholder='搜索职位']:visible,input[placeholder='请输入']:visible");
            String query=value.matches(".*[\\p{IsHan}].*")?value.replaceAll("\\s+", ""):value;
            if(search.count()==1)search.fill(query,new Locator.FillOptions().setTimeout(TIMEOUT));
            Locator exact=dialog.getByText(value,new Locator.GetByTextOptions().setExact(true)).filter(new Locator.FilterOptions().setVisible(true));
            try{page.waitForCondition(()->{
                var labels=dialog.locator(".key-name:visible").allTextContents();
                return labels.stream().map(Job51FullOnlineExperience::compact).anyMatch(t->t.equals(compact(query))||t.equals(compact(query+"("+query+")")))
                        ||labels.isEmpty()&&exact.count()==1||dialog.getByText("去选择",new Locator.GetByTextOptions().setExact(true)).isVisible();
            },new Page.WaitForConditionOptions().setTimeout(3500));}catch(TimeoutError ignored){}
            if(exact.count()==1&&dialog.locator(".key-name:visible").count()==0)exact.click(new Locator.ClickOptions().setTimeout(TIMEOUT));
            else {
                Locator plain=dialog.locator("li:visible");List<Integer> plainMatches=new ArrayList<>();
                for(int i=0;i<plain.count();i++)if(compact(plain.nth(i).textContent()).equals(compact(query)))plainMatches.add(i);
                Locator suggestions=dialog.locator(".key-name:visible");
                List<Integer> matches=new ArrayList<>();
                for(int i=0;i<suggestions.count();i++){
                    String label=compact(suggestions.nth(i).textContent());
                    if(label.equals(compact(query))||label.equals(compact(query+"("+query+")")))matches.add(i);
                }
                if(plainMatches.size()==1){
                    Locator candidate=plain.nth(plainMatches.getFirst());String optionId=candidate.getAttribute("id");
                    if(search.count()==1&&optionId!=null){
                        for(int key=0;key<=plain.count()&&!optionId.equals(search.getAttribute("aria-activedescendant"));key++)search.press("ArrowDown");
                        if(optionId.equals(search.getAttribute("aria-activedescendant")))search.press("Enter");
                    }else candidate.click(new Locator.ClickOptions().setTimeout(TIMEOUT));
                }else if(matches.size()==1){
                    Locator candidate=suggestions.nth(matches.getFirst());
                    // Element UI can retain a stale popper position after the page scrolls.
                    // Its native keyboard selection remains usable and selects the exact option ID.
                    String optionId=candidate.locator("xpath=ancestor::li[1]").getAttribute("id");
                    if(search.count()==1&&optionId!=null){
                        for(int key=0;key<=suggestions.count()&&!optionId.equals(search.getAttribute("aria-activedescendant"));key++)search.press("ArrowDown");
                        if(optionId.equals(search.getAttribute("aria-activedescendant")))search.press("Enter");
                    }else candidate.click(new Locator.ClickOptions().setTimeout(TIMEOUT));
                }
                else if(query.startsWith("AI产品")&&dialog.getByText("去选择",new Locator.GetByTextOptions().setExact(true)).isVisible()){
                    dialog.getByText("去选择",new Locator.GetByTextOptions().setExact(true)).click();
                    Locator custom=page.locator(".el-dialog__wrapper:visible").filter(new Locator.FilterOptions().setHasText("请选择分类"));
                    custom.getByText("产品",new Locator.GetByTextOptions().setExact(true)).click(new Locator.ClickOptions().setTimeout(TIMEOUT));
                    custom.getByText("互联网产品经理",new Locator.GetByTextOptions().setExact(true)).click(new Locator.ClickOptions().setTimeout(TIMEOUT));
                }
            }
            try{page.waitForCondition(()->dialog.count()==0,new Page.WaitForConditionOptions().setTimeout(900));}catch(TimeoutError ignored){}
            if(dialog.count()==1&&dialog.isVisible()){
                if(Boolean.getBoolean("getjobs.dictionary.capture")&&!compact(input.inputValue()).equals(compact(value))){
                    com.getjobs.worker.utils.PlatformPageDiagnostics.capture(page,"51job-dictionary");
                    try{java.nio.file.Files.writeString(java.nio.file.Path.of("outputs/complete-flow-20261212/unmatched-dictionary.html"),dialog.evaluate("el=>el.outerHTML").toString());}catch(java.io.IOException ignored){}
                }
                Locator confirm=dialog.getByRole(AriaRole.BUTTON,new Locator.GetByRoleOptions().setName("确定").setExact(true));
                if(compact(input.inputValue()).equals(compact(value))&&confirm.count()==1)confirm.click(new Locator.ClickOptions().setTimeout(TIMEOUT));
                else dialog.locator("button[aria-label=Close]").click(new Locator.ClickOptions().setTimeout(TIMEOUT));
            }
        }else{
            Locator exact=page.locator(".el-select-dropdown:visible").getByText(value,new Locator.GetByTextOptions().setExact(true));
            if(exact.count()==1)exact.click(new Locator.ClickOptions().setTimeout(TIMEOUT));
            else page.keyboard().press("Escape");
        }
    }

    private static String compact(String value){return value.replaceAll("\\s+", "").toLowerCase(java.util.Locale.ROOT);}

    private void month(int index,String value){
        Locator input=form().locator(".el-date-editor input:visible").nth(index);
        if(OnlineExperienceService.cleanMonth(input.inputValue()).equals(value))return;
        input.click(new Locator.ClickOptions().setTimeout(TIMEOUT));
        // The previous picker remains visible during its Vue leave animation.
        // Target the active panel, never a date panel that is already closing.
        Locator panel=page.locator(".el-picker-panel:visible:not([class*='leave-'])");
        page.waitForCondition(()->panel.count()==1,new Page.WaitForConditionOptions().setTimeout(TIMEOUT));
        if(value.equals("至今")){panel.getByText("至今",new Locator.GetByTextOptions().setExact(true)).click();return;}
        panel.locator(".el-date-picker__header-label:visible").first().click();int year=Integer.parseInt(value.substring(0,4));
        for(int n=0;n<15;n++){
            Locator years=panel.locator(".el-year-table:visible td .cell");List<String> texts=years.allTextContents();
            Locator exact=years.and(panel.getByText(String.valueOf(year),new Locator.GetByTextOptions().setExact(true)));
            if(exact.count()==1){exact.click();break;}
            int first=Integer.parseInt(texts.getFirst().strip());
            panel.locator(year<first?".el-icon-d-arrow-left":".el-icon-d-arrow-right").click();
        }
        panel.locator(".el-month-table:visible td:not(.disabled) .cell").and(panel.getByText(value.substring(5)+"月",new Locator.GetByTextOptions().setExact(true))).click();
    }

    private String otherFields(Locator f){return String.valueOf(f.evaluate("""
        (form,editable)=>JSON.stringify([...form.querySelectorAll('input,textarea,select')]
          .filter(el=>el.getClientRects().length||['checkbox','radio'].includes(el.type))
          .filter(el=>!el.closest('.el-date-editor'))
          .filter(el=>{const item=el.closest('.el-form-item');const label=item?.querySelector('label.el-form-item__label')?.textContent?.trim();return !editable.includes(label)})
          .map(el=>[el.type,el.value,el.checked]))
        """,pending.after().industry().isEmpty()?List.of("公司名称","职位","工作类型","工作描述","项目名称","项目描述","学校名称","学历","专业","学制类型"):
            List.of("公司名称","职位","工作类型","工作描述","项目名称","项目描述","学校名称","学历","专业","学制类型","所属行业(选填)")));}
    private static Pause stale(){return new Pause("stale","51job 当前简历或条目发生变化，请重新预览。");}
}
