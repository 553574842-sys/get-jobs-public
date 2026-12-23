package com.getjobs.worker.online;

import com.getjobs.application.service.OnlineExperienceService.Pause;
import com.getjobs.worker.service.JobSearchCriteria;
import com.microsoft.playwright.*;
import java.math.BigDecimal;
import java.util.*;

/** Edits the selected, exact existing intention; unrelated intentions and optional fields stay intact. */
public final class Job51JobIntention {
    private final OnlineResumePortal portal;private final Page page;
    public Job51JobIntention(OnlineResumePortal portal){this.portal=portal;page=portal.page();}
    public void check(JobSearchCriteria criteria){apply(criteria,true);}
    public void apply(JobSearchCriteria criteria){apply(criteria,false);}
    private void apply(JobSearchCriteria criteria,boolean check){
        if(criteria.keywords().size()!=1)throw new Pause("needs_input","51job 求职意向需要确定一个职位；请在平台选择期望职位后继续。");
        String role=criteria.keywords().getFirst().replaceAll("\\s+", "");
        var matches=page.locator("#CareerObjective .careerObjectiveSet").all().stream().filter(r->r.locator(".careerObjective_name").innerText().replaceAll("\\s+", "").equalsIgnoreCase(role)).toList();
        if(matches.isEmpty()){new com.getjobs.worker.online.IntentionForm(page).apply(criteria,check);return;}
        if(matches.size()!=1)throw new Pause("needs_input","51job 未能唯一匹配期望职位，请在求职意向选择「"+role+"」后继续。");
        Locator row=matches.getFirst();
        String city=row.locator(".careerObjective_Area").innerText().strip();
        if(!JobSearchCriteria.cityName(city).equals(JobSearchCriteria.cityName(criteria.city()))){
            new com.getjobs.worker.online.IntentionForm(page).apply(criteria,check);
            return;
        }
        if(check)return;
        if(criteria.minMonthly()==null&&criteria.maxMonthly()==null)return;
        String old=row.locator(".careerObjective_tl").getAttribute("title");var pay=JobSearchCriteria.monthlyPay(old);
        if(pay!=null&&(criteria.minMonthly()==null||pay.minimum()==criteria.minMonthly())&&(criteria.maxMonthly()==null||pay.maximum()==criteria.maxMonthly()))return;
        row.hover();row.locator(".content_title_content").click(new Locator.ClickOptions().setTimeout(4500));
        Locator form=page.locator("#CareerObjective .careerObjective_editTitle:visible");form.waitFor();
        Locator salary=form.locator(".salary-item > .el-form-item__content .el-select > .el-input > input:visible");
        try{page.waitForCondition(()->salary.count()==3&&!salary.first().inputValue().isEmpty(),new Page.WaitForConditionOptions().setTimeout(6000));
            String months=salary.nth(2).inputValue();
            var fields=form.locator(".el-form-item");
            String optional=String.valueOf(form.evaluate("el=>[...el.querySelectorAll('input')].filter(x=>x.type==='radio'||x.closest('.cursor-item')).map(x=>[x.value,x.checked])"));
            var chooser=new Job51FullOnlineExperience(portal);
            if(criteria.minMonthly()!=null)chooser.choose(salary.nth(0),label(criteria.minMonthly()));
            if(criteria.maxMonthly()!=null)chooser.choose(salary.nth(1),label(criteria.maxMonthly()));
            if(criteria.minMonthly()!=null&&!salary.nth(0).inputValue().equals(label(criteria.minMonthly()))||criteria.maxMonthly()!=null&&!salary.nth(1).inputValue().equals(label(criteria.maxMonthly()))||!salary.nth(2).inputValue().equals(months)
                    ||!optional.equals(String.valueOf(form.evaluate("el=>[...el.querySelectorAll('input')].filter(x=>x.type==='radio'||x.closest('.cursor-item')).map(x=>[x.value,x.checked])"))))throw new Pause("needs_input","51job 薪资选项或其他字段未能保持一致，请核对求职意向。");
            form.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,new Locator.GetByRoleOptions().setName("完成").setExact(true)).click();
            form.waitFor(new Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN).setTimeout(10000));
            page.waitForCondition(()->{
                var visible=page.locator("#CareerObjective .careerObjectiveSet").all().stream().filter(r->r.locator(".careerObjective_name").innerText().replaceAll("\\s+", "").equalsIgnoreCase(role)).toList();
                var current=visible.size()==1?JobSearchCriteria.monthlyPay(visible.getFirst().locator(".careerObjective_tl").getAttribute("title")):null;
                return current!=null&&(criteria.minMonthly()==null||current.minimum()==criteria.minMonthly())&&(criteria.maxMonthly()==null||current.maximum()==criteria.maxMonthly());
            },new Page.WaitForConditionOptions().setTimeout(8000));
            var updated=page.locator("#CareerObjective .careerObjectiveSet").all().stream().filter(r->r.locator(".careerObjective_name").innerText().replaceAll("\\s+", "").equalsIgnoreCase(role)).toList();
            var result=updated.size()==1?JobSearchCriteria.monthlyPay(updated.getFirst().locator(".careerObjective_tl").getAttribute("title")):null;
            if(result==null||criteria.minMonthly()!=null&&result.minimum()!=criteria.minMonthly()||criteria.maxMonthly()!=null&&result.maximum()!=criteria.maxMonthly())throw new Pause("needs_review","51job 求职意向保存结果需回读核对。");
        }catch(RuntimeException e){if(form.count()==1){var cancel=form.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,new Locator.GetByRoleOptions().setName("取消").setExact(true));if(cancel.count()==1)cancel.click();}throw e;}
    }
    private static String label(int amount){return amount>=10000?BigDecimal.valueOf(amount).divide(BigDecimal.valueOf(10000)).stripTrailingZeros().toPlainString()+"万":BigDecimal.valueOf(amount).divide(BigDecimal.valueOf(1000)).stripTrailingZeros().toPlainString()+"千";}
}
