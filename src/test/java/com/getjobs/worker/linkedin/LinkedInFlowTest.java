package com.getjobs.worker.linkedin;

import com.microsoft.playwright.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

/** All LinkedIn URLs are intercepted; these tests never access LinkedIn or send an application. */
@EnabledIfEnvironmentVariable(named="GETJOBS_BROWSER_TEST", matches="1")
class LinkedInFlowTest {
    @TempDir Path directory;
    private Playwright playwright;
    private Browser browser;
    private Page page;
    @BeforeEach void open() {
        System.setProperty("playwright.cli.dir", Path.of("build/patchright-driver").toAbsolutePath().toString());
        playwright = Playwright.create();
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setChannel("chrome").setHeadless(true));
        page = browser.newPage(); page.setDefaultTimeout(2000);
        page.route("**/*", route -> route.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody("<html><body></body></html>")));
        page.navigate("https://www.linkedin.com/jobs/view/100/");
    }
    @AfterEach void close() { if (browser != null) browser.close(); if (playwright != null) playwright.close(); }

    @Test void fillsLegacyMultiStepFormPausesForUnknownAnswersAndConfirmsSuccess() throws Exception {
        Path resume = Files.writeString(directory.resolve("resume.pdf"), "%PDF-fixture");
        page.setContent("""
            <button class="jobs-apply-button" onclick="document.querySelector('[role=dialog]').hidden=false">Easy Apply</button>
            <div role="dialog" hidden><h2>Contact info</h2>
              <label>Email<input type="email" value="person@example.test" required></label>
              <label>Resume<input type="file" accept=".pdf"></label>
              <button onclick="this.parentNode.innerHTML=document.querySelector('template').innerHTML">Next</button>
            </div>
            <template><h2>Additional questions</h2>
              <fieldset><legend>Are you authorized to work here? *</legend>
                <label><input type="radio" name="authorization" value="yes" required>Yes</label>
                <label><input type="radio" name="authorization" value="no">No</label>
              </fieldset>
              <label>Years using LLMs<input type="number" min="0" required></label>
              <label>Preferred work mode<select required><option value="">Select an option</option><option value="hybrid">Hybrid</option><option value="remote">Remote</option></select></label>
              <label><input type="checkbox" checked>Follow this company</label>
              <button onclick="document.querySelector('[role=dialog]').innerHTML='<h2>Application sent</h2>'">Submit application</button>
            </template>
            """);
        var flow = new LinkedInFlow(page);
        assertEquals("opened", flow.open(() -> {}).state());
        var paused = flow.advance(Map.of(), resume, () -> {});
        assertEquals("questions", paused.state());
        assertEquals(3, paused.questions().size());
        assertFalse(page.locator("input[type=radio]").first().isChecked());
        Map<String, String> answers = Map.of("are you authorized to work here?", "No", "years using llms", "2", "preferred work mode", "Hybrid");
        var ready = flow.advance(answers, resume, () -> {});
        assertEquals("ready", ready.state(), ready.questions().toString());
        assertTrue(page.locator("input[value=no]").isChecked());
        assertFalse(page.locator("input[type=checkbox]").isChecked());
        AtomicInteger intents = new AtomicInteger();
        var result = flow.submit(answers, resume, () -> {}, intents::incrementAndGet);
        assertEquals("submitted", result.state());
        assertEquals(1, intents.get());
    }

    @Test void supportsOpenShadowDomAndDoesNotTreatClickAsSuccess() {
        page.setContent("""
            <div id="sdui"></div><script>
            const shadow=document.querySelector('#sdui').attachShadow({mode:'open'});
            shadow.innerHTML=`<a href="/jobs/view/200/">Shadow job</a><button aria-label="LinkedIn Apply to Shadow job">Easy Apply</button>
              <div role="dialog" hidden><h2>Review</h2><button id="send">Submit application</button></div>`;
            shadow.querySelector('[aria-label]').onclick=()=>shadow.querySelector('[role=dialog]').hidden=false;
            shadow.querySelector('#send').onclick=()=>window.sendClicks=(window.sendClicks||0)+1;
            </script>
            """);
        var flow = new LinkedInFlow(page);
        assertEquals("200", flow.jobs().getFirst().id());
        assertEquals("opened", flow.open(() -> {}).state());
        assertEquals("ready", flow.advance(Map.of(), null, () -> {}).state());
        assertEquals("submit_unconfirmed", flow.submit(Map.of(), null, () -> {}, () -> {}).state());
        assertEquals(1, ((Number) page.evaluate("window.sendClicks")).intValue());
    }

    @Test void skipsExternalApplyAndHonorsFinalStopGuard() {
        page.setContent("<button class='jobs-apply-button' onclick='window.clicked=true'>Apply</button>");
        var flow = new LinkedInFlow(page);
        assertEquals("external", flow.open(() -> {}).state());
        assertNull(page.evaluate("window.clicked"));
        page.setContent("<div role='dialog'><h2>Review</h2><button onclick='window.clicked=true'>Submit application</button></div>");
        AtomicInteger guards = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> flow.submit(Map.of(), null,
                () -> { if (guards.incrementAndGet() == 2) throw new IllegalStateException("Stopped"); },
                () -> fail("Stopped submission must not be persisted")));
        assertNull(page.evaluate("window.clicked"));
    }

    @Test void replacesAStaleSelectedResumeAndDoesNotReuploadAnIdenticalOne() throws Exception {
        Path oldDir=Files.createDirectories(directory.resolve("old")),currentDir=Files.createDirectories(directory.resolve("current"));
        Path old=Files.writeString(oldDir.resolve("resume.pdf"),"%PDF-old"),current=Files.writeString(currentDir.resolve("resume.pdf"),"%PDF-new");
        page.setContent("""
            <div role="dialog"><h2>Review</h2><label>Resume<input type="file" required onchange="window.uploads=(window.uploads||0)+1"></label>
            <button onclick="this.parentNode.innerHTML='<h2>Application sent</h2>'">Submit application</button></div>
            """);
        page.locator("input[type=file]").setInputFiles(old);
        page.evaluate("window.uploads=0");
        var flow=new LinkedInFlow(page);
        assertEquals("ready",flow.advance(Map.of(),current,()->{}).state());
        assertEquals("%PDF-new",page.locator("input[type=file]").evaluate("async el=>await el.files[0].text()"));
        assertEquals(1,((Number)page.evaluate("window.uploads")).intValue());
        assertEquals("submitted",flow.submit(Map.of(),current,()->{},()->{}).state());
        assertEquals(1,((Number)page.evaluate("window.uploads")).intValue());
    }
}
