package com.getjobs.worker.service;

import com.getjobs.worker.dto.JobProgressMessage;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Owns one platform's continuous task. Waiting never holds the Playwright thread. */
final class DeliveryTaskState {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DeliveryTaskState.class);
    record Round(int confirmed, String reviewReason,boolean more) {
        Round(int confirmed,String reviewReason){this(confirmed,reviewReason,false);}
        static Round done(int count) { return new Round(count, null,com.getjobs.worker.utils.DeliveryRoundBudget.yielded()); }
        static Round review(int count, String reason) { return new Round(count, reason); }
        static Round login() { return new Round(0, "@waiting_login"); }
    }

    private final String platform;
    private final long refreshDelayMs;
    private boolean inFlight;
    private boolean stopRequested;
    private String phase = "idle";
    private String message = "待开始";
    private long startedAt;
    private long updatedAt;
    private long nextRunAt;
    private int confirmed;
    private int rounds;
    private int recordedThisRound;
    private DeliveryTaskStore store;
    private String taskId, scope;
    private boolean intent, resumeAvailable, recovered, shuttingDown;

    DeliveryTaskState(String platform) {
        this(platform, Math.max(1, Integer.getInteger("getjobs.delivery.refresh-seconds", 300)) * 1000L);
    }

    DeliveryTaskState(String platform, long refreshDelayMs) {
        this.platform = platform;
        this.refreshDelayMs = refreshDelayMs;
    }

    synchronized void attach(DeliveryTaskStore store){
        if(this.store!=null||inFlight)return;this.store=store;var saved=store.latest(platform);if(saved==null)return;
        taskId=saved.id();scope=saved.scope();startedAt=saved.startedAt();updatedAt=saved.updatedAt();nextRunAt=saved.nextRunAt();confirmed=saved.confirmed();rounds=saved.rounds();intent=saved.intent();phase=saved.phase();message=saved.message();recovered=true;
        if(intent&&java.util.Set.of("waiting","queued","waiting_login").contains(phase)){
            resumeAvailable=true;message=phase.equals("waiting_login")?"等待恢复登录，随后继续原任务":"进度已恢复，等待继续原任务";
        }else if(intent||java.util.Set.of("running","stopping","reserved").contains(phase)){
            intent=false;resumeAvailable=false;nextRunAt=0;phase="blocked";message="上次任务在页面操作中中断，需先核对申请结果，已保留确认数量";
            persist();
        }
    }
    synchronized String currentId(){return taskId;}
    synchronized void checkScope(Object settings){
        if(store==null)return;String current=store.scope(settings);
        if(scope!=null&&!scope.equals(current))throw new IllegalStateException("岗位条件或投递材料已变化，请停止旧任务并重新核对后开始新任务");
        scope=current;persist();
    }
    private void persist(){if(store!=null&&taskId!=null)store.save(new DeliveryTaskStore.Saved(taskId,platform,phase,message,startedAt,updatedAt,nextRunAt,confirmed,rounds,intent,scope));}

    /** Reserve the exact task before starting an asynchronous flow. */
    synchronized String reserve(String previous) {
        if (inFlight || "reserved".equals(phase) || previous != null && !previous.equals(taskId))
            throw new IllegalStateException("平台任务已变化，请刷新后核对。");
        if (previous == null && (resumeAvailable || "blocked".equals(phase)))
            throw new IllegalStateException("请先处理原平台任务。");
        if (previous == null) {
            taskId=java.util.UUID.randomUUID().toString();
            startedAt=System.currentTimeMillis();
            confirmed=rounds=0;
            scope=null;
        }
        intent=false;
        resumeAvailable=false;
        nextRunAt=0;
        recovered=false;
        stopRequested=false;
        change("reserved","等待关联本批投递");
        return taskId;
    }

    synchronized void stopOwned(String expected){
        if(expected!=null && expected.equals(taskId))stop();
    }

    private synchronized boolean begin(boolean onlyResume, String reservation) {
        if (reservation != null) {
            if (!reservation.equals(taskId) || !"reserved".equals(phase) || stopRequested) return false;
            resumeAvailable=true;
        } else if ("reserved".equals(phase)) return false;
        if (inFlight) return false;
        if(onlyResume&&!resumeAvailable)return false;
        if(recovered&&!resumeAvailable&&"blocked".equals(phase))return false;
        boolean resume=resumeAvailable;resumeAvailable=false;recovered=false;
        inFlight = true;
        stopRequested = false;
        shuttingDown=false;intent=true;
        if(!resume){taskId=java.util.UUID.randomUUID().toString();scope=null;confirmed=rounds=0;startedAt=System.currentTimeMillis();nextRunAt=0;}
        change(resume&&nextRunAt>System.currentTimeMillis()?"waiting":"queued",resume?"继续原投递任务":"已排队，等待浏览器执行");
        return true;
    }

    void execute(Consumer<JobProgressMessage> callback, Supplier<Round> round) {
        execute(callback,round,false);
    }
    void execute(Consumer<JobProgressMessage> callback, Supplier<Round> round,boolean onlyResume) {
        execute(callback,round,onlyResume,null);
    }
    void execute(Consumer<JobProgressMessage> callback,Supplier<Round> round,boolean onlyResume,String reservation) {
        boolean started;
        try{started=begin(onlyResume,reservation);}catch(RuntimeException error){
            synchronized(this){inFlight=false;intent=false;resumeAvailable=false;phase="blocked";message="任务进度未能保存，未开始投递，请检查数据目录";}
            callback.accept(JobProgressMessage.error(platform,message()));return;
        }
        if (!started) {
            if(onlyResume)return;
            callback.accept(JobProgressMessage.warning(platform, isActive()?"当前平台已有任务，未重复启动":"上次任务结果待核对，请处理后停止旧任务再重新开始"));
            return;
        }
        try {
            if(nextRunAt>System.currentTimeMillis())awaitNextRound();
            String previousProgress = store==null?null:store.progressStamp(taskId);
            int stagnantSlices=0;
            while (!shouldStop()) {
                queued();
                callback.accept(JobProgressMessage.info(platform, "已排队，等待浏览器执行"));
                Round result = round.get();
                if(store!=null&&result.more()&&result.reviewReason()==null&&!shouldStop()){
                    String progress=store.progressStamp(taskId);
                    if(result.confirmed()==0&&java.util.Objects.equals(progress,previousProgress))stagnantSlices++;
                    else stagnantSlices=0;
                    previousProgress=progress;
                    if(stagnantSlices>=3)result=Round.review(result.confirmed(),"连续三个时间片没有新增岗位或搜索进度，已停止空转；请核对搜索范围和页码后继续");
                }else {stagnantSlices=0;if(store!=null)previousProgress=store.progressStamp(taskId);}
                synchronized (this) {
                    confirmed += Math.max(0, result.confirmed() - recordedThisRound);
                    if(!result.more())rounds++;
                    if (result.reviewReason() != null) {
                        boolean login=result.reviewReason().equals("@waiting_login");
                        if (stopRequested && !shuttingDown) {intent=false;resumeAvailable=false;break;}
                        intent=login;resumeAvailable=login;
                        change(login?"waiting_login":"blocked",login?"等待登录，完成后继续原投递任务":result.reviewReason());
                    } else if (stopRequested) {
                        if(shuttingDown){nextRunAt=System.currentTimeMillis()+refreshDelayMs;change("waiting","本轮已退出，重启后继续下一轮");}
                        break;
                    } else {
                    nextRunAt = System.currentTimeMillis() + (result.more()?250:refreshDelayMs);
                    change("waiting", result.more()?"当前步骤已保存，轮转其他平台后继续":"本轮已确认 " + result.confirmed() + " 条，等待下一轮");
                    }
                }
                if(result.reviewReason()!=null){
                    callback.accept(JobProgressMessage.warning(platform,message()));
                    return;
                }
                callback.accept(JobProgressMessage.info(platform, message()));
                awaitNextRound();
            }
        } catch (Exception e) {
            log.warn("{} 投递任务异常", platform, e);
            String detail = String.valueOf(e.getMessage());
            if (detail.contains("Timeout") || detail.contains("timed out")) detail = "页面响应超时，请核对当前申请后继续";
            else if (detail.contains("\n") || detail.length() > 180) detail = "页面操作未完成，请核对当前申请后继续";
            synchronized (this) { intent=false;resumeAvailable=false;change("blocked", "任务异常，需核对当前申请：" + detail); }
            callback.accept(JobProgressMessage.error(platform, message()));
        } finally {
            synchronized (this) {
                if (stopRequested && !shuttingDown && !"blocked".equals(phase)) change("stopped", "已停止");
                inFlight = false;
                if(!shuttingDown&&!"waiting_login".equals(phase))nextRunAt = 0;
                persist();
                notifyAll();
            }
        }
    }

    private synchronized void awaitNextRound() throws InterruptedException {
        while (!stopRequested && System.currentTimeMillis() < nextRunAt) {
            wait(Math.max(1, nextRunAt - System.currentTimeMillis()));
        }
    }

    synchronized void queued() {
        recordedThisRound = 0;
        nextRunAt = 0;
        if (!stopRequested) change("queued", "已排队，等待浏览器执行");
    }
    synchronized void recordConfirmed() { confirmed++; recordedThisRound++; updatedAt = System.currentTimeMillis();persist(); }
    synchronized void running() { if (!stopRequested) change("running", "正在读取岗位与投递"); }
    synchronized boolean shouldStop() { return stopRequested; }
    synchronized boolean isActive() { return inFlight || "reserved".equals(phase); }
    synchronized long runningForMillis() { return inFlight ? System.currentTimeMillis() - startedAt : 0; }
    synchronized String message() { return message; }

    synchronized void progress(String text) {
        if (text != null && !stopRequested) {
            message = text;
            updatedAt = System.currentTimeMillis();
            persist();
        }
    }

    synchronized void stop() {
        intent=false;resumeAvailable=false;recovered=false;
        stopRequested = true;
        nextRunAt = 0;
        try{if (inFlight) change("stopping", "正在停止，等待当前操作退出");else change("stopped", "已停止");}
        finally{notifyAll();}
    }
    synchronized void shutdown(){
        if(!inFlight)return;shuttingDown=true;stopRequested=true;try{persist();}finally{notifyAll();}
    }

    private void change(String phase, String message) {
        this.phase = phase;
        this.message = message;
        updatedAt = System.currentTimeMillis();
        persist();
    }

    synchronized Map<String, Object> snapshot() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("isRunning", inFlight);
        result.put("taskId",taskId);
        result.put("resumeAvailable",resumeAvailable);
        result.put("recovered",recovered);
        result.put("phase", phase);
        result.put("message", message);
        result.put("mode", "continuous");
        result.put("confirmedThisRun", confirmed);
        result.put("roundsCompleted", rounds);
        result.put("startedAt", startedAt);
        result.put("updatedAt", updatedAt);
        result.put("nextRunAt", nextRunAt);
        return result;
    }
}
