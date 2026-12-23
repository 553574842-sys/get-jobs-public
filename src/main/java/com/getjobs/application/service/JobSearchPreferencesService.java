package com.getjobs.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.getjobs.worker.service.JobPlatformService;
import com.getjobs.worker.service.JobSearchCriteria;
import jakarta.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import javax.sql.DataSource;
import java.time.Instant;
import java.util.*;

/** A saved common scope, with selective platform updates and immutable applied snapshots. */
@Service
public class JobSearchPreferencesService {
    public record Saved(int revision,JobSearchCriteria criteria,String updatedAt,List<Mapping> mappings,List<String> cities,List<String> appliedPlatforms) {}
    public record Mapping(String platform,boolean ready,Map<String,Object> fields,List<String> notes) {}
    private record Native(String table,String options,String cityType,String cityField,String salaryField) {}
    private record Option(String name,String code) {}
    private static final Map<String,Native> NATIVE=Map.of(
            "boss",new Native("boss_config","boss_option","city","city_code","salary"),
            "liepin",new Native("liepin_config","liepin_option","city","city","salary_code"),
            "51job",new Native("job51_config","job51_option","jobArea","job_area","salary"),
            "zhilian",new Native("zhilian_config","zhilian_option","city","city_code","salary"));
    private final JdbcTemplate db;private final ObjectMapper json;private final TransactionTemplate transaction;
    private final ObjectProvider<JobPlatformService> tasks;
    public JobSearchPreferencesService(DataSource source,ObjectMapper json,ObjectProvider<JobPlatformService> tasks){
        db=new JdbcTemplate(source);this.json=json;this.tasks=tasks;transaction=new TransactionTemplate(new DataSourceTransactionManager(source));
    }
    @PostConstruct public void initialize(){
        db.execute("CREATE TABLE IF NOT EXISTS job_search_preferences(id INTEGER PRIMARY KEY CHECK(id=1),revision INTEGER NOT NULL,value_json TEXT NOT NULL,updated_at TEXT NOT NULL)");
        db.execute("CREATE TABLE IF NOT EXISTS job_search_bindings(platform TEXT PRIMARY KEY,revision INTEGER NOT NULL,criteria_json TEXT NOT NULL,scope_json TEXT NOT NULL,updated_at TEXT NOT NULL)");
    }
    public Saved current(){
        var values=db.queryForList("SELECT revision,value_json,updated_at FROM job_search_preferences WHERE id=1");
        if(values.isEmpty())return new Saved(0,null,null,List.of(),cities(JobSearchCriteria.SUPPORTED),List.of());
        var row=values.getFirst();var criteria=decode((String)row.get("value_json"),JobSearchCriteria.class);
        int revision=((Number)row.get("revision")).intValue();List<String> applied=new ArrayList<>();
        for(String platform:criteria.platforms()){
            var binding=db.queryForList("SELECT revision,scope_json FROM job_search_bindings WHERE platform=?",platform);
            if(!binding.isEmpty()&&((Number)binding.getFirst().get("revision")).intValue()==revision&&encode(scope(platform)).equals(binding.getFirst().get("scope_json")))applied.add(platform);
        }
        return new Saved(revision,criteria,(String)row.get("updated_at"),plan(criteria),cities(criteria.platforms()),List.copyOf(applied));
    }
    public synchronized Saved save(int expectedRevision,JobSearchCriteria criteria){
        if(criteria==null)throw new IllegalArgumentException("请填写求职条件。");
        if(tasks.orderedStream().anyMatch(t->criteria.platforms().contains(t.getPlatformName())&&t.isRunning()))throw new IllegalStateException("选定平台有任务运行，请停止后再修改统一条件。");
        transaction.executeWithoutResult(status->{
            int revision=revision();if(expectedRevision!=revision)throw new IllegalStateException("统一求职条件已更新，请重新读取。");
            db.update("INSERT INTO job_search_preferences(id,revision,value_json,updated_at) VALUES(1,?,?,?) ON CONFLICT(id) DO UPDATE SET revision=excluded.revision,value_json=excluded.value_json,updated_at=excluded.updated_at",
                    revision+1,encode(criteria),Instant.now().toString());
        });return current();
    }
    public synchronized Saved apply(int expectedRevision,List<String> selected){
        transaction.executeWithoutResult(status->{
            Saved saved=current();if(saved.criteria()==null||saved.revision()!=expectedRevision)throw new IllegalStateException("请先保存并核对最新求职条件。");
            if(selected==null||selected.isEmpty()||selected.stream().anyMatch(Objects::isNull)||!saved.criteria().platforms().containsAll(selected)||selected.stream().distinct().count()!=selected.size())
                throw new IllegalArgumentException("请选择统一条件中的目标平台。");
            if(tasks.orderedStream().anyMatch(t->selected.contains(t.getPlatformName())&&t.isRunning()))throw new IllegalStateException("选定平台有投递任务运行，请停止后再修改条件。");
            List<Mapping> mappings=plan(saved.criteria()).stream().filter(m->selected.contains(m.platform())).toList();
            if(mappings.stream().anyMatch(m->!m.ready()))throw new IllegalStateException("有平台无法映射当前城市，请先处理，未修改任何平台条件。");
            for(Mapping mapping:mappings){
                Native target=NATIVE.get(mapping.platform());Map<String,Object> fields=mapping.fields();
                var ids=db.queryForList("SELECT id FROM "+target.table()+" ORDER BY id LIMIT 1",Long.class);
                if(ids.isEmpty()){
                    String names=String.join(",",fields.keySet());String placeholders=String.join(",",Collections.nCopies(fields.size(),"?"));
                    db.update("INSERT INTO "+target.table()+" ("+names+") VALUES("+placeholders+")",fields.values().toArray());
                }else{
                    String assignments=fields.keySet().stream().map(k->k+"=?").reduce((a,b)->a+","+b).orElseThrow();
                    List<Object> args=new ArrayList<>(fields.values());args.add(ids.getFirst());
                    db.update("UPDATE "+target.table()+" SET "+assignments+",updated_at=CURRENT_TIMESTAMP WHERE id=?",args.toArray());
                }
                db.update("INSERT INTO job_search_bindings(platform,revision,criteria_json,scope_json,updated_at) VALUES(?,?,?,?,?) ON CONFLICT(platform) DO UPDATE SET revision=excluded.revision,criteria_json=excluded.criteria_json,scope_json=excluded.scope_json,updated_at=excluded.updated_at",
                        mapping.platform(),saved.revision(),encode(saved.criteria()),encode(scope(mapping.platform())),Instant.now().toString());
            }
        });return current();
    }
    /** Bind once per delivery round; a later manual platform edit must not silently widen the scope. */
    public JobSearchCriteria boundCriteria(String platform){
        var bindings=db.queryForList("SELECT criteria_json,scope_json FROM job_search_bindings WHERE platform=?",platform);
        var saved=current();
        if(saved.criteria()!=null&&!saved.criteria().platforms().contains(platform))throw new IllegalStateException("该平台不在本次统一求职条件的选择范围内。");
        if(saved.criteria()!=null&&saved.criteria().platforms().contains(platform)&&!saved.appliedPlatforms().contains(platform))throw new IllegalStateException("统一条件尚未应用到该平台，请先核对并应用。");
        if(bindings.isEmpty())return null;var row=bindings.getFirst();
        if(!encode(scope(platform)).equals(row.get("scope_json")))throw new IllegalStateException("平台条件与统一条件不一致，请重新核对并应用统一条件。");
        return decode((String)row.get("criteria_json"),JobSearchCriteria.class);
    }
    public List<Mapping> plan(JobSearchCriteria c){
        List<Mapping> result=new ArrayList<>();
        for(String platform:c.platforms()){
            Native target=NATIVE.get(platform);List<String> notes=new ArrayList<>();Map<String,Object> fields=new LinkedHashMap<>();
            fields.put("keywords",encode(c.keywords()));
            List<Option> matching=JobSearchCriteria.national(c.city())?List.of(new Option("全国","0")):options(target,target.cityType()).stream()
                    .filter(o->JobSearchCriteria.cityName(o.name()).equals(JobSearchCriteria.cityName(c.city()))).distinct().toList();
            if(matching.size()!=1){result.add(new Mapping(platform,false,Map.of(),List.of("该平台的城市选项未能唯一匹配："+c.city())));continue;}
            String city=JobSearchCriteria.national(c.city())?"":matching.getFirst().name();
            fields.put(target.cityField(),platform.equals("51job")?encode(city.isEmpty()?List.of():List.of(city)):city);
            List<String> salary=new ArrayList<>();
            if(c.minMonthly()!=null||c.maxMonthly()!=null)for(Option option:options(target,"salary")){
                var range=JobSearchCriteria.monthlyPay(option.name());if(range!=null&&(c.minMonthly()==null||range.maximum()>=c.minMonthly())
                        &&(c.maxMonthly()==null||range.minimum()<=c.maxMonthly()))salary.add(option.name());
            }
            // These two engines support a list of known salary buckets. Other engines leave
            // coarse salary search unrestricted and enforce the exact common scope before sending.
            fields.put(target.salaryField(),Set.of("boss","51job").contains(platform)?encode(salary):"");
            if(platform.equals("boss")){fields.put("expected_salary_min",c.minMonthly()==null?0:c.minMonthly()/1000);fields.put("expected_salary_max",c.maxMonthly()==null?0:(c.maxMonthly()+999)/1000);}
            if(c.minMonthly()!=null||c.maxMonthly()!=null)notes.add("匹配与期望月薪有交集的岗位，未披露薪资或计薪单位不明确的岗位会跳过；年薪按 12 个月折算。");
            result.add(new Mapping(platform,true,Collections.unmodifiableMap(fields),List.copyOf(notes)));
        }
        return List.copyOf(result);
    }
    private Map<String,Object> scope(String platform){
        Native target=NATIVE.get(platform);if(target==null)throw new IllegalArgumentException("不支持的平台。");
        List<String> keys=new ArrayList<>(List.of("keywords",target.cityField(),target.salaryField()));
        if(platform.equals("boss"))keys.addAll(List.of("expected_salary_min","expected_salary_max"));
        var rows=db.queryForList("SELECT "+String.join(",",keys)+" FROM "+target.table()+" ORDER BY id LIMIT 1");
        Map<String,Object> result=new LinkedHashMap<>();for(String key:keys)result.put(key,rows.isEmpty()?null:rows.getFirst().get(key));return result;
    }
    private List<Option> options(Native target,String type){return db.query("SELECT name,code FROM "+target.options()+" WHERE type=? ORDER BY id",(r,n)->new Option(r.getString(1),r.getString(2)),type);}
    private List<String> cities(Collection<String> selected){
        Set<String> common=null;for(String platform:selected){Native target=NATIVE.get(platform);Set<String> names=new TreeSet<>();
            for(Option option:options(target,target.cityType()))if(option.name()!=null&&!Set.of("不限","全国").contains(option.name()))names.add(JobSearchCriteria.cityName(option.name()));
            if(common==null)common=names;else common.retainAll(names);}
        List<String> result=new ArrayList<>();result.add("全国");if(common!=null)result.addAll(common);return List.copyOf(result);
    }
    private int revision(){var rows=db.queryForList("SELECT revision FROM job_search_preferences WHERE id=1",Integer.class);return rows.isEmpty()?0:rows.getFirst();}
    private String encode(Object value){try{return json.writeValueAsString(value);}catch(Exception e){throw new IllegalArgumentException("求职条件格式无效",e);}}
    private <T>T decode(String value,Class<T> type){try{return json.readValue(value,type);}catch(Exception e){throw new IllegalStateException("已保存的求职条件无法读取",e);}}
}
