package com.getjobs.application.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.getjobs.worker.service.JobPlatformService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.mock.web.*;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DeliveryStartGuardTest {
    @ParameterizedTest @ValueSource(strings={"boss","liepin","51job","zhilian"})
    void doesNotAcknowledgeARejectedRecoveredTaskAsStarted(String platform)throws Exception{
        var service=mock(JobPlatformService.class);when(service.getPlatformName()).thenReturn(platform);when(service.getStatus()).thenReturn(Map.of("recovered",true,"phase","blocked","message","需要核对上次申请"));
        var beans=new DefaultListableBeanFactory();beans.registerSingleton("platform",service);var guard=new DeliveryStartGuard(beans.getBeanProvider(JobPlatformService.class),new ObjectMapper());
        var request=new MockHttpServletRequest("POST","/api/"+platform+"/start");var response=new MockHttpServletResponse();
        assertFalse(guard.preHandle(request,response,null));assertEquals(409,response.getStatus());assertTrue(response.getContentAsString().contains("checkpoint_review_required"));verify(service,never()).executeDelivery(any());
        when(service.getStatus()).thenReturn(Map.of("recovered",false,"phase","stopped"));assertTrue(guard.preHandle(request,new MockHttpServletResponse(),null));
    }
}
