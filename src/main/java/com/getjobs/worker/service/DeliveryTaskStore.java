package com.getjobs.worker.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Durable task checkpoints. Safe boundaries may resume; interrupted sends require reconciliation. */
@Service
public class DeliveryTaskStore {
    public record Saved(String id,String platform,String phase,String message,long startedAt,long updatedAt,long nextRunAt,
                        int confirmed,int rounds,boolean intent,String scope) {}
    private final JdbcTemplate db;private final ObjectMapper json;
    public DeliveryTaskStore(DataSource source,ObjectMapper json){db=new JdbcTemplate(source);this.json=json;}
    @PostConstruct public void initialize(){
        db.execute("CREATE TABLE IF NOT EXISTS delivery_tasks(id TEXT PRIMARY KEY,platform TEXT NOT NULL,phase TEXT NOT NULL,message TEXT NOT NULL,started_at INTEGER NOT NULL,updated_at INTEGER NOT NULL,next_run_at INTEGER NOT NULL,confirmed INTEGER NOT NULL,rounds INTEGER NOT NULL,intent INTEGER NOT NULL,scope_hash TEXT)");
        db.execute("CREATE TABLE IF NOT EXISTS delivery_cursor(task_id TEXT PRIMARY KEY,scope TEXT NOT NULL,page_no INTEGER NOT NULL,position INTEGER NOT NULL,job_id TEXT NOT NULL)");
        db.execute("CREATE TABLE IF NOT EXISTS delivery_visited(task_id TEXT NOT NULL,job_id TEXT NOT NULL,PRIMARY KEY(task_id,job_id))");
        db.execute("CREATE INDEX IF NOT EXISTS delivery_tasks_platform_updated ON delivery_tasks(platform,updated_at DESC)");
    }
    // Cursor rows contain only search positions and public job identifiers.
    public SearchCursor cursor(String id){return new SearchCursor(db,id);}
    /** Excludes unstable list position/anchor: repeated results are not progress. */
    String progressStamp(String id){
        if(id==null)return "";
        var scopes=db.query("SELECT scope,page_no FROM delivery_cursor WHERE task_id=?",(r,n)->r.getString(1)+"|"+r.getInt(2),id);
        return (scopes.isEmpty()?"@start":scopes.getFirst())+"|"+db.queryForObject("SELECT count(*) FROM delivery_visited WHERE task_id=?",Integer.class,id);
    }
    public Saved latest(String platform){return db.query("SELECT * FROM delivery_tasks WHERE platform=? ORDER BY updated_at DESC,rowid DESC LIMIT 1",(r,n)->new Saved(r.getString("id"),r.getString("platform"),r.getString("phase"),r.getString("message"),r.getLong("started_at"),r.getLong("updated_at"),r.getLong("next_run_at"),r.getInt("confirmed"),r.getInt("rounds"),r.getInt("intent")!=0,r.getString("scope_hash")),platform).stream().findFirst().orElse(null);}
    public void save(Saved s){db.update("INSERT INTO delivery_tasks VALUES(?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET phase=excluded.phase,message=excluded.message,updated_at=excluded.updated_at,next_run_at=excluded.next_run_at,confirmed=excluded.confirmed,rounds=excluded.rounds,intent=excluded.intent,scope_hash=excluded.scope_hash",
            s.id(),s.platform(),s.phase(),s.message(),s.startedAt(),s.updatedAt(),s.nextRunAt(),s.confirmed(),s.rounds(),s.intent()?1:0,s.scope());}
    public List<Saved> history(){return db.query("SELECT * FROM delivery_tasks ORDER BY updated_at DESC,rowid DESC LIMIT 100",(r,n)->new Saved(r.getString("id"),r.getString("platform"),r.getString("phase"),r.getString("message"),r.getLong("started_at"),r.getLong("updated_at"),r.getLong("next_run_at"),r.getInt("confirmed"),r.getInt("rounds"),r.getInt("intent")!=0,r.getString("scope_hash")));}
    String scope(Object value){try{
        var tree=json.valueToTree(value);return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(sort(tree))));
    }catch(Exception e){throw new IllegalArgumentException("投递范围无法核对",e);}}
    private com.fasterxml.jackson.databind.JsonNode sort(com.fasterxml.jackson.databind.JsonNode value){
        if(value.isObject()){var result=json.createObjectNode();var keys=new TreeSet<String>();value.fieldNames().forEachRemaining(keys::add);for(String key:keys)result.set(key,sort(value.get(key)));return result;}
        if(value.isArray()){var result=json.createArrayNode();value.forEach(item->result.add(sort(item)));return result;}return value;
    }
}
