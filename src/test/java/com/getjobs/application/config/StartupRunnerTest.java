package com.getjobs.application.config;

import com.getjobs.worker.manager.PlaywrightManager;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StartupRunnerTest {
    @Test void aTemporaryBrowserFailureDoesNotAbortTheManagementServiceStartup() {
        var manager = mock(PlaywrightManager.class);
        doThrow(new RuntimeException("browser connection closed")).when(manager).init();
        var runner = new StartupRunner();
        ReflectionTestUtils.setField(runner, "playwrightManager", manager);
        ReflectionTestUtils.setField(runner, "initializePlaywrightOnStartup", true);
        ReflectionTestUtils.setField(runner, "openBrowserOnStartup", false);
        assertDoesNotThrow(() -> runner.run(new DefaultApplicationArguments()));
        verify(manager).init();
    }

    @Test void webServerModeCanStartWithoutOpeningARecruitingBrowser() {
        var manager = mock(PlaywrightManager.class);
        var runner = new StartupRunner();
        ReflectionTestUtils.setField(runner, "playwrightManager", manager);
        ReflectionTestUtils.setField(runner, "initializePlaywrightOnStartup", false);
        ReflectionTestUtils.setField(runner, "openBrowserOnStartup", false);
        assertDoesNotThrow(() -> runner.run(new DefaultApplicationArguments()));
        verifyNoInteractions(manager);
    }
}
