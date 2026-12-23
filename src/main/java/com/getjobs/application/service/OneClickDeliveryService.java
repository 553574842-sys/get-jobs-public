package com.getjobs.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.getjobs.application.service.OnlineExperienceService.*;
import com.getjobs.worker.service.*;
import jakarta.annotation.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import javax.sql.DataSource;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

/** Durable parent flow. Website synchronization precedes conditions and material-bound delivery. */
@Service
public class OneClickDeliveryService {
    /** The default selection remains limited to the two verified platforms. */
    static final Set<String> FLOW_PLATFORMS = Set.of("boss","51job");
    static final Set<String> AVAILABLE=JobSearchCriteria.SUPPORTED;
    public record PlatformFlow(String platform,String phase,String message,String syncTask,Snapshot material,String deliveryTask,int confirmed) {}
    public record Flow(String id,String profileId,int profileRevision,String stage,int criteriaRevision,List<PlatformFlow> platforms,String createdAt,String updatedAt) {}
    private final JdbcTemplate db;private final ObjectMapper json;private final ResumeProfileService profiles;
    private final OnlineExperienceService online;private final OnlineExperienceBatchService batches;
    private final JobSearchPreferencesService preferences;private final ObjectProvider<JobPlatformService> workers;
    private final ScheduledExecutorService loop=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"one-click-flow");t.setDaemon(true);return t;});
    private final ExecutorService deliveries=Executors.newFixedThreadPool(4,r->{Thread t=new Thread(r,"one-click-delivery");t.setDaemon(true);return t;});
    private volatile boolean closing;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private DeliveryAttemptStore attempts;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private OneClickAttachmentService attachments;
    public OneClickDeliveryService(DataSource source,ObjectMapper json,ResumeProfileService profiles,OnlineExperienceService online,
            OnlineExperienceBatchService batches,JobSearchPreferencesService preferences,ObjectProvider<JobPlatformService> workers){
        db=new JdbcTemplate(source);this.json=json;this.profiles=profiles;this.online=online;this.batches=batches;this.preferences=preferences;this.workers=workers;
    }
    @PostConstruct public void initialize(){
        db.execute("CREATE TABLE IF NOT EXISTS one_click_flows(id TEXT PRIMARY KEY,profile_id TEXT NOT NULL,stage TEXT NOT NULL,value_json TEXT NOT NULL,updated_at TEXT NOT NULL)");
        db.execute("CREATE TABLE IF NOT EXISTS flow_match_rules(flow_id TEXT PRIMARY KEY,rules TEXT NOT NULL)");
        // Recovery follows saved platform tasks; this loop never starts a new application on recovery.
        loop.scheduleWithFixedDelay(()->{
            if(closing)return;
            for(String id:db.queryForList("SELECT id FROM one_click_flows WHERE stage IN ('syncing','running','partial','paused')",String.class)){
                try {advance(id);}
                catch(RuntimeException e){org.slf4j.LoggerFactory.getLogger(getClass()).warn("流程 {} 状态核对失败",id,e);}
            }
        },1,2,TimeUnit.SECONDS);
    }
    public List<Flow> list(){return db.queryForList("SELECT value_json FROM one_click_flows ORDER BY updated_at DESC LIMIT 30",String.class).stream().map(this::decode).toList();}
    public Flow get(String id){return db.queryForList("SELECT value_json FROM one_click_flows WHERE id=?",String.class,id).stream().map(this::decode).findFirst().orElseThrow(()->new IllegalArgumentException("一键投递流程不存在。"));}
    public synchronized Flow create(String profileId,int revision,List<String> selected){
        return create(profileId,revision,selected,false);
    }
    public synchronized Flow create(String profileId,int revision,List<String> selected,boolean extended){
        var p=profiles.requireCurrent(profileId,revision);
        if(selected==null||selected.isEmpty()||new HashSet<>(selected).size()!=selected.size())throw new IllegalArgumentException("请选择投递平台。");
        if(!(extended?AVAILABLE:FLOW_PLATFORMS).containsAll(selected))throw new IllegalArgumentException("一键投递当前支持 Boss直聘 和 51job；猎聘、智联请使用平台工具单独投递。");
        if(p.items().size()>100)throw new IllegalArgumentException("整份同步当前支持最多 100 条经历。");
        var same=list().stream().filter(f->f.profileId().equals(profileId)&&f.profileRevision()==revision&&!f.stage().equals("stopped")
                &&new HashSet<>(f.platforms().stream().map(PlatformFlow::platform).toList()).equals(new HashSet<>(selected))).findFirst();
        if(same.isPresent())return same.get();
        if(workers.orderedStream().anyMatch(w->selected.contains(w.getPlatformName())&&w.isRunning()))throw new IllegalStateException("选定平台正在投递，请先停止后再更换简历。");
        String now=Instant.now().toString();Flow f=new Flow(UUID.randomUUID().toString(),profileId,revision,"syncing",0,
                selected.stream().map(s->new PlatformFlow(s,"pending","等待核对在线简历",null,null,null,0)).toList(),now,now);
        save(f);return f;
    }
    private void save(Flow f){db.update("INSERT INTO one_click_flows VALUES(?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET stage=excluded.stage,value_json=excluded.value_json,updated_at=excluded.updated_at",f.id(),f.profileId(),f.stage(),encode(f),f.updatedAt());}
    private Flow replace(Flow f,String stage,int criteria,List<PlatformFlow> parts){if(f.stage().equals(stage)&&criteria==f.criteriaRevision()&&parts.equals(f.platforms()))return f;var next=new Flow(f.id(),f.profileId(),f.profileRevision(),stage,criteria,List.copyOf(parts),f.createdAt(),Instant.now().toString());save(next);return next;}
    private synchronized void advance(String id){
        Flow f=get(id);
        if(!Set.of("syncing","running","partial","paused").contains(f.stage()))return;
        var parts=new ArrayList<>(f.platforms());
        try{profiles.requireCurrent(f.profileId(),f.profileRevision());}catch(RuntimeException e){replace(f,"needs_review",f.criteriaRevision(),parts.stream().map(p->new PlatformFlow(p.platform(),"needs_review","源简历已更新，请重新同步",p.syncTask(),p.material(),p.deliveryTask(),p.confirmed())).toList());stopWorkers(f);return;}
        if(f.stage().equals("syncing")){
            // One platform preview per turn; existing batches retain their own per-item checkpoints.
            for(int i=0;i<parts.size();i++){
                var p=parts.get(i);
                if(p.phase().equals("pending")){
                    try{
                        var profile=profiles.requireCurrent(f.profileId(),f.profileRevision());
                        var active=batches.matchingActive(p.platform(),profile.id(),profile.revision(),profile.items().size());
                        if(active!=null){parts.set(i,new PlatformFlow(p.platform(),"syncing",active.message(),active.id(),null,null,0));replace(f,"syncing",0,parts);return;}
                        batches.ensureAvailable(p.platform());
                        var preview=online.preview(p.platform(),profile.items().stream().map(r->new Input(r.entry(),null,false,r.source())).toList());
                        if(!preview.status().equals("ready"))parts.set(i,new PlatformFlow(p.platform(),preview.status(),preview.message(),null,null,null,0));
                        else if(preview.changes().stream().allMatch(c->c.action()==Action.BLOCKED))parts.set(i,new PlatformFlow(p.platform(),"needs_input",preview.changes().stream().map(Change::message).distinct().reduce((a,b)->a+"；"+b).orElse("待补充"),null,null,null,0));
                        else{var task=batches.create(preview.token());parts.set(i,new PlatformFlow(p.platform(),"syncing",task.message(),task.id(),null,null,0));}
                    }catch(RuntimeException e){parts.set(i,new PlatformFlow(p.platform(),"needs_input",message(e),null,null,null,0));}
                    replace(f,"syncing",0,parts);return;
                }
                if(p.phase().equals("syncing")){
                    var task=batches.get(p.syncTask());
                    if(task.status().equals("completed")){
                        var proof=batches.verifiedSelection(p.syncTask());
                        String notes=proof.changes().stream().map(Change::message).filter(Objects::nonNull).filter(s->s.contains("共用工作栏目")).distinct().reduce((a,b)->a+"；"+b).orElse("");
                        parts.set(i,new PlatformFlow(p.platform(),"synced","四类经历已核对："+(task.verified()+task.unchanged())+" / "+task.total()+(notes.isEmpty()?"":"；"+notes),p.syncTask(),proof.snapshot(),null,0));
                    }
                    else if(Set.of("completed_with_issues","needs_input","needs_review","waiting_verification","paused","cancelled").contains(task.status()))parts.set(i,new PlatformFlow(p.platform(),"needs_input",task.message()+"；"+task.items().stream().filter(x->!Set.of("verified","unchanged").contains(x.status())).map(x->x.name()+"："+x.message()).reduce((a,b)->a+"；"+b).orElse(""),p.syncTask(),null,null,0));
                }
            }
            replace(f,parts.stream().anyMatch(p->Set.of("pending","syncing").contains(p.phase()))?"syncing":"conditions",0,parts);
        }else if(Set.of("running","partial","paused").contains(f.stage())){
            for(int i=0;i<parts.size();i++){
                var p=parts.get(i);
                if(p.deliveryTask()==null){
                    if(p.phase().equals("starting"))parts.set(i,new PlatformFlow(p.platform(),"needs_review","启动已中断，请重新核对任务",p.syncTask(),p.material(),null,p.confirmed()));
                    continue;
                }
                var state=worker(p.platform()).getStatus();
                if(!Objects.equals(p.deliveryTask(),state.get("taskId"))){parts.set(i,new PlatformFlow(p.platform(),"needs_review","平台任务已更换，请核对原批次",p.syncTask(),p.material(),p.deliveryTask(),p.confirmed()));continue;}
                parts.set(i,new PlatformFlow(p.platform(),String.valueOf(state.get("phase")),String.valueOf(state.get("message")),p.syncTask(),p.material(),p.deliveryTask(),attempts!=null&&AVAILABLE.contains(p.platform())?attempts.confirmedCount(p.deliveryTask()):((Number)state.getOrDefault("confirmedThisRun",0)).intValue()));
            }
            replace(f,aggregate(parts),f.criteriaRevision(),parts);
        }
    }
    private static final Set<String> ACTIVE=Set.of("queued","running","waiting","starting","reserved","stopping");
    static String aggregate(List<PlatformFlow> parts){
        var launched=parts.stream().filter(p->p.deliveryTask()!=null || p.phase().equals("needs_review")).toList();
        long active=launched.stream().filter(p->ACTIVE.contains(p.phase())).count();
        if(active>0)return active==launched.size()?"running":"partial";
        if(!launched.isEmpty()&&launched.stream().allMatch(p->Set.of("stopped","completed").contains(p.phase())))return "stopped";
        return "paused";
    }

    public synchronized Flow retry(String id){Flow f=get(id);
        if(Set.of("running","partial","paused","stopped").contains(f.stage()))
            throw new IllegalStateException("原批次已绑定任务，请逐站恢复或新建批次");
        profiles.requireCurrent(f.profileId(),f.profileRevision());
        if(f.platforms().stream().anyMatch(p->p.deliveryTask()!=null&&worker(p.platform()).isRunning()))throw new IllegalStateException("请先停止投递后再同步。");
        List<PlatformFlow> parts=f.platforms().stream().map(p->{
            if(p.syncTask()!=null){var task=batches.get(p.syncTask());if(!Set.of("completed","completed_with_issues","cancelled").contains(task.status())){batches.command(task.id(),"resume");return new PlatformFlow(p.platform(),"syncing","继续原填写批次",p.syncTask(),null,null,0);}}
            return new PlatformFlow(p.platform(),"pending","重新核对网站",null,null,null,0);
        }).toList();return replace(f,"syncing",0,parts);
    }
    public MatchRules rules(String id){
        var rows=db.queryForList("SELECT rules FROM flow_match_rules WHERE flow_id=?",String.class,id);
        if(rows.isEmpty())return MatchRules.DEFAULT;
        try{return json.readValue(rows.getFirst(),MatchRules.class);}
        catch(Exception e){throw new IllegalStateException("请重新保存匹配条件",e);}
    }
    public synchronized void saveRules(String id,MatchRules rules){
        if(!Set.of("conditions","ready").contains(get(id).stage()))throw new IllegalStateException("请先核对简历，已启动的批次不能变更条件");
        db.update("INSERT INTO flow_match_rules VALUES(?,?) ON CONFLICT(flow_id) DO UPDATE SET rules=excluded.rules",id,encode(rules));
    }
    public MatchRules.Context context(String platform,String taskId){
        for(String record:db.queryForList("SELECT value_json FROM one_click_flows WHERE instr(value_json,?)>0",String.class,taskId)){
            var f=decode(record);
            if(f.platforms().stream().anyMatch(p->p.platform().equals(platform)&&taskId.equals(p.deliveryTask()))){
                if(!Set.of("running","partial","paused").contains(f.stage()))throw new IllegalStateException("批次已停止");
                var r=rules(f.id());
                var profile=profiles.requireCurrent(f.profileId(),f.profileRevision());
                return new MatchRules.Context(f.id(),taskId,platform,r,r.ai()?MatchRules.evidence(profile):"");
            }
        }
        return null;
    }
    public synchronized Flow conditions(String id,JobSearchCriteria criteria){Flow f=get(id);profiles.requireCurrent(f.profileId(),f.profileRevision());
        if(!Set.of("conditions","ready").contains(f.stage()))throw new IllegalStateException("请先完成在线简历核对，再填写求职条件。");
        if(criteria==null||!AVAILABLE.containsAll(criteria.platforms()))throw new IllegalArgumentException("一键投递当前支持 Boss直聘 和 51job；猎聘、智联请使用平台工具单独投递。");
        if(criteria.keywords().size()!=1)throw new IllegalArgumentException("一键投递当前需要一个具体岗位关键词。");
        var ready=f.platforms().stream().filter(p->p.phase().equals("synced")).map(PlatformFlow::platform).toList();
        if(!f.platforms().stream().map(PlatformFlow::platform).toList().containsAll(criteria.platforms()))
            throw new IllegalArgumentException("平台不在本次同步范围内，请重新选择。");
        if(!ready.containsAll(criteria.platforms()))throw new IllegalStateException("选定平台尚未完成整份简历同步。");
        if(workers.orderedStream().anyMatch(JobPlatformService::isRunning))
            throw new IllegalStateException("还有平台正在使用统一条件，请先停止投递后再修改。");
        int expectedRevision=preferences.current().revision();
        var mappings=preferences.plan(criteria);
        if(mappings!=null&&mappings.stream().anyMatch(m->!m.ready()))throw new IllegalStateException("所选平台无法匹配该城市，请先核对城市。");
        for(String platform:criteria.platforms()){
            var material=f.platforms().stream().filter(p->p.platform().equals(platform)).findFirst().orElseThrow().material();
            if(material==null||!OnlineExperienceService.sameSnapshot(material,online.snapshot(platform)))throw new IllegalStateException("网站账号或简历已变化，请重新同步。");
            online.checkIntention(platform,criteria);
        }
        var parts=new ArrayList<>(f.platforms());
        parts.replaceAll(p->p.phase().equals("synced")?new PlatformFlow(p.platform(),p.phase(),
            criteria.platforms().contains(p.platform())?"待核对求职意向":"已核对简历，本次未选择投递",p.syncTask(),p.material(),null,0):p);
        for(String platform:criteria.platforms()){
            int index=java.util.stream.IntStream.range(0,parts.size()).filter(i->parts.get(i).platform().equals(platform)).findFirst().orElseThrow();
            var p=parts.get(index);
            try{
                if(preferences.current().revision()!=expectedRevision||!OnlineExperienceService.sameSnapshot(p.material(),online.snapshot(platform)))
                    throw new IllegalStateException("当前账号、简历或条件已变化");
                online.syncIntention(platform,criteria);
            }catch(RuntimeException ex){
                parts.set(index,new PlatformFlow(platform,"synced","求职意向待核实 · "+message(ex),p.syncTask(),p.material(),null,0));
                replace(f,"conditions",0,parts);
                throw new IllegalStateException(platform+" 求职意向未确认，请在各站进度中核对已生效的条件。"+message(ex));
            }
            parts.set(index,new PlatformFlow(platform,"synced","意向已核对 · "+criteria.keywords().getFirst()+" · "+criteria.city()
                +" · "+Objects.toString(criteria.minMonthly(),"不限")+"–"+Objects.toString(criteria.maxMonthly(),"不限"),p.syncTask(),p.material(),null,0));
            replace(f,"conditions",0,parts);
        }
        var saved=preferences.save(expectedRevision,criteria);var applied=preferences.apply(saved.revision(),criteria.platforms());
        return replace(f,"ready",applied.revision(),parts);
    }
    public synchronized Flow start(String id){Flow f=get(id);if(Set.of("running","partial","paused").contains(f.stage()))return f;
        profiles.requireCurrent(f.profileId(),f.profileRevision());var criteria=preferences.current();
        if(criteria==null||criteria.criteria()==null||!AVAILABLE.containsAll(criteria.criteria().platforms()))throw new IllegalStateException("统一求职条件包含不支持一键投递的平台，请重新保存条件。");
        if(!f.stage().equals("ready")||criteria.revision()!=f.criteriaRevision()||!criteria.appliedPlatforms().containsAll(criteria.criteria().platforms()))throw new IllegalStateException("请核对并保存本批求职条件。");
        var parts=new ArrayList<>(f.platforms());
        for(String platform:criteria.criteria().platforms()){
            int index=java.util.stream.IntStream.range(0,parts.size()).filter(i->parts.get(i).platform().equals(platform)).findFirst().orElseThrow();var p=parts.get(index);
            if(!p.phase().equals("synced")||p.material()==null)throw new IllegalStateException("该平台未完成材料绑定。");
            if(!OnlineExperienceService.sameSnapshot(p.material(),online.snapshot(platform)))throw new IllegalStateException("网站简历或账号已变化，请重新同步："+platform);
            var service=worker(platform);if(service.isRunning())throw new IllegalStateException("该平台已有任务，请先核对已有任务。");
            var state=service.getStatus();if(!Boolean.TRUE.equals(state.get("isLoggedIn"))||Set.of("blocked","review","submitting").contains(state.get("phase")))throw new IllegalStateException("该平台等待登录或申请结果核对："+platform);
            if(platform.equals("51job")&&attachments!=null){
                ensureMaterial(f,p);
                if(!OnlineExperienceService.sameSnapshot(p.material(),online.snapshot(platform)))throw new IllegalStateException("附件上传后在线经历发生变化，已保留进度并停止启动。");
            }
        }
        return launch(f,parts,criteria.criteria().platforms());
    }

    private Flow launch(Flow f,List<PlatformFlow> parts,List<String> selected){
        Map<String,String> reserved=new LinkedHashMap<>();
        try {
            for(int i=0;i<parts.size();i++){
                var p=parts.get(i);
                if(!selected.contains(p.platform()))continue;
                var id=worker(p.platform()).reserveDelivery(p.deliveryTask());
                reserved.put(p.platform(),id);
                parts.set(i,new PlatformFlow(p.platform(),"starting","已绑定本批任务",p.syncTask(),p.material(),id,p.confirmed()));
            }
            var starting=replace(f,aggregate(parts),f.criteriaRevision(),parts);
            reserved.forEach((platform,id)->deliveries.execute(()->worker(platform).runReserved(id)));
            return starting;
        }catch(RuntimeException ex){
            reserved.forEach((platform,id)->worker(platform).stopOwned(id));
            throw ex;
        }
    }
    public synchronized Flow resume(String id,String platform){
        Flow f=get(id);
        if(!Set.of("running","partial","paused").contains(f.stage()))throw new IllegalStateException("该批次已结束或尚未开始");
        var p=f.platforms().stream().filter(x->x.platform().equals(platform)).findFirst().orElseThrow();
        if(p.deliveryTask()==null||!Set.of("blocked","waiting_login","stopped").contains(p.phase()))
            throw new IllegalStateException("该站暂无可恢复的原任务");
        if(db.queryForObject("SELECT count(*) FROM delivery_attempts WHERE task_id=? AND phase IN ('submitting','needs_review')",Integer.class,p.deliveryTask())>0)
            throw new IllegalStateException("请先核实本平台待确认的回执");
        verifyDelivery(f,p);
        return launch(f,new ArrayList<>(f.platforms()),List.of(platform));
    }
    private void ensureMaterial(Flow f,PlatformFlow p){
        if(!"51job".equals(p.platform())||attachments==null)return;
        if(attachments.list(f.id()).isEmpty() && !rules(f.id()).requireAttachment())return;
        var binding=attachments.ensure(f.id(),profiles.requireCurrent(f.profileId(),f.profileRevision()),p.material());
        if(!"已选中".equals(binding.status()))
            throw new IllegalStateException("51job 附件"+binding.status()+"，无法确认本次随投文件。请在网站核对审核及默认选中项，或新建仅在线简历的批次。");
    }
    private void verifyDelivery(Flow f,PlatformFlow p){
        profiles.requireCurrent(f.profileId(),f.profileRevision());
        final var criteria=preferences.current();
        if(criteria.revision()!=f.criteriaRevision()||!criteria.appliedPlatforms().contains(p.platform()))
            throw new IllegalStateException("求职条件已经更改，请重新核对");
        if(!Boolean.TRUE.equals(worker(p.platform()).getStatus().get("isLoggedIn")))
            throw new IllegalStateException("请先恢复原平台登录");
        if(p.material()==null||!OnlineExperienceService.sameSnapshot(p.material(),online.snapshot(p.platform())))
            throw new IllegalStateException("账号或在线简历与原任务不一致，请恢复原账号及简历");
        ensureMaterial(f,p);
        if("51job".equals(p.platform())&&attachments!=null&&!attachments.list(f.id()).isEmpty()
            &&!OnlineExperienceService.sameSnapshot(p.material(),online.snapshot(p.platform())))
            throw new IllegalStateException("附件核对后在线简历已改变，请重新核对");
    }
    public void verifyRecovery(String platform,String taskId){
        if(taskId==null)throw new IllegalStateException("原任务编号缺失");
        for(String record:db.queryForList("SELECT value_json FROM one_click_flows WHERE instr(value_json,?)>0",String.class,taskId)){
            Flow f=decode(record);
            for(var p:f.platforms())if(platform.equals(p.platform())&&taskId.equals(p.deliveryTask())){
                if(!Set.of("running","partial","paused").contains(f.stage()))throw new IllegalStateException("该批次已经停止");
                if(attempts!=null&&db.queryForObject("SELECT count(*) FROM delivery_attempts WHERE task_id=? AND phase IN ('submitting','needs_review')",Integer.class,taskId)>0)
                    throw new IllegalStateException("请先核实等待确认的回执，再继续该站。");
                verifyDelivery(f,p);
                return;
            }
        }
    }
    public Flow stop(String id){
        // Signal the exact active workers even when another site is waiting on the browser.
        Flow observed=get(id);
        if(!observed.stage().equals("stopped"))for(var p:observed.platforms())
            if(p.deliveryTask()!=null)worker(p.platform()).stopOwned(p.deliveryTask());
        return finishStop(id);
    }
    private synchronized Flow finishStop(String id){
        Flow f=get(id);
        if(f.stage().equals("stopped"))return f;
        var parts=f.platforms().stream().map(p->new PlatformFlow(p.platform(),"stopped","本批已停止",
            p.syncTask(),p.material(),p.deliveryTask(),p.confirmed())).toList();
        var stopped=replace(f,"stopped",f.criteriaRevision(),parts);
        stopWorkers(f);
        return stopped;
    }
    private void stopWorkers(Flow f){
        for(var p:f.platforms()){
            if(p.deliveryTask()!=null)worker(p.platform()).stopOwned(p.deliveryTask());
            if(p.syncTask()!=null && !p.phase().equals("synced") && p.deliveryTask()==null){
                boolean shared=db.queryForObject("SELECT count(*) FROM one_click_flows WHERE id<>? AND stage='syncing' AND instr(value_json,?)>0",Integer.class,f.id(),p.syncTask())>0;
                if(!shared)batches.command(p.syncTask(),"stop");
            }
        }
    }
    private JobPlatformService worker(String platform){return workers.orderedStream().filter(w->w.getPlatformName().equals(platform)).findFirst().orElseThrow(()->new IllegalArgumentException("平台不可用。"));}
    private String encode(Object value){try{return json.writeValueAsString(value);}catch(Exception e){throw new IllegalStateException(e);}}
    private Flow decode(String value){try{return json.readValue(value,Flow.class);}catch(Exception e){throw new IllegalStateException("流程记录无法读取",e);}}
    private static String message(RuntimeException e){return e.getMessage()==null?"当前步骤未完成，请核对平台":e.getMessage().split("\n")[0];}
    @PreDestroy public void close(){closing=true;loop.shutdown();deliveries.shutdown();}
}
