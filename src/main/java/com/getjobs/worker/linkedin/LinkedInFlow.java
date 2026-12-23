package com.getjobs.worker.linkedin;

import com.microsoft.playwright.*;
import com.microsoft.playwright.options.AriaRole;
import java.nio.file.Path;
import java.net.URI;
import java.util.*;
import java.util.regex.*;

/** Original semantic-locator implementation. CSS locators also traverse open Shadow DOM. */
public final class LinkedInFlow {
    public record Job(String id, String title) {
        public String url() { return "https://www.linkedin.com/jobs/view/" + id + "/"; }
    }
    public record Question(String label, String type, List<String> options) {}
    public record Step(String state, String message, List<Question> questions) {
        static Step of(String state, String message) { return new Step(state, message, List.of()); }
    }
    private final Page page;
    private static final Pattern APPLY = Pattern.compile("^(Easy Apply|简易申请|快捷申请|轻松申请)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern NEXT = Pattern.compile("^(Next|Review|Continue|下一步|继续|检查|审核)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern SUBMIT = Pattern.compile("^(Submit application|Send application|提交申请|发送申请)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern SENT = Pattern.compile("(Application (sent|submitted)|Your application was sent|申请已(发送|提交)|已(发送|提交)申请)", Pattern.CASE_INSENSITIVE);

    public LinkedInFlow(Page page) { this.page = page; }

    public String blocker() {
        String url = page.url().toLowerCase(Locale.ROOT);
        String host = Objects.toString(URI.create(url).getHost(), "");
        if (!host.equals("www.linkedin.com") && !host.equals("linkedin.com")) return "浏览器已离开领英，请返回领英后重新开始";
        if (url.contains("/checkpoint/") || url.contains("/challenge/")) return "领英要求安全验证，请在浏览器手动处理后重新开始";
        if (url.contains("/login") || url.contains("/uas/login") || visible(page.locator("input[name='session_password']")))
            return "领英登录已失效，请手动登录后检查登录状态";
        if (visible(page.locator("iframe[src*='captcha'], iframe[title*='CAPTCHA'], [data-test-id='captcha']")))
            return "领英出现验证码，请手动处理后重新开始";
        Locator notices = page.locator("[role='alert'], [role='dialog']");
        if (visible(notices.filter(new Locator.FilterOptions().setHasText(Pattern.compile(
                "(daily|today|24 hours).*(application limit|limit.*appl)|application limit.*(daily|today)|今日.*申请.*上限|申请.*已达.*上限|temporarily restricted|account.*restricted|账号.*限制", Pattern.CASE_INSENSITIVE)))))
            return "领英提示申请额度或账号限制，请等待平台条件恢复";
        return null;
    }

    public boolean loggedIn() {
        return blocker() == null && visible(page.locator("nav a[href*='/feed'], nav a[href*='/mynetwork'], a[href*='/in/'][data-control-name], .global-nav, [data-test-id='primary-nav']"));
    }

    public List<Job> jobs() {
        Map<String, Job> found = new LinkedHashMap<>();
        Locator links = page.locator("a[href*='/jobs/view/'], [data-job-id], [data-occludable-job-id]");
        for (int i = 0; i < Math.min(links.count(), 300); i++) {
            Locator link = links.nth(i);
            String href = link.getAttribute("href"), id = link.getAttribute("data-job-id");
            if (id == null) id = link.getAttribute("data-occludable-job-id");
            if (id == null && href != null) {
                Matcher match = Pattern.compile("/jobs/view/(\\d+)").matcher(href);
                if (match.find()) id = match.group(1);
            }
            if (id == null || !id.matches("\\d{1,20}")) continue;
            String title = link.innerText().replaceAll("\\s+", " ").trim();
            if (title.length() > 180) title = title.substring(0, 180);
            if (!found.containsKey(id) || found.get(id).title().isBlank()) found.put(id, new Job(id, title.isBlank() ? "领英岗位 " + id : title));
        }
        return List.copyOf(found.values());
    }

    public Step open(Runnable guard) {
        guard.run();
        String blocked = blocker();
        if (blocked != null) return Step.of("blocked", blocked);
        if (visible(page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(Pattern.compile("^(Applied|已申请)$", Pattern.CASE_INSENSITIVE)))))
            return Step.of("already_applied", "领英显示已申请");
        Locator button = firstVisible(page.locator("button.jobs-apply-button, button[aria-label*='Easy Apply'], button[aria-label^='LinkedIn Apply to'], [role='button'][aria-label^='LinkedIn Apply to'], a[href*='openSDUIApplyFlow=true']"));
        if (button == null) button = firstVisible(page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(APPLY)));
        if (button == null) return Step.of("external", "未找到站内 Easy Apply，请在领英手动申请");
        // A legacy .jobs-apply-button can also be an employer-site Apply button.
        String name = button.innerText() + " " + Objects.toString(button.getAttribute("aria-label"), "");
        if (!Pattern.compile("Easy Apply|简易申请|快捷申请|轻松申请|LinkedIn Apply to", Pattern.CASE_INSENSITIVE).matcher(name).find()
                && !Objects.toString(button.getAttribute("href"), "").contains("openSDUIApplyFlow=true"))
            return Step.of("external", "企业官网申请，已跳过");
        guard.run(); button.click();
        for (int i = 0; i < 20; i++) {
            guard.run();
            if (dialog() != null) return Step.of("opened", "已打开申请表");
            blocked = blocker();
            if (blocked != null) return Step.of("blocked", blocked);
            page.waitForTimeout(250);
        }
        return Step.of("unsupported", "申请表未打开，请在浏览器检查页面");
    }

