package com.getjobs.worker.linkedin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.playwright.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import java.nio.file.*;
import java.time.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="GETJOBS_BROWSER_TEST", matches="1")
class LinkedInWorkerTest {
    @TempDir Path directory;
    @Test void reviewRequiresSpecificApprovalAndStopsAtPersistentDailyCap() throws Exception {
        var source = new SQLiteDataSource(); source.setUrl("jdbc:sqlite:" + directory.resolve("jobs.db"));
        var store = new LinkedInStore(source, new ObjectMapper(), directory, Clock.system(ZoneId.of("Asia/Shanghai")));
        var config = new LinkedInStore.Settings("AI PM", "London", 1, false, Map.of());
        store.save(config); Files.writeString(store.resumePath(), "%PDF-fixture");
        var worker = new LinkedInJobService(store);
        ExecutorService executor = (ExecutorService) ReflectionTestUtils.getField(worker, "executor");
        try {
            executor.submit(() -> {
                System.setProperty("playwright.cli.dir", Path.of("build/patchright-driver").toAbsolutePath().toString());
                var playwright = Playwright.create();
                var browser = playwright.chromium().launchPersistentContext(directory.resolve("test-profile"),
                        new BrowserType.LaunchPersistentContextOptions().setChannel("chrome").setHeadless(true));
                var page = browser.pages().getFirst();
                // Every request is intercepted. This includes all navigation made by the actual worker.
                page.route("**/*", route -> {
                    String html = route.request().url().contains("/jobs/search/")
                            ? "<nav class='global-nav'>Jobs</nav><a href='/jobs/view/101/'>First job</a><a href='/jobs/view/102/'>Second job</a>"
                            : """
                              <nav class="global-nav">Jobs</nav><button class="jobs-apply-button" onclick="document.querySelector('[role=dialog]').hidden=false">Easy Apply</button>
                              <div role="dialog" hidden><h2>Review</h2><button onclick="this.parentNode.innerHTML='<h2>Application sent</h2>'">Submit application</button></div>
                              """;
                    route.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody(html));
                });
                page.navigate("https://www.linkedin.com/feed/");
                ReflectionTestUtils.setField(worker, "playwright", playwright);
                ReflectionTestUtils.setField(worker, "browser", browser);
                ReflectionTestUtils.setField(worker, "page", page);
            }).get(30, TimeUnit.SECONDS);
            worker.login(true);
            await(() -> !Boolean.TRUE.equals(worker.status().get("isRunning")));
            assertEquals(true, worker.status().get("isLoggedIn"));
            worker.start();
            await(() -> worker.status().get("phase").equals("review"));
            assertEquals(0, store.successfulToday());
            assertThrows(ResponseStatusException.class, worker::start);
            assertThrows(ResponseStatusException.class, () -> worker.confirm("102"));
            assertThrows(ResponseStatusException.class, () -> worker.save(new LinkedInStore.Settings("AI PM", "London", 1, true, Map.of())));
            worker.pause(); await(() -> worker.status().get("phase").equals("paused"));
            worker.resume(); await(() -> worker.status().get("phase").equals("review"));
            worker.confirm("101");
            await(() -> !Boolean.TRUE.equals(worker.status().get("isRunning")));
            assertEquals("completed", worker.status().get("phase"));
            assertEquals(1, store.successfulToday());
            assertEquals(1, store.history().size());
            assertEquals("101", store.history().getFirst().jobId());
            assertThrows(ResponseStatusException.class, worker::start);
        } finally {
            worker.close();
            assertTrue(executor.awaitTermination(30, TimeUnit.SECONDS));
        }
    }
    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) Thread.sleep(100);
        assertTrue(condition.getAsBoolean(), "Worker did not reach expected state");
    }
}
