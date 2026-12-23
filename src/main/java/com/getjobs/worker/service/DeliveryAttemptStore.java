package com.getjobs.worker.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import javax.sql.DataSource;
import java.time.Instant;
import java.util.*;

/** Write ahead of the website action. An uncertain submission never becomes an automatic retry. */
@Service
public class DeliveryAttemptStore {
    public record Attempt(String platform,String jobId,String taskId,String flowId,String material,String title,String company,String url,String phase,String receipt,String updatedAt){}
    private final JdbcTemplate db;private final ObjectMapper json;private final DeliveryTaskStore tasks;
    public DeliveryAttemptStore(DataSource source,ObjectMapper json,DeliveryTaskStore tasks){db=new JdbcTemplate(source);this.json=json;this.tasks=tasks;}
    @PostConstruct public void initialize(){db.execute("CREATE TABLE IF NOT EXISTS delivery_attempts(platform TEXT NOT NULL,job_id TEXT NOT NULL,task_id TEXT,flow_id TEXT,material_json TEXT,title TEXT NOT NULL,company TEXT NOT NULL,url TEXT NOT NULL,phase TEXT NOT NULL,receipt TEXT NOT NULL,updated_at TEXT NOT NULL,PRIMARY KEY(platform,job_id))");
        db.execute("CREATE INDEX IF NOT EXISTS delivery_attempts_flow ON delivery_attempts(flow_id,updated_at DESC)");
        db.execute("CREATE TABLE IF NOT EXISTS delivery_outcomes(flow_id TEXT,platform TEXT,job_id TEXT,result TEXT,PRIMARY KEY(flow_id,platform,job_id))");
        db.execute("CREATE TABLE IF NOT EXISTS delivery_scores(task_id TEXT,platform TEXT,job_id TEXT,score INTEGER,reason TEXT,PRIMARY KEY(task_id,platform,job_id))");
        db.update("UPDATE delivery_attempts SET phase='needs_review',receipt='程序重启前操作结果未确认，保留检查点并跳过重发 · '||receipt,updated_at=? WHERE phase='submitting'",Instant.now().toString());
    }
    public boolean begin(String platform,String jobId,String title,String company,String url){
        return begin(null,platform,jobId,title,company,url);
    }
    public synchronized boolean begin(MatchRules.Context ctx,String platform,String jobId,String title,String company,String url){
        if(DeliveryCompanyFilter.blocked(company,title))return false;
        if(jobId==null||jobId.isBlank())throw new IllegalArgumentException("岗位编号不能为空。");
        if(graduationExclusion(platform,title)!=null)return false;
        if(seen(ctx,platform,jobId))return false;
        var task=tasks.latest(platform);String taskId=task==null?null:task.id(),flowId=null,material=null;
        for(String record:db.queryForList("SELECT value_json FROM one_click_flows WHERE stage IN ('running','partial','paused') ORDER BY updated_at DESC",String.class))try{
            var flow=json.readTree(record);for(var p:flow.path("platforms"))if(p.path("platform").asText().equals(platform)&&Objects.equals(p.path("deliveryTask").asText(null),taskId)){
                flowId=flow.path("id").asText();var bound=new LinkedHashMap<String,Object>();bound.put("profileId",flow.path("profileId").asText());bound.put("profileRevision",flow.path("profileRevision").asInt());bound.put("criteriaRevision",flow.path("criteriaRevision").asInt());bound.put("onlineResume",Map.of("source","one_click_flows","platform",platform));
                if(!db.queryForList("SELECT name FROM sqlite_master WHERE type='table' AND name='one_click_attachments'",String.class).isEmpty()){
                    var files=db.queryForList("SELECT artifact_id,sha256,filename,status FROM one_click_attachments WHERE flow_id=? AND platform=?",flowId,platform);
                    if(files.size()==1)bound.put("attachment",files.getFirst());
                }
                material=json.writeValueAsString(bound);break;
            }
        }catch(java.io.IOException e){throw new IllegalStateException("投递材料绑定无法读取",e);}
        if(ctx!=null&&(!ctx.task().equals(taskId)||!ctx.flow().equals(flowId)||!ctx.platform().equals(platform)||!task.intent()))
            throw new IllegalStateException("投递任务已改变，本次操作已取消");
        return db.update("""
            INSERT INTO delivery_attempts VALUES(?,?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT(platform,job_id) DO UPDATE SET phase='submitting',receipt='用户核实未发出并允许本批重试',
                material_json=excluded.material_json,updated_at=excluded.updated_at
            WHERE delivery_attempts.phase='retry_allowed' AND delivery_attempts.flow_id=excluded.flow_id
                AND delivery_attempts.task_id=excluded.task_id AND delivery_attempts.title=excluded.title
                AND delivery_attempts.company=excluded.company
            """,platform,jobId,taskId,flowId,material,title,company,Objects.toString(url,""),"submitting","操作前检查点",Instant.now().toString())==1;
    }
    public boolean seen(String platform,String jobId){return jobId!=null&&!db.queryForList("SELECT phase FROM delivery_attempts WHERE platform=? AND job_id=?",String.class,platform,jobId).isEmpty();}
    public boolean seen(MatchRules.Context ctx,String platform,String jobId){
        if(ctx==null)return seen(platform,jobId);
        return db.queryForObject("""
            SELECT count(*) FROM delivery_attempts WHERE platform=? AND job_id=?
            AND NOT (phase='retry_allowed' AND flow_id IS ? AND task_id IS ?)
            """,Integer.class,platform,jobId,ctx.flow(),ctx.task())>0;
    }
    // Use insertion order: later reconciliation of an old job must not reorder the streak.
    public int consecutiveUnconfirmed51(){
        var current=tasks.latest("51job");
        var states=db.queryForList("""
            SELECT phase FROM delivery_attempts WHERE platform='51job' AND task_id IS ? AND phase!='submitting'
            ORDER BY rowid DESC LIMIT 3
            """,String.class,current==null?null:current.id());
        int count=0;
        for(String state:states){
            if(!"needs_review".equals(state))break;
            count++;
        }
        return count;
    }

