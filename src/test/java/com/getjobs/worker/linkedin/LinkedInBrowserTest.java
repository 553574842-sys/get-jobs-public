package com.getjobs.worker.linkedin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.getjobs.application.controller.LinkedInController;
import org.apache.pdfbox.pdmodel.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.*;
import javax.sql.DataSource;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="GETJOBS_TEST_LINKEDIN_UI", matches="1")
class LinkedInBrowserTest {
    @TempDir Path directory;
    @Configuration(proxyBeanMethods=false)
    @EnableAutoConfiguration
    @Import({LinkedInController.class, LinkedInStore.class, LinkedInJobService.class})
    static class App {
        @Bean DataSource dataSource(@Value("${linkedin.test.database}") String path) {
            var source = new SQLiteDataSource(); source.setUrl("jdbc:sqlite:" + path); return source;
        }
    }
    @Test void configUploadReconciliationAndResponsiveUi() throws Exception {
        Path pdf = directory.resolve("fixture.pdf");
        try (var document = new PDDocument()) { document.addPage(new PDPage()); document.save(pdf.toFile()); }
        try (var context = new SpringApplicationBuilder(App.class).web(WebApplicationType.SERVLET).run(
                "--server.port=0", "--server.address=127.0.0.1", "--spring.main.banner-mode=off", "--logging.level.root=WARN",
                "--logging.file.name=build/linkedin-ui-server.log", "--linkedin.test.database=" + directory.resolve("jobs.db"),
                "--getjobs.linkedin.directory=" + directory.resolve("linkedin"))) {
            context.getBean(LinkedInStore.class).record("9", "示例待核实申请", "https://www.linkedin.com/jobs/view/9/", "submit_unconfirmed", "请在领英核实");
            int port = ((ServletWebServerApplicationContext) context).getWebServer().getPort();
            Process process = new ProcessBuilder("node", "src/test/scripts/linkedin-smoke.cjs", Integer.toString(port), pdf.toString())
                    .redirectErrorStream(true).redirectOutput(Path.of("build/linkedin-ui.log").toFile()).start();
            assertTrue(process.waitFor(90, TimeUnit.SECONDS), "See build/linkedin-ui.log");
            assertEquals(0, process.exitValue(), "See build/linkedin-ui.log");
        }
    }
}
