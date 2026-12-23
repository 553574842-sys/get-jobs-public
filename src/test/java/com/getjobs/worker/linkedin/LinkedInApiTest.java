package com.getjobs.worker.linkedin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.getjobs.application.controller.LinkedInController;
import org.apache.pdfbox.pdmodel.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.time.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class LinkedInApiTest {
    @TempDir Path directory;
    @Test void validatesConfigurationUploadsPdfAndRejectsRemoteOriginsWithoutOpeningBrowser() throws Exception {
        var source = new SQLiteDataSource(); source.setUrl("jdbc:sqlite:" + directory.resolve("jobs.db"));
        var store = new LinkedInStore(source, new ObjectMapper(), directory, Clock.system(ZoneId.of("Asia/Shanghai")));
        var worker = new LinkedInJobService(store);
        try {
            var mvc = MockMvcBuilders.standaloneSetup(new LinkedInController(store, worker)).build();
            mvc.perform(get("/api/linkedin/status")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.isRunning").value(false)).andExpect(jsonPath("$.dailySuccessfulCount").value(0));
            mvc.perform(get("/api/linkedin/config").header("Origin", "https://example.test")).andExpect(status().isForbidden());
            mvc.perform(put("/api/linkedin/config").header("Origin", "http://127.0.0.1:19527").contentType("application/json")
                    .content("{\"keywords\":\"AI PM\",\"location\":\"London\",\"dailyLimit\":2,\"autoSubmit\":false,\"answers\":{}}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.keywords").value("AI PM"));
            mvc.perform(post("/api/linkedin/start")).andExpect(status().isBadRequest());
            mvc.perform(multipart("/api/linkedin/resume-file").file(new MockMultipartFile("file", "bad.pdf", "application/pdf", new byte[]{1, 2, 3})))
                    .andExpect(status().isBadRequest());
            byte[] pdf;
            try (var document = new PDDocument(); var output = new ByteArrayOutputStream()) {
                document.addPage(new PDPage()); document.save(output); pdf = output.toByteArray();
            }
            mvc.perform(multipart("/api/linkedin/resume-file").file(new MockMultipartFile("file", "../resume.pdf", "application/pdf", pdf)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.ready").value(true));
            mvc.perform(post("/api/linkedin/start")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("请先登录领英并检查登录状态"));
        } finally { worker.close(); }
    }
}