    public int recentMissingInputs(){
        return db.queryForObject("""
          SELECT count(*) FROM (SELECT receipt FROM delivery_attempts WHERE platform='boss'
          AND task_id=? AND phase IN ('confirmed','needs_review') ORDER BY updated_at DESC LIMIT 2)
          WHERE receipt LIKE '打开沟通后未见输入框%'
          """,Integer.class,tasks.latest("boss").id());
    }
    public void beforeGreeting(String id){
        if(db.update("UPDATE delivery_attempts SET receipt='招呼语即将发送，等待本人消息回读' WHERE platform='boss' AND job_id=? AND phase='submitting'",id)!=1)
            throw new IllegalStateException("当前岗位的发送记录已变化，请核对");
    }
    public String graduationExclusion(String platform,String title){
        if(title==null||title.matches(".*(?:往届|不限届|届别不限).*"))return null;
        var matcher=java.util.regex.Pattern.compile("(?<!\\d)(20\\d{2})\\s*届").matcher(title);
        var requested=new HashSet<Integer>();while(matcher.find())requested.add(Integer.parseInt(matcher.group(1)));
        if(requested.isEmpty())return null;
        for(String record:db.queryForList("SELECT value_json FROM one_click_flows WHERE stage IN ('running','partial','paused') ORDER BY updated_at DESC",String.class))try{
            var flow=json.readTree(record);for(var p:flow.path("platforms"))if(p.path("platform").asText().equals(platform)){
                var years=new ArrayList<Integer>();
                for(var item:p.path("material").path("entries"))if(item.path("entry").path("kind").asText().equals("EDUCATION")){
                    String end=item.path("entry").path("end").asText();if(!end.matches("20\\d{2}(?:-\\d{2})?"))return null;years.add(Integer.parseInt(end.substring(0,4)));
                }
                if(!years.isEmpty()&&!requested.contains(Collections.max(years)))return "岗位限定"+requested+"届，已绑定简历的最高学历毕业年份为"+Collections.max(years);
                return null;
            }
        }catch(java.io.IOException e){throw new IllegalStateException("毕业届别核对失败",e);}
        return null;
    }
    public void confirmed(String platform,String jobId,String receipt){db.update("UPDATE delivery_attempts SET phase='confirmed',receipt=?,updated_at=? WHERE platform=? AND job_id=?",receipt,Instant.now().toString(),platform,jobId);}
    public synchronized boolean reconcileExisting(String platform,String jobId,String receipt){
        var records=db.queryForList("SELECT task_id,phase FROM delivery_attempts WHERE platform=? AND job_id=?",platform,jobId);
        if(records.isEmpty()||!Set.of("submitting","needs_review").contains(records.getFirst().get("phase")))return false;
        var current=tasks.latest(platform);boolean sameTask=current!=null&&Objects.equals(current.id(),records.getFirst().get("task_id"));
        confirmed(platform,jobId,receipt);return sameTask;
    }
    public void uncertain(String platform,String jobId,String detail){db.update("UPDATE delivery_attempts SET phase='needs_review',receipt=?,updated_at=? WHERE platform=? AND job_id=? AND phase='submitting'",detail,Instant.now().toString(),platform,jobId);}
    @org.springframework.beans.factory.annotation.Autowired(required=false) private com.getjobs.application.service.AiService ai;

