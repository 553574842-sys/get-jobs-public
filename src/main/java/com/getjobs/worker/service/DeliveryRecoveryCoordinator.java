package com.getjobs.worker.service;

import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import java.util.concurrent.*;

/** Only recovered, safe checkpoints may restart; the task performs the atomic claim. */
@Service
public class DeliveryRecoveryCoordinator {
    private static final org.slf4j.Logger log=org.slf4j.LoggerFactory.getLogger(DeliveryRecoveryCoordinator.class);
    private final ObjectProvider<JobPlatformService> platforms;
    private final java.util.Set<String> scheduled=ConcurrentHashMap.newKeySet();
    private final ExecutorService executor=Executors.newFixedThreadPool(4,r->{var t=new Thread(r,"delivery-recovery");t.setDaemon(true);return t;});
    private volatile boolean closing;
    public DeliveryRecoveryCoordinator(ObjectProvider<JobPlatformService> platforms){this.platforms=platforms;}
    @Scheduled(initialDelay=10000,fixedDelay=5000) public void recover(){
        if(closing||Boolean.getBoolean("getjobs.smoke-test"))return;
        for(var service:platforms.orderedStream().toList()){
            if(!java.util.Set.of("boss","liepin","51job","zhilian").contains(service.getPlatformName()))continue;
            var status=service.getStatus();
            if(Boolean.TRUE.equals(status.get("resumeAvailable"))&&!service.isRunning()&&Boolean.TRUE.equals(status.get("isLoggedIn"))&&scheduled.add(service.getPlatformName()))
                executor.submit(()->{try{service.resumeRecoveredDelivery(m->log.info("[{}] {}",m.getPlatform(),m.getMessage()));}finally{scheduled.remove(service.getPlatformName());}});
        }
    }
    @PreDestroy public void shutdown(){closing=true;executor.shutdown();}
}
