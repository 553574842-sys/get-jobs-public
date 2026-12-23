package com.getjobs.worker.service;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DeliveryRecoveryCoordinatorTest {
    @Test void onlyALoggedInSafeCheckpointCanBeClaimedAndNoNewTaskIsStarted()throws Exception{
        var beans=new DefaultListableBeanFactory();JobPlatformService ready=mock(JobPlatformService.class),loggedOut=mock(JobPlatformService.class),uncertain=mock(JobPlatformService.class);
        when(ready.getPlatformName()).thenReturn("51job");when(ready.getStatus()).thenReturn(Map.of("resumeAvailable",true,"isLoggedIn",true));
        when(loggedOut.getPlatformName()).thenReturn("liepin");when(loggedOut.getStatus()).thenReturn(Map.of("resumeAvailable",true,"isLoggedIn",false));
        when(uncertain.getPlatformName()).thenReturn("boss");when(uncertain.getStatus()).thenReturn(Map.of("resumeAvailable",false,"isLoggedIn",true));
        beans.registerSingleton("ready",ready);beans.registerSingleton("loggedOut",loggedOut);beans.registerSingleton("uncertain",uncertain);
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        doAnswer(call->{entered.countDown();release.await(3,TimeUnit.SECONDS);return null;}).when(ready).resumeRecoveredDelivery(any());
        var recovery=new DeliveryRecoveryCoordinator(beans.getBeanProvider(JobPlatformService.class));
        try{recovery.recover();assertTrue(entered.await(2,TimeUnit.SECONDS));recovery.recover();verify(ready,times(1)).resumeRecoveredDelivery(any());verify(loggedOut,never()).resumeRecoveredDelivery(any());verify(uncertain,never()).resumeRecoveredDelivery(any());verify(ready,never()).executeDelivery(any());}
        finally{release.countDown();recovery.shutdown();}
    }
}