    static String normalizedTitle(String text){
        return text.toLowerCase(Locale.ROOT).replaceAll("[（(【\\[].*?[）)】\\]]","").replaceAll("[\\p{P}\\s]+","");
    }
    public MatchRules.Decision evaluate(MatchRules.Context ctx,MatchRules.Job job,JobSearchCriteria criteria){
        var rules=ctx.rules();
        String skipped=rules.exclusion(job,criteria);
        if(skipped==null&&(rules.companyLimit()!=null||rules.similarJobs())){
            if(job.company().isBlank())skipped="未识别公司";
            var previous=db.queryForList("SELECT title FROM delivery_attempts WHERE flow_id=? AND company=? AND phase NOT IN ('not_sent','retry_allowed')",String.class,ctx.flow(),job.company());
            if(rules.companyLimit()!=null&&previous.size()>=rules.companyLimit())skipped="已达本批公司上限";
            if(rules.similarJobs()&&previous.stream().anyMatch(t->normalizedTitle(t).equals(normalizedTitle(job.title()))))skipped="本批已联系同公司相似职位";
        }
        var decision=skipped==null?rules.assess(ai,ctx,job):new MatchRules.Decision(false,null,skipped,null);
        db.update("INSERT OR REPLACE INTO delivery_scores VALUES(?,?,?,?,?)",ctx.task(),ctx.platform(),job.id(),decision.score(),decision.reason());
        return decision;
    }

