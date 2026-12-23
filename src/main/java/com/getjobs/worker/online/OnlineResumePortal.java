package com.getjobs.worker.online;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.WaitUntilState;
import java.net.URI;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** Owns a dedicated tab for the candidate's résumé or profile. */
public final class OnlineResumePortal {
    public static final String LIEPIN_URL = "https://c.liepin.com/resume/getdefaultresume";
    public static final String ZHILIAN_URL = "https://i.zhaopin.com/resume";
    public static final String JOB51_URL = "https://www.51job.com/resume/center?lang=c";
    private static final Pattern CHALLENGE = Pattern.compile(
            "^(安全验证|请完成验证|请进行安全验证|访问受限|访问异常|人机验证|Security verification|Quick security check)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern LOGIN = Pattern.compile(
            "^(登录/注册|登录 / 注册|登录或注册|扫码登录|请先登录|立即登录|登入|Sign in)$", Pattern.CASE_INSENSITIVE);

    public record Connection(String status, String message) {}

    private final String platform;
    private final String name;
    private final String entry;
    private final String domain;
    private final Page page;

    public OnlineResumePortal(String platform, String name, String entry, Page page) {
        this.platform = platform;
        this.name = name;
        this.entry = entry;
        this.page = page;
        domain = switch (platform) {
            case "liepin" -> "liepin.com";
            case "zhilian" -> "zhaopin.com";
            case "51job" -> "51job.com";
            default -> throw new IllegalArgumentException("Unknown résumé portal");
        };
    }

    public boolean closed() { return page.isClosed(); }
    public Page page() { return page; }

    public Connection open() {
        try {
            if ("about:blank".equals(page.url()) || page.url().startsWith("chrome-error:")
                    || isHomepage(page.url())) {
                page.navigate(entry, new Page.NavigateOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(13000));
            }
        } catch (PlaywrightException error) {
            if (!withinPortal(page.url())) return new Connection("unavailable", name + "入口暂未能打开，请重试。");
        }
        page.bringToFront();
        return inspect();
    }

    public Connection inspect() {
        if (!withinPortal(page.url())) {
            return new Connection("external_page", "请在已打开的浏览器完成网站登录，再回到 " + name + " 的个人简历或档案。");
        }
        URI address = URI.create(page.url());
        String route = Optional.ofNullable(address.getPath()).orElse("").toLowerCase(Locale.ROOT);
        if (route.contains("checkpoint") || route.contains("captcha") || route.contains("security-check")
                || route.contains("two-factor") || visibleText(CHALLENGE)) {
            return new Connection("verification_required", name + "要求验证，请在浏览器完成验证后重新检查。");
        }
        if (platform.equals("zhilian") && route.equals("/scan")) {
            return new Connection("login_required", "请在已打开的智联扫码页完成扫码，再重新检查。");
        }
        if (route.contains("/login") || route.contains("authwall") || route.contains("/signin")
                || address.getHost().equals("passport.zhaopin.com") || visibleText(LOGIN)) {
            return new Connection("login_required", "请在已打开的浏览器登录 " + name + "，再重新检查。");
        }
        return switch (platform) {
            case "51job" -> route.startsWith("/resume/center")
                    ? new Connection("resume_open", "已打开简历中心。请选择要核对的在线简历。")
                    : new Connection("needs_navigation", "请从 51job 个人菜单进入「简历中心」。");
            case "liepin" -> route.startsWith("/resume/")
                    ? new Connection("editor_unverified", "已到达猎聘简历入口。登录后的经历栏目待核实。")
                    : new Connection("needs_navigation", "请从猎聘个人菜单进入「我的简历」。");
            case "zhilian" -> route.startsWith("/resume")
                    ? new Connection("editor_unverified", "已到达智联的简历页。登录后的经历栏目待核实。")
                    : new Connection("needs_navigation", "请从智联个人菜单进入「我的简历」。");
            default -> throw new IllegalStateException("Unknown résumé portal");
        };
    }

    private boolean isHomepage(String url) {
        if (!withinPortal(url)) return false;
        URI address = URI.create(url);
        return address.getHost().equals("www." + domain) && (address.getPath().equals("/") || address.getPath().isEmpty());
    }

    private boolean visibleText(Pattern text) {
        return page.getByText(text).filter(new Locator.FilterOptions().setVisible(true)).count() > 0;
    }

    private boolean withinPortal(String url) {
        URI address = URI.create(url);
        String host = address.getHost();
        return "https".equals(address.getScheme()) && host != null && (host.equals(domain) || host.endsWith("." + domain));
    }
}
