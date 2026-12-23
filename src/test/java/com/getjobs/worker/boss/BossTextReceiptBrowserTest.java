package com.getjobs.worker.boss;
import com.microsoft.playwright.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
class BossTextReceiptBrowserTest {
    @Test void firstContactReentersTheExistingConversationBeforeSending(){
        Assumptions.assumeTrue("1".equals(System.getenv("GETJOBS_BROWSER_TEST")));
        try(var pw=Playwright.create();var browser=pw.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true).setChannel("msedge"))){
            var page=browser.newPage();page.setContent("""
                <a class='btn-startchat' style='display:none' onclick="document.querySelector('#light').remove();document.querySelector('#full').innerHTML='<div class=chat-record><ul class=im-list></ul></div>';window.reentered++">继续沟通</a>
                <div id=light><i class=icon-close onclick="document.querySelector('.btn-startchat').style.display='block'">关闭</i><div id=chat-input contenteditable=true></div></div><div id=full></div><script>window.reentered=0;window.sent=0</script>
                """);
            var boss=new Boss(null,null,null);assertTrue(boss.ensureTextReceiptRoot(page));assertEquals(1,((Number)page.evaluate("window.reentered")).intValue());
            assertTrue(boss.ensureTextReceiptRoot(page));assertEquals(1,((Number)page.evaluate("window.reentered")).intValue());assertEquals(0,((Number)page.evaluate("window.sent")).intValue());
        }
    }
}
