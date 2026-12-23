package com.getjobs.worker.online;
import com.microsoft.playwright.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
class Job51AttachmentTest {
    @Test void uploadIsIdempotentAndNeverReparsesTheOnlineResume(){
        Assumptions.assumeTrue("1".equals(System.getenv("GETJOBS_BROWSER_TEST")));
        try(var pw=Playwright.create();var browser=pw.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true).setChannel("msedge"))){
            var page=browser.newPage();page.setContent("""
                <div id=online>十条已核对经历</div><div id=files></div><div class=upload_btn onclick="document.querySelector('.el-dialog').style.display='block'">上传附件简历</div>
                <div class=el-dialog style='display:none'><input type=file onchange="document.querySelector('.info').title=this.files[0].name"><div class=upload_success_box><div class=info title=''></div></div><button onclick="document.querySelector('#files').innerHTML='<div class=&quot;myFile resume&quot;><div class=uploadName><span class=name>'+document.querySelector('.info').title.replace(/\\.pdf$/,'')+'</span></div>审核中</div>';this.parentElement.style.display='none';window.uploads++">确认添加</button></div>
                <button onclick="document.querySelector('#online').innerText='被旧附件覆盖'">同步更新在线简历</button><script>window.uploads=0</script>
                """);
            var adapter=new Job51Attachment(page);assertEquals("审核中",adapter.ensure("简历_hash.pdf",new byte[]{1,2,3}));
            assertEquals("审核中",adapter.ensure("简历_hash.pdf",new byte[]{1,2,3}));assertEquals(1,((Number)page.evaluate("window.uploads")).intValue());
            assertEquals("十条已核对经历",page.locator("#online").innerText());
        }
    }
}
