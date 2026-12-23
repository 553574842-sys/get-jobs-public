package com.getjobs.worker.boss;

import com.getjobs.worker.utils.PlaywrightUtil;
import com.microsoft.playwright.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BossTextReceiptTest {
    @ParameterizedTest
    @CsvSource({"0,1,送达,false,true", "0,1,已读,false,true", "0,1,发送中,false,false",
            "1,1,送达,false,false", "0,1,发送失败,true,false", "0,1,送达,true,false", "0,0,送达,false,false"})
    void countsOnlyNewMessagesWithSuccessfulReceipt(int before, int after, String status, boolean failed, boolean expected) {
        Boss boss = new Boss(null, null, null);
        Page page = mock(Page.class);
        Frame frame = mock(Frame.class);
        JSHandle snapshot = mock(JSHandle.class);
        when(page.frames()).thenReturn(List.of(frame));
        when(frame.waitForFunction(anyString(), any(), any(Frame.WaitForFunctionOptions.class))).thenReturn(snapshot);
        when(snapshot.jsonValue()).thenReturn(Map.of("rootFound", true, "count", after, "status", status, "failed", failed));
        try (var ignored = mockStatic(PlaywrightUtil.class)) {
            assertEquals(expected, (boolean) ReflectionTestUtils.invokeMethod(boss, "waitForTextMessageSent", page, "hello", before));
        }
    }
}
