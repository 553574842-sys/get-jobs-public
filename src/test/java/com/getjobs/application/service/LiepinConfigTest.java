package com.getjobs.application.service;

import com.getjobs.application.entity.LiepinConfigEntity;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class LiepinConfigTest {
    @ParameterizedTest
    @ValueSource(strings = {"[\"ai产品经理\",\"产品经理\"]", "[ai产品经理,产品经理]", "ai产品经理，产品经理"})
    void readsWebJsonAndLegacyKeywordsWithoutLeavingQuoteCharacters(String raw) {
        var entity = new LiepinConfigEntity();
        entity.setKeywords(raw);
        var service = mock(LiepinService.class);
        when(service.getFirstConfig()).thenReturn(entity);
        var config = new ConfigService(null, service, null, null, null).getLiepinConfig();
        assertEquals(List.of("ai产品经理", "产品经理"), config.getKeywords());
    }
}
