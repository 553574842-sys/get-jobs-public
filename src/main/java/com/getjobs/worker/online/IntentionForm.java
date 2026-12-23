package com.getjobs.worker.online;

import com.getjobs.application.service.OnlineExperienceService.Pause;
import com.getjobs.worker.service.JobSearchCriteria;
import com.microsoft.playwright.*;
import com.microsoft.playwright.options.*;
import java.util.*;
import java.util.regex.Pattern;

/** Operate only on an unambiguous labelled intention; leave unsupported controls for review. */
public final class IntentionForm {
    private final Page page;
    public IntentionForm(Page page){this.page=page;}
    static Locator button(Locator parent,String expression){
        return parent.getByText(Pattern.compile("^\\s*(?:"+expression+")\\s*$")).and(parent.page().locator(":visible"));
    }
    static void fill(Locator box,String name,String value){
        if(value==null||value.isBlank())return;
        var field=box.getByLabel(Pattern.compile(name)).or(box.getByPlaceholder(Pattern.compile(name)))
                .and(box.page().locator("input:visible,textarea:visible,select:visible"));
        if(field.count()!=1)throw new Pause("needs_input","请在网站核对「"+name+"」");
        String tag=String.valueOf(field.evaluate("el=>el.tagName"));
        if(tag.equals("SELECT"))field.selectOption(new SelectOption().setLabel(value),new Locator.SelectOptionOptions().setTimeout(2500));
        else{
            if(field.isEditable())field.fill(value,new Locator.FillOptions().setTimeout(3000));
            else field.click(new Locator.ClickOptions().setTimeout(2500));
            if(!field.isEditable()||"combobox".equals(field.getAttribute("role"))||field.getAttribute("aria-autocomplete")!=null){
                var option=box.page().getByRole(AriaRole.OPTION,new Page.GetByRoleOptions().setName(value).setExact(true));
                option.click(new Locator.ClickOptions().setTimeout(2800));
            }
        }
        String result=tag.equals("SELECT")?field.locator("option:checked").innerText():field.inputValue();
        if(!result.strip().equals(value))throw new Pause("needs_input","网站字段尚未回读一致，请核对「"+name+"」");
    }
    private boolean sameRole(Locator row,JobSearchCriteria criteria){
        String requested=criteria.keywords().getFirst().replaceAll("\\s+","");
        return Arrays.stream(row.innerText().split("[\\n|｜·,，、]"))
                .map(s->s.replaceAll("\\s+","")).anyMatch(requested::equalsIgnoreCase);
    }
    private boolean matches(Locator row,JobSearchCriteria criteria){
        String text=row.innerText().replaceAll("\\s+","");
        if(!sameRole(row,criteria)||!text.contains(JobSearchCriteria.cityName(criteria.city())))return false;
        if(criteria.minMonthly()==null&&criteria.maxMonthly()==null)return true;
        var salary=Pattern.compile("\\d+(?:\\.\\d+)?[kK千万元]?[-~–至]\\d+(?:\\.\\d+)?[kK千万元]").matcher(text);
        if(!salary.find())return false;
        var pay=JobSearchCriteria.monthlyPay(salary.group());
        return pay!=null&&(criteria.minMonthly()==null||pay.minimum()==criteria.minMonthly())&&(criteria.maxMonthly()==null||pay.maximum()==criteria.maxMonthly());
    }
    public void apply(JobSearchCriteria criteria,boolean check){
        Locator heading=page.getByText(Pattern.compile("^\\s*(求职意向|求职期望|期望职位|我的求职意向)\\s*$")).and(page.locator(":visible"));
        if(heading.count()!=1)throw new Pause("needs_input","请在招聘网站打开求职意向，核对职位和城市。");
        Locator section=heading.locator("xpath=ancestor::*[self::section or @id='CareerObjective' or contains(@class,'section') or contains(@class,'wrapper')][1]");
        if(section.count()!=1)throw new Pause("needs_input","网站求职意向栏目无法唯一识别，请在平台核对。");
        var rows=section.locator("li:visible,[class*='listItemView--']:visible,.careerObjectiveSet:visible,[class*='pre-item']:visible");
        var matched=rows.all().stream().filter(x->matches(x,criteria)).toList();
        if(matched.size()==1)return;
        if(matched.size()>1)throw new Pause("needs_input","有多个相同求职意向，请在站内确认。");
        var sameRole=rows.all().stream().filter(x->sameRole(x,criteria)).toList();
        if(sameRole.size()>1)throw new Pause("needs_input","同一职位存在多个城市，请明确目标意向。");
        boolean add=sameRole.isEmpty();
        if(add&&rows.all().stream().anyMatch(x->x.innerText().replaceAll("\\s+","").contains(criteria.keywords().getFirst().replaceAll("\\s+",""))))
            throw new Pause("needs_input","已有相近职位，请核对是否为同一岗位，未重复新增。");
        Locator open=add?button(section,"添加|新增|添加求职意向|新增求职意向|添加期望"):button(sameRole.getFirst(),"编辑|修改");
        if(open.count()!=1)throw new Pause("needs_input","未识别唯一的意向编辑入口，请在网站核对岗位、城市和薪资。");
        if(check)return;
        open.click(new Locator.ClickOptions().setTimeout(3000));
        var form=section.locator("form:visible").or(page.locator("[role=dialog]:visible").filter(new Locator.FilterOptions().setHasText("求职意向")));
        form.waitFor(new Locator.WaitForOptions().setTimeout(4000));
        if(add)fill(form,"期望职位|期望岗位|职位名称",criteria.keywords().getFirst());
        fill(form,"期望城市|工作城市|工作地点",criteria.city());
        if(criteria.minMonthly()!=null)fill(form,"最低月薪[（(]元[）)]",criteria.minMonthly().toString());
        if(criteria.maxMonthly()!=null)fill(form,"最高月薪[（(]元[）)]",criteria.maxMonthly().toString());
        button(form,"保存|完成").click(new Locator.ClickOptions().setTimeout(3000));
        form.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN).setTimeout(5000));
        if(rows.all().stream().filter(r->matches(r,criteria)).count()!=1)
            throw new Pause("needs_review","求职意向已操作，请先回读核实，勿重复保存。");
    }
}
