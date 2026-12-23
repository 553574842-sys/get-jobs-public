package com.getjobs.worker.service;

import com.getjobs.application.service.ConfigService;
import com.getjobs.worker.zhilian.ZhiLian;
import com.getjobs.worker.zhilian.ZhilianConfig;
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
public class ZhilianJobService implements JobPlatformService {
    private static final String PLATFORM = "zhilian";
    private final PlaywrightManager playwrightManager;
    private final ObjectProvider<ZhiLian> zhilianProvider;
    private final ConfigService configService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.getjobs.application.service.JobSearchPreferencesService searchPreferences;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private org.springframework.beans.factory.ObjectProvider<com.getjobs.application.service.OneClickDeliveryService> flows;
    private final DeliveryTaskState task = new DeliveryTaskState(PLATFORM);
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private DeliveryTaskStore checkpoints;
    @jakarta.annotation.PostConstruct public void restoreTask(){if(checkpoints!=null)task.attach(checkpoints);}
    private final DeliveryResumePreference resumePreference = new DeliveryResumePreference(
            java.nio.file.Path.of("data", "delivery", "zhilian-resume-name.txt"));

    @Override
    public void executeDelivery(Consumer<JobProgressMessage> callback) {
        executeDelivery(callback, null);
    }

    public void executeDelivery(Consumer<JobProgressMessage> callback, String preferredResumeName) {execute(callback,preferredResumeName,false);}
    @Override public void resumeRecoveredDelivery(Consumer<JobProgressMessage> callback){execute(callback,null,true);}
    private void execute(Consumer<JobProgressMessage> callback,String preferredResumeName,boolean onlyResume) {
        execute(callback,preferredResumeName,onlyResume,null);
    }
    @Override public String reserveDelivery(String previous){return task.reserve(previous);}
    @Override public void stopOwned(String id){task.stopOwned(id);}
    @Override public void runReserved(String id){execute(m->{},null,true,id);}
    private void execute(Consumer<JobProgressMessage> callback,String preferredResumeName,boolean onlyResume,String reservation) {
        boolean[] firstRound = {true};
        task.execute(callback, () -> playwrightManager.callOnPlaywright(() -> {
            if (task.shouldStop()) return DeliveryTaskState.Round.done(0);
            task.running();
            ZhilianConfig config = configService.getZhilianConfig();
            if(config==null)return DeliveryTaskState.Round.review(0,"尚未配置该平台投递条件，请先核对设置");
            var context=flows==null||flows.getIfAvailable()==null?null:flows.getObject().context(PLATFORM,task.currentId());
            String resumeName=context==null?resumePreference.resolve(preferredResumeName):"在线简历";
            task.checkScope(Map.of("config",config,"resumeName",resumeName==null?"":resumeName));
            playwrightManager.ensureReady();
            Page page = playwrightManager.getZhilianPage();
            if (page == null) return DeliveryTaskState.Round.review(0, "平台页面未初始化，请检查招聘浏览器");
            if (!playwrightManager.isLoggedIn(PLATFORM)) return DeliveryTaskState.Round.login();
            if(firstRound[0] && flows!=null){
                var flow=flows.getIfAvailable();
                if(flow!=null)flow.verifyRecovery(PLATFORM,task.currentId());
                firstRound[0]=false;
                if(task.shouldStop())return DeliveryTaskState.Round.done(0);
            }
            playwrightManager.pauseZhilianMonitoring();
            com.getjobs.worker.utils.DeliveryRoundBudget.begin();
            try {

                ZhiLian worker = zhilianProvider.getObject();
                worker.setPage(page);
                if(checkpoints!=null)worker.setCursor(checkpoints.cursor(task.currentId()));
                worker.setMatchContext(context);
                worker.setConfig(config);
                worker.setUnifiedCriteria(searchPreferences == null ? null : searchPreferences.boundCriteria(PLATFORM));
                worker.setPreferredResumeName(resumeName);
                worker.setProgressCallback((text, current, total) -> {
                    task.progress(text);
                    callback.accept(current != null && total != null
                            ? JobProgressMessage.progress(PLATFORM, text, current, total)
                            : JobProgressMessage.info(PLATFORM, text));
                });
                worker.setShouldStopCallback(task::shouldStop);
                worker.setConfirmedDeliveryCallback(task::recordConfirmed);
                worker.prepare();
                int count = worker.execute();
                if("@waiting_login".equals(worker.getStopReason()))playwrightManager.markLoginExpired(PLATFORM);
                return worker.getStopReason() == null ? DeliveryTaskState.Round.done(count)
                        : DeliveryTaskState.Round.review(count, worker.getStopReason());
            } finally {
                com.getjobs.worker.utils.DeliveryRoundBudget.clear();
                playwrightManager.resumeZhilianMonitoring();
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
