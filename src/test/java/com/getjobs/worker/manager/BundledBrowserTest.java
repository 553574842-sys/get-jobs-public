package com.getjobs.worker.manager;

import com.microsoft.playwright.BrowserType;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class BundledBrowserTest {
    @TempDir Path directory;

    @Test
    void usesBundledBrowserWhenProvidedAndKeepsSystemChromeOtherwise() throws Exception {
        var options = new BrowserType.LaunchPersistentContextOptions().setChannel("chrome");
        PlaywrightManager.configureBundledBrowser(options, null);
        assertEquals("chrome", options.channel);
        assertNull(options.executablePath);
        Path executable = Files.createFile(directory.resolve("Browser With Spaces"));
        PlaywrightManager.configureBundledBrowser(options, executable.toString());
        assertNull(options.channel);
        assertEquals(executable.toAbsolutePath(), options.executablePath);
        assertThrows(IllegalStateException.class, () -> PlaywrightManager.configureBundledBrowser(
                options, directory.resolve("missing").toString()));
    }
}
