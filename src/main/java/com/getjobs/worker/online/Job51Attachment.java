package com.getjobs.worker.online;

import com.getjobs.application.service.OnlineExperienceService.Pause;
import com.microsoft.playwright.*;
import com.microsoft.playwright.options.*;
import java.util.*;

/** Uploads an attachment without using the site's destructive online-resume reparse action. */
public final class Job51Attachment {
    private final Page page;
    public Job51Attachment(Page page){this.page=page;}
    public List<String> names(){return page.locator(".myFile.resume .uploadName .name").allTextContents().stream().map(String::strip).toList();}
    public String ensure(String filename,byte[] pdf){
        String name=filename.replaceFirst("(?i)\\.pdf$","");
        long matches=names().stream().filter(name::equals).count();
        if(matches>1)throw new Pause("needs_review","同名附件不唯一，请先核对 51job 附件。");
        if(matches==1)return status(name);
        if(names().size()>=3)throw new Pause("needs_input","51job 附件已达三个，请在附件管理清理旧版后继续；在线经历已保留。");
        if(page.locator(".el-dialog:visible").count()!=0)throw new Pause("draft_open","请先处理51job当前窗口，再更新投递附件。");
        page.locator(".upload_btn").filter(new Locator.FilterOptions().setHasText("上传附件简历")).click(new Locator.ClickOptions().setTimeout(5000));
        Locator dialog=page.locator(".el-dialog:visible");
        dialog.locator("input[type=file]").setInputFiles(new FilePayload(filename,"application/pdf",pdf));
        Locator info=dialog.locator(".upload_success_box .info[title]");
        page.waitForCondition(()->info.count()==1&&filename.equals(info.getAttribute("title")),new Page.WaitForConditionOptions().setTimeout(30000));
        dialog.getByRole(AriaRole.BUTTON,new Locator.GetByRoleOptions().setName("确认添加").setExact(true)).click();
        dialog.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN).setTimeout(20000));
        page.waitForCondition(()->names().stream().filter(name::equals).count()==1,new Page.WaitForConditionOptions().setTimeout(10000));
        return status(name);
    }
    private String status(String name){
        var cards=page.locator(".myFile.resume").all().stream().filter(x->x.locator(".name").count()==1&&x.locator(".name").innerText().strip().equals(name)).toList();
        if(cards.size()!=1)throw new Pause("needs_review","51job 附件未能唯一回读，未启动投递。");
        String text=cards.getFirst().innerText();
        if(text.contains("审核不通过")||text.contains("审核失败"))throw new Pause("needs_input","51job 附件未通过审核，请检查附件管理；在线经历已保留。");
        if(text.contains("审核中"))return "审核中";
        boolean selected=text.lines().map(String::strip).anyMatch(t->t.equals("默认投递简历")||t.equals("默认投递附件"));
        if(selected&&text.lines().anyMatch(line->line.strip().equals("审核通过")))return "已选中";
        return "已上传";
    }
}
