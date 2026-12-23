package com.getjobs.worker.service;

import com.getjobs.application.service.ConfigService;
import com.getjobs.worker.liepin.Liepin;
import com.getjobs.worker.liepin.LiepinConfig;
import com.getjobs.worker.dto.JobProgressMessage;
import com.getjobs.worker.manager.PlaywrightManager;
import com.microsoft.playwright.Page;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.function.Consumer;

@Service
@RequiredArgsConstructor
public class LiepinJobService implements JobPlatformService {
    private static final String PLATFORM = "liepin";
    private final PlaywrightManager playwrightManager;
    private final ConfigService configService;
    private final ObjectProvider<Liepin> liepinProvider;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.getjobs.application.service.JobSearchPreferencesService searchPreferences;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private org.springframework.beans.factory.ObjectProvider<com.getjobs.application.service.OneClickDeliveryService> flows;
    private final DeliveryTaskState task = new DeliveryTaskState(PLATFORM);
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private DeliveryTaskStore checkpoints;
    @jakarta.annotation.PostConstruct public void restoreTask(){if(checkpoints!=null)task.attach(checkpoints);}

    @Override
    public void executeDelivery(Consumer<JobProgressMessage> callback) {execute(callback,false);}
    @Override public void resumeRecoveredDelivery(Consumer<JobProgressMessage> callback){execute(callback,true);}
    private void execute(Consumer<JobProgressMessage> callback,boolean onlyResume) {
        execute(callback,onlyResume,null);
    }
    @Override public String reserveDelivery(String previous){return task.reserve(previous);}
    @Override public void stopOwned(String id){task.stopOwned(id);}
    @Override public void runReserved(String id){execute(m->{},true,id);}
    private void execute(Consumer<JobProgressMessage> callback,boolean onlyResume,String reservation) {
        boolean[] firstRound = {true};
        task.execute(callback, () -> playwrightManager.callOnPlaywright(() -> {
            if (task.shouldStop()) return DeliveryTaskState.Round.done(0);
            task.running();
            LiepinConfig config = configService.getLiepinConfig();
            if(config==null)return DeliveryTaskState.Round.review(0,"尚未配置该平台投递条件，请先核对设置");
            task.checkScope(config);
            playwrightManager.ensureReady();
            Page page = playwrightManager.ensureLiepinPage();
            if (page == null) return DeliveryTaskState.Round.review(0, "平台页面未初始化，请检查招聘浏览器");
            if (!playwrightManager.isLoggedIn(PLATFORM)) return DeliveryTaskState.Round.login();
            if(firstRound[0] && flows!=null){
                var flow=flows.getIfAvailable();
                if(flow!=null)flow.verifyRecovery(PLATFORM,task.currentId());
                firstRound[0]=false;
                if(task.shouldStop())return DeliveryTaskState.Round.done(0);
            }
            playwrightManager.pauseLiepinMonitoring();
            com.getjobs.worker.utils.DeliveryRoundBudget.begin();
            try {

                Liepin worker = liepinProvider.getObject();
                worker.setPage(page);
                if(checkpoints!=null)worker.setCursor(checkpoints.cursor(task.currentId()));
                worker.setMatchContext(flows==null||flows.getIfAvailable()==null?null:flows.getObject().context(PLATFORM,task.currentId()));
                worker.setConfig(config);
                worker.setUnifiedCriteria(searchPreferences == null ? null : searchPreferences.boundCriteria(PLATFORM));
                worker.setProgressCallback((text, current, total) -> {
                    task.progress(text);
                    callback.accept(current != null && total != null
                            ? JobProgressMessage.progress(PLATFORM, text, current, total)
                            : JobProgressMessage.info(PLATFORM, text));
                });
                worker.setShouldStopCallback(task::shouldStop);
                worker.setConfirmedDeliveryCallback(task::recordConfirmed);
                int count = worker.execute();
                if("@waiting_login".equals(worker.getStopReason()))playwrightManager.markLoginExpired(PLATFORM);
                return worker.getStopReason() == null ? DeliveryTaskState.Round.done(count)
                        : DeliveryTaskState.Round.review(count, worker.getStopReason());
            } finally {
                com.getjobs.worker.utils.DeliveryRoundBudget.clear();
                playwrightManager.resumeLiepinMonitoring();
            }
        }),onlyResume,reservation);
    }

    @Override public void stopDelivery() { task.stop(); }
    @Override public boolean isRunning() { return task.isActive(); }
    @Override public String getPlatformName() { return PLATFORM; }
    public boolean shouldStop() { return task.shouldStop(); }
    @jakarta.annotation.PreDestroy public void shutdown() { task.shutdown(); }

    @Override
    public Map<String, Object> getStatus() {
        Map<String, Object> result = task.snapshot();
        result.put("platform", PLATFORM);
        result.put("isLoggedIn", playwrightManager.isLoggedIn(PLATFORM));
        return result;
    }
}
