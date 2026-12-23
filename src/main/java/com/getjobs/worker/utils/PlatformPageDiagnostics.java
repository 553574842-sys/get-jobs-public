package com.getjobs.worker.utils;

import com.microsoft.playwright.JSHandle;
import com.microsoft.playwright.Page;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;

/** Public page structure used to diagnose changed recruitment-site layouts. Never reads input values or cookies. */
public final class PlatformPageDiagnostics {
    private static final Logger log = LoggerFactory.getLogger(PlatformPageDiagnostics.class);

    private PlatformPageDiagnostics() {}

    public static void capture(Page page, String platform) {
        try {
            JSHandle snapshot = page.waitForFunction("""
                    () => {
                      const clean = element => {
                        const copy = element.cloneNode(true);
                        copy.querySelectorAll('img').forEach(el => el.removeAttribute('src'));
                        copy.querySelectorAll('input, textarea').forEach(el => {el.removeAttribute('value'); el.textContent = '';});
                        return copy.outerHTML.slice(0, 18000);
                      };
                      const chats = Array.from(document.querySelectorAll('.__im_basic__header-wrap'))
                        .filter(el => el.getBoundingClientRect().height > 0).map(el => el.parentElement?.parentElement).filter(Boolean);
                      return JSON.stringify({title: document.title, url: location.href,
                      text: (document.body?.innerText || '').slice(0, 12000),
                      chat: chats.map(clean), chatText: chats.map(el => (el.innerText || '').slice(-4000)),
                      details: Array.from(document.querySelectorAll('.job-detail-summary, .search-job-detail-card, .a-job-apply-workflow, .el-dialog__body, .van-popup'))
                        .filter(el => el.getBoundingClientRect().height > 0).slice(0, 4).map(clean),
                      cards: Array.from(document.querySelectorAll('.job-card, [class*="joblist"], [class*="job-list"], [class*="jobList"], [class*="jobCard"], [class*="job-card"], .el-checkbox'))
                        .filter(el => el.getBoundingClientRect().height > 0).slice(0, 8).map(clean),
                      actions: Array.from(document.querySelectorAll('button, a[href], input[type="checkbox"], [role="checkbox"], .ick'))
                        .filter(el => el.getBoundingClientRect().height > 0).slice(0, 100)
                        .map(el => ({tag: el.tagName, class: el.className, role: el.getAttribute('role'),
                          text: (el.innerText || el.getAttribute('aria-label') || '').slice(0, 120),
                          href: el.getAttribute('href'), type: el.getAttribute('type'), disabled: el.disabled}))});
                    }
                    """, null, new Page.WaitForFunctionOptions().setTimeout(4000));
            try {
                Path directory = Path.of("data", "diagnostics");
                Files.createDirectories(directory);
                Path target = directory.resolve(platform + "-page.json");
                Files.writeString(target, String.valueOf(snapshot.jsonValue()));
                log.info("{} 页面结构已记录：{}", platform, target.toAbsolutePath());
            } finally { snapshot.dispose(); }
        } catch (Exception e) {
            log.warn("{} 页面结构记录失败：{}", platform, e.getClass().getSimpleName());
        }
    }
}
