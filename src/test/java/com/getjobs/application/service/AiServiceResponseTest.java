package com.getjobs.application.service;

import com.sun.net.httpserver.HttpServer;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiServiceResponseTest {
    @Test void readinessChecksOnlyLocalConfiguration() {
        ConfigService config = mock(ConfigService.class);
        AiService ai = new AiService(config, null);
        when(config.getAiConfigs()).thenThrow(new IllegalStateException("missing"));
        assertFalse(ai.isConfigured());
        doReturn(Map.of("BASE_URL", "https://example.invalid/v1", "API_KEY", "fixture", "MODEL", "generic")).when(config).getAiConfigs();
        assertTrue(ai.isConfigured());
        doReturn(Map.of("BASE_URL", "", "API_KEY", "fixture", "MODEL", "generic")).when(config).getAiConfigs();
        assertFalse(ai.isConfigured());
    }
    @Test void extractsFinalTextFromResponsesAndChatAndRejectsPartialRefusalAndEmptyBodies() {
        assertEquals("完整正文", AiService.responseText(new JSONObject("""
                {"status":"completed","output":[{"type":"reasoning","summary":[]},
                {"type":"message","phase":"commentary","content":[{"type":"output_text","text":"进度消息"}]},
                {"type":"message","role":"assistant","status":"completed","content":[{"type":"output_text","text":"完整"},{"type":"output_text","text":"正文"}]}]}
                """)));
        assertEquals("正文", AiService.responseText(new JSONObject("{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\"正文\",\"refusal\":null}}]}")));
        assertThrows(IllegalStateException.class, () -> AiService.responseText(new JSONObject("{\"status\":\"incomplete\",\"output_text\":\"半截正文\"}")));
        assertThrows(IllegalStateException.class, () -> AiService.responseText(new JSONObject("{\"choices\":[{\"finish_reason\":\"length\",\"message\":{\"content\":\"半截正文\"}}]}")));
        assertThrows(IllegalStateException.class, () -> AiService.responseText(new JSONObject("{\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"refusal\",\"refusal\":\"拒答\"}]}]}")));
        assertThrows(IllegalStateException.class, () -> AiService.responseText(new JSONObject("{\"error\":{\"message\":\"失败\"},\"output_text\":\"无效\"}")));
        assertThrows(IllegalStateException.class, () -> AiService.responseText(new JSONObject("{}")));
        assertThrows(IllegalStateException.class, () -> AiService.responseText(new JSONObject("{\"base_resp\":{\"status_code\":1008},\"choices\":[{\"message\":{\"content\":\"无效正文\"}}]}")));
    }

    @Test void callsRealLocalHttpTransportForBothApiShapesWithoutExternalCredentials() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/responses", exchange -> {
            JSONObject input = new JSONObject(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            assertEquals("测试", input.getString("input"));
            byte[] bytes = "{\"status\":\"completed\",\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"Responses 正文\"}]}]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
        });
        server.createContext("/v1/chat/completions", exchange -> {
            JSONObject input = new JSONObject(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (input.getString("model").equals("MiniMax-M3")) {
                assertTrue(input.getBoolean("reasoning_split"));
                assertFalse(input.has("temperature"));
                assertEquals("测试", input.getJSONArray("messages").getJSONObject(0).getString("content"));
            } else {
                assertFalse(input.has("reasoning_split"));
            }
            byte[] bytes = "{\"base_resp\":{\"status_code\":0},\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"reasoning_content\":\"内部思考\",\"content\":\"Chat 正文\"}}]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
        });
        server.start();
        try {
            ConfigService config = mock(ConfigService.class);
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            when(config.getAiConfigs()).thenReturn(Map.of("BASE_URL", url, "API_KEY", "fixture-key", "MODEL", "o3"));
            AiService ai = new AiService(config, null);
            assertEquals("Responses 正文", ai.sendRequest("测试"));
            when(config.getAiConfigs()).thenReturn(Map.of("BASE_URL", url, "API_KEY", "fixture-key", "MODEL", "fixture-chat"));
            assertEquals("Chat 正文", ai.sendRequest("测试"));
            when(config.getAiConfigs()).thenReturn(Map.of("BASE_URL", url + "/v1", "API_KEY", "fixture-key", "MODEL", "MiniMax-M3"));
            assertEquals("Chat 正文", ai.sendRequest("测试"));
        } finally { server.stop(0); }
    }
}