    public Step advance(Map<String, String> answers, Path resume, Runnable guard) {
        for (int step = 0; step < 15; step++) {
            guard.run();
            String blocked = blocker();
            if (blocked != null) return Step.of("blocked", blocked);
            Locator modal = dialog();
            if (modal == null) return Step.of("unsupported", "申请表已关闭，请检查浏览器后重新开始");
            List<Question> missing = fill(modal, answers, resume, guard);
            if (!missing.isEmpty()) return new Step("questions", "请补充以下真实答案，再继续当前申请", missing);
            if (firstVisible(modal.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName(SUBMIT))) != null)
                return Step.of("ready", "申请表已填写完整，等待提交");
            Locator next = firstVisible(modal.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName(NEXT)));
            if (next == null || !next.isEnabled()) return Step.of("unsupported", "未识别下一步操作，请在浏览器检查申请表");
            String before = modal.innerText();
            guard.run(); next.click();
            boolean changed = false;
            for (int retry = 0; retry < 12; retry++) {
                page.waitForTimeout(250); guard.run();
                Locator current = dialog();
                if (current == null || !before.equals(current.innerText())) { changed = true; break; }
            }
            if (!changed) return Step.of("unsupported", "申请表未进入下一步，请检查必填项或页面提示");
        }
        return Step.of("unsupported", "申请步骤较多，已暂停，请在浏览器检查后处理");
    }

    /** Re-check the last form immediately before recording intent and clicking Submit. */
    public Step submit(Map<String, String> answers, Path resume, Runnable guard, Runnable beforeClick) {
        guard.run();
        String blocked = blocker();
        if (blocked != null) return Step.of("blocked", blocked);
        Locator modal = dialog();
        if (modal == null) return Step.of("unsupported", "待提交表单已关闭");
        List<Question> missing = fill(modal, answers, resume, guard);
        if (!missing.isEmpty()) return new Step("questions", "表单发生变化，请补充答案后重新确认", missing);
        Locator submit = firstVisible(modal.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName(SUBMIT)));
        if (submit == null || !submit.isEnabled() || confirmation()) return Step.of("unsupported", "提交页面发生变化，请手动检查");
        guard.run(); beforeClick.run();
        // After this point even a timeout is ambiguous; the caller must never automatically retry.
        try {
            submit.click();
            for (int i = 0; i < 48; i++) {
                if (confirmation()) return Step.of("submitted", "已观察到领英申请发送成功提示");
                blocked = blocker();
                if (blocked != null) return Step.of("submit_unconfirmed", blocked);
                page.waitForTimeout(250);
            }
        } catch (PlaywrightException ignored) { /* Keep the persisted submission intent for reconciliation. */ }
        return Step.of("submit_unconfirmed", "已点击提交，但未观察到成功提示；请在领英核实，核实前暂停自动投递");
    }

    private boolean confirmation() {
        return visible(page.locator("[role='dialog'] h1, [role='dialog'] h2, [role='dialog'] h3, [role='alert'], .artdeco-modal__header").filter(new Locator.FilterOptions().setHasText(SENT)));
    }

    @SuppressWarnings("unchecked")
    private List<Question> fill(Locator modal, Map<String, String> answers, Path resume, Runnable guard) {
        List<Map<String, Object>> fields = (List<Map<String, Object>>) modal.evaluate("""
            root => {
              const all = (node, selector) => [...node.querySelectorAll(selector), ...[...node.querySelectorAll('*')].filter(e=>e.shadowRoot).flatMap(e=>all(e.shadowRoot,selector))];
              const shown = e => !!(e.getClientRects().length && getComputedStyle(e).visibility !== 'hidden');
              const text = e => {
                if (!e) return '';
                const copy=e.cloneNode(true);
                copy.querySelectorAll?.('input,select,textarea,button,[role="combobox"]').forEach(control=>control.remove());
                return (copy.textContent || '').replace(/\\s+/g,' ').trim();
              };
              const label = e => {
                const scope = e.getRootNode();
                const ids = (e.getAttribute('aria-labelledby') || '').split(/\\s+/).filter(Boolean);
                const aria = ids.map(id => text(scope.getElementById?.(id))).join(' ').trim();
                return aria || e.getAttribute('aria-label') || [...(e.labels || [])].map(text).join(' ') || e.getAttribute('placeholder') || '';
              };
              const result = [], radios = new Set();
              all(root,'input, select, textarea, [role="combobox"]').forEach((e,i) => {
                const type = (e.type || e.getAttribute('role') || e.tagName).toLowerCase();
                if (['hidden','submit','button','reset'].includes(type) || e.disabled || e.readOnly || (type!=='file' && !shown(e))) return;
                let question = label(e), options=[], filled = false;
                e.setAttribute('data-getjobs-field',String(i));
                const required = e.required || e.getAttribute('aria-required')==='true';
                if (type === 'radio') {
                  const group = e.closest('fieldset, [role="radiogroup"]');
                  const key = e.name || group || e;
                  if (radios.has(key)) return; radios.add(key);
                  const peers = all(group || root,'input[type="radio"]').filter(r=>e.name ? r.name===e.name : r.closest('fieldset,[role="radiogroup"]')===group);
                  question = text(group?.querySelector('legend')) || (group && label(group)) || '';
                  options = peers.map(r=>label(r) || r.value); filled = peers.some(r=>r.checked);
                  peers.forEach((r,n)=>r.setAttribute('data-getjobs-option',i+'-'+n));
                } else if (type === 'checkbox') {
                  filled = e.checked;
                  options = ['Yes','No'];
                } else if (type === 'select-one') {
                  options=[...e.options].filter(o=>o.value && !o.disabled).map(o=>o.label.trim());
                  const selected=e.selectedOptions[0];
                  filled=!!e.value && !!selected && !/^(select|choose|请选择|选择)(\\b|\\s|$)/i.test(selected.label.trim());
                } else if (type === 'file') {
                  filled = !!e.files?.length;
                } else filled=!!e.value?.trim();
                const optional = /\\boptional\\b|选填|可选/i.test(question) && !required;
                result.push({id:String(i),label:question,type,options,filled,required,optional,invalid:e.getAttribute('aria-invalid')==='true' || (e.willValidate && !e.validity.valid)});
              });
              return result;
            }
            """);
        List<Question> missing = new ArrayList<>();
        for (Map<String, Object> field : fields) {
            guard.run();
            String id = (String) field.get("id"), label = (String) field.get("label"), type = (String) field.get("type");
            List<String> options = (List<String>) field.get("options");
            Locator control = modal.locator("[data-getjobs-field='" + id + "']");
            String key = LinkedInStore.normalize(label), answer = answers.get(key);
            boolean filled = Boolean.TRUE.equals(field.get("filled")), required = Boolean.TRUE.equals(field.get("required"));
            if (type.equals("checkbox") && key.matches(".*(follow.*company|关注.*公司).*")) {
                if (filled) control.uncheck();
                continue;
            }
            if (type.equals("file")) {
                if (resume != null && key.matches(".*(resume|résumé|curriculum vitae|\\bcv\\b|简历).*")) {
                    if (!sameResume(control,resume)) { control.setInputFiles(resume); page.waitForTimeout(500); }
                    continue;
                }
            }
            if (filled && answer == null && !Boolean.TRUE.equals(field.get("invalid"))) continue;
            if (!type.equals("file") && answer != null && !label.isBlank()) {
                try {
                    if (type.equals("select-one") || type.equals("radio")) {
                        int choice = -1;
                        for (int i = 0; i < options.size(); i++) if (LinkedInStore.normalize(options.get(i)).equals(LinkedInStore.normalize(answer))) { choice = i; break; }
                        if (choice >= 0) {
                            if (type.equals("radio")) modal.locator("[data-getjobs-option='" + id + "-" + choice + "']").check();
                            else control.selectOption(new com.microsoft.playwright.options.SelectOption().setLabel(options.get(choice)));
                            continue;
                        }
                    } else if (type.equals("checkbox")) {
                        if (Set.of("yes", "true", "是", "同意").contains(LinkedInStore.normalize(answer))) { control.check(); continue; }
                        if (!required && Set.of("no", "false", "否", "不同意").contains(LinkedInStore.normalize(answer))) { control.uncheck(); continue; }
                    } else if (!type.equals("combobox")) {
                        control.fill(answer);
                        if (Boolean.TRUE.equals(control.evaluate("e => !e.validity || e.validity.valid"))) continue;
                    }
                } catch (PlaywrightException ignored) { /* Show the exact question; no guessed fallback. */ }
            }
            if (Boolean.TRUE.equals(field.get("optional")) || type.equals("checkbox") && !required && answer == null) continue;
            missing.add(new Question(label.isBlank() ? "未识别标签的字段（请在浏览器手动填写）" : label, type, options));
        }
        return missing;
    }

    /** Existing browser files can share a name and size with an older resume. Compare their bytes. */
    private boolean sameResume(Locator control,Path resume){
        try{
            String expected=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(java.nio.file.Files.readAllBytes(resume)));
            Object actual=control.evaluate("""
                async el => {
                  const file=el.files?.[0];
                  if(!file || !globalThis.crypto?.subtle)return '';
                  const hash=await crypto.subtle.digest('SHA-256',await file.arrayBuffer());
                  return [...new Uint8Array(hash)].map(b=>b.toString(16).padStart(2,'0')).join('');
                }
                """);
            return expected.equals(actual);
        }catch(java.io.IOException|java.security.NoSuchAlgorithmException e){throw new IllegalStateException("无法核对当前申请简历",e);}
    }

    private Locator dialog() { return firstVisible(page.locator("[role='dialog'], .jobs-easy-apply-modal")); }
    private static boolean visible(Locator locator) { return firstVisible(locator) != null; }
    private static Locator firstVisible(Locator locator) {
        for (int i = 0; i < locator.count(); i++) if (locator.nth(i).isVisible()) return locator.nth(i);
        return null;
    }
}