    public record Receipt(String platform,String jobId,String title,String company,String url,String phase,
                          String receipt,String updatedAt,String outcome,Integer score,String reason,
                          String fileStatus,String fileHash){}
    public record Summary(String platform,int confirmed,int pending,int replied,int interviews,String lastConfirmed){}
    public record Band(String label,int confirmed,int replied,int interviews){}
    public record Page(List<Receipt> items,List<Summary> totals,int total,int offset,List<Band> bands){}
    public Page page(String flow,int offset){
        if(offset<0)throw new IllegalArgumentException("无效页码");
        String join=" FROM delivery_attempts a LEFT JOIN delivery_outcomes o USING(flow_id,platform,job_id) ";
        List<Summary> totals=db.query("""
            SELECT a.platform,sum(phase='confirmed'),sum(phase IN ('needs_review','submitting')),
              sum(case when phase='confirmed' AND result IN ('reply','interview') then 1 else 0 end),
              sum(case when phase='confirmed' AND result='interview' then 1 else 0 end),
              max(case when phase='confirmed' then updated_at end)
            """+join+" WHERE a.flow_id=? GROUP BY a.platform ORDER BY a.platform",
            (rs,n)->new Summary(rs.getString(1),rs.getInt(2),rs.getInt(3),rs.getInt(4),rs.getInt(5),rs.getString(6)),flow);
        var bands=db.query("""
            SELECT CASE WHEN s.score IS NULL THEN '未评分' WHEN s.score >= 80 THEN '80–100 分'
                WHEN s.score >= 60 THEN '60–79 分' ELSE '0–59 分' END AS band,
                count(*),sum(CASE WHEN o.result IN ('reply','interview') THEN 1 ELSE 0 END),
                sum(CASE WHEN o.result='interview' THEN 1 ELSE 0 END)
            """+join+"""
            LEFT JOIN delivery_scores s ON s.task_id=a.task_id AND s.platform=a.platform AND s.job_id=a.job_id
            WHERE a.flow_id=? AND a.phase='confirmed' GROUP BY band ORDER BY max(s.score) DESC
            """,(rs,n)->new Band(rs.getString(1),rs.getInt(2),rs.getInt(3),rs.getInt(4)),flow);
        var items=db.query("SELECT a.platform,a.job_id,title,company,url,phase,receipt,updated_at,o.result,s.score,s.reason,"+
                "CASE WHEN json_valid(material_json) THEN json_extract(material_json,'$.attachment.status') END,CASE WHEN json_valid(material_json) THEN substr(json_extract(material_json,'$.attachment.sha256'),1,12) END"+join+
                "LEFT JOIN delivery_scores s ON s.task_id=a.task_id AND s.platform=a.platform AND s.job_id=a.job_id "+
                "WHERE a.flow_id=? ORDER BY phase='needs_review' DESC,updated_at DESC,a.job_id LIMIT 25 OFFSET ?",
                (rs,n)->new Receipt(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getString(5),
                        rs.getString(6),rs.getString(7),rs.getString(8),rs.getString(9),(Integer)rs.getObject(10),rs.getString(11),rs.getString(12),rs.getString(13)),flow,offset);
        return new Page(items,totals,db.queryForObject("SELECT count(*) FROM delivery_attempts WHERE flow_id=?",Integer.class,flow),offset,bands);
    }
    @org.springframework.transaction.annotation.Transactional
    public synchronized void resolve(String flow,String platform,String job,String action){
        if(Set.of("reply","interview","none").contains(action)){
            if(db.update("""
                INSERT INTO delivery_outcomes(flow_id,platform,job_id,result)
                SELECT flow_id,platform,job_id,? FROM delivery_attempts WHERE flow_id=? AND platform=? AND job_id=? AND phase='confirmed'
                ON CONFLICT(flow_id,platform,job_id) DO UPDATE SET result=excluded.result
                """,action,flow,platform,job)==0)throw new IllegalStateException("未找到已确认的申请");
            return;
        }
        if("allow_retry".equals(action)){
            int rows=db.update("""
                UPDATE delivery_attempts SET phase='retry_allowed',receipt='已核实未发出，允许原任务在再次匹配时重试一次',updated_at=?
                WHERE flow_id=? AND platform=? AND job_id=? AND phase='not_sent' AND EXISTS(
                    SELECT 1 FROM one_click_flows f WHERE f.id=delivery_attempts.flow_id AND f.stage IN ('running','partial','paused'))
                """,Instant.now().toString(),flow,platform,job);
            if(rows!=1)throw new IllegalStateException("仅在原批次内允许重试已核实未发出的岗位。");
            return;
        }
        if(!Set.of("sent","not_sent").contains(action))throw new IllegalArgumentException("无效核实结果");
        boolean sent=action.equals("sent");
        String filter=" WHERE flow_id=? AND platform=? AND job_id=? AND phase='needs_review'";
        if(db.update("UPDATE delivery_attempts SET phase=?,receipt=?,updated_at=?"+filter,sent?"confirmed":"not_sent",
                sent?"用户已在网站核实成功":"用户已在网站核实未发出",Instant.now().toString(),flow,platform,job)!=1)
            throw new IllegalStateException("此回执已变化，请刷新后核对");
    }
    public synchronized int confirmedCount(String id){
        return db.queryForObject("SELECT COUNT(*) FROM delivery_attempts WHERE task_id=? AND phase='confirmed'",Integer.class,id);
    }

    public record StandaloneReceipt(String platform,String jobId,String title,String company,String phase,String receipt,String updatedAt){}
    /** Standalone attempts are not members of a one-click flow. Never auto-resend on absent receipts. */
    public List<StandaloneReceipt> standalonePending(){
        return db.query("SELECT platform,job_id,title,company,phase,receipt,updated_at FROM delivery_attempts WHERE flow_id IS NULL AND phase='needs_review' ORDER BY updated_at DESC LIMIT 200",
          (r,n)->new StandaloneReceipt(r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5),r.getString(6),r.getString(7)));
    }
    public synchronized void resolveStandalone(String platform,String id,String action){
        if(!Set.of("sent","not_sent").contains(action))throw new IllegalArgumentException("仅允许核实结果，不允许自动重试");
        boolean sent="sent".equals(action);
        if(db.update("UPDATE delivery_attempts SET phase=?,receipt=?,updated_at=? WHERE flow_id IS NULL AND platform=? AND job_id=? AND phase='needs_review'",
                sent?"confirmed":"not_sent",sent?"用户已核实网站发出":"用户已核实未发出（不会自动重发）",Instant.now().toString(),platform,id)!=1)
            throw new IllegalStateException("记录已变化，请刷新核对");
    }
    public List<Attempt> list(){return db.query("SELECT * FROM delivery_attempts ORDER BY updated_at DESC LIMIT 200",(r,n)->new Attempt(r.getString("platform"),r.getString("job_id"),r.getString("task_id"),r.getString("flow_id"),r.getString("material_json"),r.getString("title"),r.getString("company"),r.getString("url"),r.getString("phase"),r.getString("receipt"),r.getString("updated_at")));}
}
