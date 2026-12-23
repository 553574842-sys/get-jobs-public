package com.getjobs.worker.manager;

import com.getjobs.application.service.CookieService;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.options.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BrowserSessionTest {
    @Test
    void zhilianPassportPageCannotBeReportedAsAuthenticated() {
        var manager = new PlaywrightManager();
        var page = mock(Page.class);
        var missing = mock(Locator.class);
        when(page.url()).thenReturn("https://passport.zhaopin.com/login");
        when(page.locator(anyString())).thenReturn(missing);
        when(missing.first()).thenReturn(missing);
        ReflectionTestUtils.setField(manager, "zhilianPage", page);
        try { assertEquals(false, ReflectionTestUtils.invokeMethod(manager, "checkIfZhilianLoggedIn")); }
        finally { manager.destroy(); }
    }

    @Test
    void checkingZhilianLoginNeverNavigatesOrOpensQrCode() {
        var manager = new PlaywrightManager();
        var page = mock(Page.class);
        var login = mock(Locator.class);
        when(page.url()).thenReturn("https://www.zhaopin.com/");
        when(page.locator(anyString())).thenReturn(login);
        when(login.first()).thenReturn(login);
        when(login.count()).thenReturn(1);
        when(login.isVisible()).thenReturn(true);
        ReflectionTestUtils.setField(manager, "zhilianPage", page);
        try {
            assertEquals(false, ReflectionTestUtils.invokeMethod(manager, "checkIfZhilianLoggedIn"));
            verify(page, never()).navigate(anyString(), any(Page.NavigateOptions.class));
            verify(login, never()).click(any(Locator.ClickOptions.class));
        } finally { manager.destroy(); }
    }

    @Test
    void zhilianLoginInAnotherExistingResumeTabIsRecognized() {
        var manager = new PlaywrightManager();
        var context = mock(BrowserContext.class);
        var home = mock(Page.class);
        var resume = mock(Page.class);
        var absent = mock(Locator.class);
        var account = mock(Locator.class);
        when(home.url()).thenReturn("https://passport.zhaopin.com/login");
        when(resume.url()).thenReturn("https://i.zhaopin.com/resume");
        when(resume.locator(anyString())).thenReturn(absent);
        when(resume.locator(".user-info:visible, .user-name:visible, .username-text:visible, .resume-tabs-item-active:visible")).thenReturn(account);
        when(account.count()).thenReturn(1);
        when(context.pages()).thenReturn(List.of(home, resume));
        ReflectionTestUtils.setField(manager, "context", context);
        ReflectionTestUtils.setField(manager, "zhilianPage", home);
        try {
            assertEquals(true, ReflectionTestUtils.invokeMethod(manager, "checkIfZhilianLoggedIn"));
            verify(context, never()).newPage();
            verify(home, never()).navigate(anyString(), any(Page.NavigateOptions.class));
        } finally { manager.destroy(); }
    }

    @Test
    void anEmptyZhilianPageDoesNotProveLogin() {
        var page = mock(Page.class);
        var empty = mock(Locator.class);
        when(page.url()).thenReturn("https://i.zhaopin.com/resume");
        when(page.locator(anyString())).thenReturn(empty);
        assertFalse(PlaywrightManager.zhilianPageAuthenticated(page));
        when(page.url()).thenReturn("https://passport.zhaopin.com/login?BkUrl=https://i.zhaopin.com/resume");
        assertFalse(PlaywrightManager.zhilianPageAuthenticated(page));
    }

    private Cookie cookie(String name, String value, String domain, String path, double expires) {
        return new Cookie(name, value).setDomain(domain).setPath(path).setExpires(expires);
    }

    @Test
    void keepsRotatedProfileCookieInsteadOfOverwritingWithOldBackup() {
        var fresh = cookie("session", "fresh", ".liepin.com", "/", -1);
        var old = cookie("session", "old", ".liepin.com", "/", -1);
        assertTrue(PlaywrightManager.missingSessionCookies(List.of(fresh), List.of(old), 100).isEmpty());
        assertEquals("fresh", fresh.value);
    }

    @Test
    void restoresMissingSessionCookiesButSkipsExpiredOnes() {
        var session = cookie("session", "valid", ".liepin.com", "/", -1);
        var persistent = cookie("persistent", "valid", ".liepin.com", "/", 200);
        var expired = cookie("expired", "invalid", ".liepin.com", "/", 99);
        assertEquals(List.of(session, persistent), PlaywrightManager.missingSessionCookies(
                List.of(), List.of(session, persistent, expired), 100));
    }

    @Test
    void matchesCookieIdentityByNameDomainAndPathAndDeduplicatesBackup() {
        var profile = cookie("session", "current", ".liepin.com", "/", -1);
        var otherPath = cookie("session", "other-path", ".liepin.com", "/account", -1);
        var otherSite = cookie("session", "other-site", ".51job.com", "/", -1);
        assertEquals(List.of(otherPath, otherSite), PlaywrightManager.missingSessionCookies(
                List.of(profile), List.of(otherPath, otherSite, otherPath), 100));
    }

    @Test
    void checkpointsOnlyAuthenticatedNonemptyPlatformSessions() {
        var manager = new PlaywrightManager();
        var context = mock(BrowserContext.class);
        var service = mock(CookieService.class);
        ReflectionTestUtils.setField(manager, "context", context);
        ReflectionTestUtils.setField(manager, "cookieService", service);
        ReflectionTestUtils.setField(manager, "loginStatus", Map.of("liepin", true, "51job", false, "zhilian", true));
        when(context.cookies()).thenReturn(List.of(cookie("session", "rotated", ".liepin.com", "/", -1),
                cookie("other", "secret", ".51job.com", "/", -1)));

        manager.saveSessionCheckpoint();

        verify(service).saveOrUpdateCookie(eq("liepin"), argThat(json -> json.contains("rotated") && !json.contains("secret")), eq("session checkpoint"));
        verifyNoMoreInteractions(service);
        manager.destroy();
    }

    @Test
    void orderlyShutdownSavesSessionBeforeClosingBrowserOnOwnerThread() {
        var manager = new PlaywrightManager();
        var context = mock(BrowserContext.class);
        var playwright = mock(Playwright.class);
        var service = mock(CookieService.class);
        ReflectionTestUtils.setField(manager, "context", context);
        ReflectionTestUtils.setField(manager, "playwright", playwright);
        ReflectionTestUtils.setField(manager, "cookieService", service);
        ReflectionTestUtils.setField(manager, "loginStatus", Map.of("liepin", true));
        when(context.cookies()).thenAnswer(invocation -> {
            assertEquals("playwright-thread", Thread.currentThread().getName());
            return List.of(cookie("session", "latest", ".liepin.com", "/", -1));
        });

        manager.destroy();

        var order = inOrder(service, context, playwright);
        order.verify(context).cookies();
        order.verify(service).saveOrUpdateCookie(eq("liepin"), contains("latest"), eq("session checkpoint"));
        order.verify(context).close();
        order.verify(playwright).close();
        assertFalse(manager.tryRunOnPlaywright(() -> fail("No work after shutdown")));
    }
}
