package com.getjobs.worker.boss;
import com.getjobs.application.service.OnlineExperienceService.Pause;
import com.getjobs.worker.service.JobSearchCriteria;
import com.microsoft.playwright.*;
import java.util.*;

/** Updates the exact selected intention and preserves all other intentions and optional settings. */
public final class BossJobIntention {
    private final Page page;
    public BossJobIntention(Page page){this.page=page;}
    public void check(JobSearchCriteria criteria){apply(criteria,true);}
    public void apply(JobSearchCriteria criteria){apply(criteria,false);}
    private void apply(JobSearchCriteria criteria,boolean check){
        if(criteria.keywords().size()!=1)throw new Pause("needs_input","BOSS 求职意向需要确定具体职位，请在平台核对对应职位后继续。");
        String role=criteria.keywords().getFirst().replaceAll("\\s+", "");
        var rows=page.locator("li[ka^=user-resume-edit-expectation]").all();
        var matches=rows.stream().filter(r->r.locator(".position-item .label-text").innerText().replaceAll("\\s+", "").equalsIgnoreCase(role)).toList();
        if(matches.isEmpty()){new com.getjobs.worker.online.IntentionForm(page).apply(criteria,check);return;}
        if(matches.size()!=1)throw new Pause("needs_input","BOSS 未能唯一匹配期望职位，请先在平台选择「"+role+"」。");
        var target=matches.getFirst();String key=target.getAttribute("ka");
        if(!JobSearchCriteria.cityName(target.locator(".city-item").innerText()).equals(JobSearchCriteria.cityName(criteria.city()))){
            new com.getjobs.worker.online.IntentionForm(page).apply(criteria,check);
            return;
        }
        var pay=JobSearchCriteria.monthlyPay(target.locator(".money-item").innerText());
        if((criteria.minMonthly()==null&&criteria.maxMonthly()==null)||pay!=null&&(criteria.minMonthly()==null||pay.minimum()==criteria.minMonthly())&&(criteria.maxMonthly()==null||pay.maximum()==criteria.maxMonthly()))return;
        if(criteria.minMonthly()!=null&&criteria.minMonthly()%1000!=0||criteria.maxMonthly()!=null&&criteria.maxMonthly()%1000!=0)throw new Pause("needs_input","BOSS 网站薪资以千元为单位，请核对具体薪资选项。");
        if(check)return;
        Map<String,String> untouched=new HashMap<>();for(var row:rows)if(!row.getAttribute("ka").equals(key))untouched.put(row.getAttribute("ka"),row.innerText().strip());
        target.hover(new Locator.HoverOptions().setTimeout(4500));target.locator(".link-edit").click(new Locator.ClickOptions().setTimeout(4500));Locator form=page.locator(".item-form:visible");form.waitFor();
        try{
            Locator salary=form.locator("[ka=resume_form_edit_salaryScope] .scope-select");
            page.waitForCondition(()->salary.count()==2&&!salary.first().locator("input[type=hidden]").inputValue().isBlank(),new Page.WaitForConditionOptions().setTimeout(6000));
            String optional=String.valueOf(form.evaluate("el=>[...el.querySelectorAll('input')].filter(x=>!x.closest('[ka=resume_form_edit_salaryScope]')).map(x=>[x.type,x.value,x.checked])"));
            select(salary.nth(0),criteria.minMonthly());select(salary.nth(1),criteria.maxMonthly());
            if(!optional.equals(String.valueOf(form.evaluate("el=>[...el.querySelectorAll('input')].filter(x=>!x.closest('[ka=resume_form_edit_salaryScope]')).map(x=>[x.type,x.value,x.checked])"))))throw new Pause("needs_input","BOSS 其他求职意向字段发生变化，请先核对。");
            form.locator("[ka=resume_form_expectation_ok]").click();form.waitFor(new Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN).setTimeout(10000));
            var saved=page.locator("li[ka='"+key+"']");var result=JobSearchCriteria.monthlyPay(saved.locator(".money-item").innerText());
            if(result==null||criteria.minMonthly()!=null&&result.minimum()!=criteria.minMonthly()||criteria.maxMonthly()!=null&&result.maximum()!=criteria.maxMonthly())throw new Pause("needs_review","BOSS 求职意向保存结果尚未确认。");
            for(var entry:untouched.entrySet())if(!page.locator("li[ka='"+entry.getKey()+"']").innerText().strip().equals(entry.getValue()))throw new Pause("needs_review","其他求职意向发生变化，请核对网站。");
        }catch(RuntimeException e){if(form.count()==1)form.locator("[ka=resume_form_expectation_cancel]").click();throw e;}
    }
    private void select(Locator select,Integer amount){
        if(amount==null)return;String value=String.valueOf(amount/1000);if(select.locator("input[type=hidden]").inputValue().equals(value))return;
        select.locator(".ui-select-selection").click();var option=select.locator(".ui-select-item:visible").and(page.getByText(value+"k",new Page.GetByTextOptions().setExact(true)));
        option.click(new Locator.ClickOptions().setTimeout(4500));
    }
}
