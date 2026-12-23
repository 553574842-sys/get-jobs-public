package com.getjobs.application.service;

import com.fasterxml.jackson.databind.*;
import com.getjobs.application.service.OnlineExperienceService.*;
import jakarta.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

/** Durable parsed records and explicit field corrections. The source résumé is never rewritten. */
@Service
public class ResumeProfileService {
    public record Draft(String title,JsonNode entry,SourceRef source) {}
    public record Row(String title,Entry entry,Entry original,SourceRef source) {}
    public record Profile(String id,String documentId,int sourceRevision,int revision,boolean sourceCurrent,List<Row> items) {}
    public record Edit(String entryId,Entry entry) {}
    private final JdbcTemplate db;private final ObjectMapper json;private final ResumeService resumes;private final TransactionTemplate tx;
    public ResumeProfileService(DataSource source,ObjectMapper json,ResumeService resumes){this.db=new JdbcTemplate(source);this.json=json;this.resumes=resumes;tx=new TransactionTemplate(new DataSourceTransactionManager(source));}
    @PostConstruct public void initialize(){
        db.execute("CREATE TABLE IF NOT EXISTS resume_profiles(id TEXT PRIMARY KEY,document_id TEXT NOT NULL,source_revision INTEGER NOT NULL,source_sha256 TEXT NOT NULL,revision INTEGER NOT NULL,created_at TEXT NOT NULL,updated_at TEXT NOT NULL,UNIQUE(document_id,source_revision))");
        db.execute("CREATE TABLE IF NOT EXISTS resume_profile_entries(profile_id TEXT NOT NULL,entry_id TEXT NOT NULL,ordinal INTEGER NOT NULL,title TEXT NOT NULL,entry_json TEXT NOT NULL,original_json TEXT NOT NULL,source_json TEXT NOT NULL,PRIMARY KEY(profile_id,entry_id),UNIQUE(profile_id,ordinal))");
    }
    public List<Profile> list(){return db.queryForList("SELECT id FROM resume_profiles ORDER BY updated_at DESC LIMIT 100",String.class).stream().map(this::get).toList();}
    public synchronized Profile loadOrCreate(String documentId,int sourceRevision,List<Draft> items){
        var source=resumes.document(documentId);if(source.revision()!=sourceRevision)throw changed();
        var existing=db.queryForList("SELECT id FROM resume_profiles WHERE document_id=? AND source_revision=?",String.class,documentId,sourceRevision);
        if(!existing.isEmpty()){var profile=get(existing.getFirst());if(!profile.sourceCurrent())throw changed();return profile;}
        if(items==null||items.isEmpty()||items.size()>100)throw invalid("请选择包含 1–100 条已解析经历的简历。");
        String[] lines=source.content().replace("\r\n","\n").replace('\r','\n').split("\n",-1);Set<String> ids=new HashSet<>();
        for(Draft item:items){
            if(item==null||item.entry()==null||item.source()==null||item.title()==null||item.title().length()>1000)throw invalid("解析条目不完整，请重新选择简历。");
            SourceRef ref=item.source();Entry entry=convert(item.entry());
            if(!Objects.equals(ref.documentId(),documentId)||!Objects.equals(ref.revision(),sourceRevision)||ref.startLine()<1||ref.endLine()<ref.startLine()||ref.endLine()>lines.length)throw invalid("解析条目的原文位置或版本不一致。");
            if(!Objects.equals(ref.entryId(),fingerprint(item.entry()))||!ids.add(ref.entryId()))throw invalid("经历标识缺失或重复，请先核对原文中的重复条目。");
            // Verify the claimed title occurs at the recorded boundary, rather than trusting an unrelated line range.
            String header=lines[ref.startLine()-1].strip().replaceFirst("^#{1,6}[ \\t]+","").replace("**","").strip();
            if(!header.equals(item.title()))throw invalid("经历标题与原文位置不符，请重新解析。");
        }
        String id=UUID.randomUUID().toString();
        return tx.execute(status->{
            String now=Instant.now().toString();db.update("INSERT INTO resume_profiles VALUES(?,?,?,?,?,?,?)",id,documentId,sourceRevision,sha256(source.content()),1,now,now);
            for(int i=0;i<items.size();i++){
                Draft d=items.get(i);SourceRef r=d.source();var original=convert(d.entry());
                db.update("INSERT INTO resume_profile_entries VALUES(?,?,?,?,?,?,?)",id,r.entryId(),i,d.title(),encode(original),encode(original),encode(new SourceRef(documentId,sourceRevision,r.entryId(),r.startLine(),r.endLine())));
            }
            return get(id);
        });
    }
    public Profile get(String id){
        var data=db.queryForList("SELECT * FROM resume_profiles WHERE id=?",id);if(data.isEmpty())throw invalid("经历档案不存在，请重新选择简历。");
        var row=data.getFirst();String documentId=(String)row.get("document_id");int sourceRevision=((Number)row.get("source_revision")).intValue(),revision=((Number)row.get("revision")).intValue();
        boolean current;try{var source=resumes.document(documentId);current=source.revision()==sourceRevision&&sha256(source.content()).equals(row.get("source_sha256"));}catch(RuntimeException e){current=false;}
        List<Row> entries=db.query("SELECT * FROM resume_profile_entries WHERE profile_id=? ORDER BY ordinal",(r,n)->{
            var ref=decode(r.getString("source_json"),SourceRef.class);return new Row(r.getString("title"),decode(r.getString("entry_json"),Entry.class),decode(r.getString("original_json"),Entry.class),
                    new SourceRef(ref.documentId(),ref.revision(),ref.entryId(),ref.startLine(),ref.endLine(),id,revision));},id);
        return new Profile(id,documentId,sourceRevision,revision,current,entries);
    }
    public synchronized Profile update(String id,int expectedRevision,List<Edit> edits){
        return tx.execute(status->{
            Profile profile=requireCurrent(id,expectedRevision);
            if(edits==null||edits.isEmpty()||edits.size()>100||edits.stream().anyMatch(e->e==null||e.entryId()==null||e.entry()==null))throw invalid("请选择要保存的经历字段。");
            Set<String> ids=new HashSet<>();Map<String,Row> entries=new HashMap<>();profile.items().forEach(r->entries.put(r.source().entryId(),r));int changed=0;
            for(Edit edit:edits){
                if(!ids.add(edit.entryId())||!entries.containsKey(edit.entryId()))throw invalid("经历条目已变化，请重新读取档案。");
                if(encode(edit.entry()).length()>70000)throw invalid("这条经历内容过长。");
                if(!entries.get(edit.entryId()).entry().equals(edit.entry()))changed+=db.update("UPDATE resume_profile_entries SET entry_json=? WHERE profile_id=? AND entry_id=?",encode(edit.entry()),id,edit.entryId());
            }
            if(changed>0)db.update("UPDATE resume_profiles SET revision=revision+1,updated_at=? WHERE id=?",Instant.now().toString(),id);
            return get(id);
        });
    }
    public Profile requireCurrent(String id,int revision){var p=get(id);if(!p.sourceCurrent()||p.revision()!=revision)throw changed();return p;}
    public void validate(SourceRef ref,Entry input){
        if(ref==null)return;
        try{
            var source=resumes.document(ref.documentId());if(!Objects.equals(source.revision(),ref.revision()))throw changed();
            if(ref.profileId()!=null){
                if(ref.profileRevision()==null)throw changed();Profile profile=requireCurrent(ref.profileId(),ref.profileRevision());
                if(!profile.documentId().equals(ref.documentId())||profile.sourceRevision()!=ref.revision())throw changed();
                Row row=profile.items().stream().filter(r->r.source().entryId().equals(ref.entryId())).findFirst().orElseThrow(ResumeProfileService::changed);
                if(!Objects.equals(row.source(),ref)||input!=null&&!row.entry().equals(input))throw changed();
            }
        }catch(Pause e){throw e;}catch(RuntimeException e){throw changed();}
    }
    static String fingerprint(JsonNode entry){
        String text=String.join("|",List.of("kind","name","role","start","end").stream().map(k->entry.path(k).asText("")).toList());
        int hash=0x811c9dc5;for(int p=0;p<text.length();){int point=text.codePointAt(p);hash=(hash^text.charAt(p))*16777619;p+=Character.charCount(point);}return Integer.toUnsignedString(hash,16);
    }
    static String sha256(String text){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
    private Entry convert(JsonNode n){try{var value=n.deepCopy();if(value.path("kind").asText("").isEmpty())((com.fasterxml.jackson.databind.node.ObjectNode)value).putNull("kind");return json.treeToValue(value,Entry.class);}catch(Exception e){throw invalid("经历字段格式不正确。");}}
    private String encode(Object o){try{return json.writeValueAsString(o);}catch(Exception e){throw new IllegalStateException(e);}}
    private <T>T decode(String s,Class<T> t){try{return json.readValue(s,t);}catch(Exception e){throw new IllegalStateException("经历档案无法读取",e);}}
    private static Pause changed(){return new Pause("source_changed","简历或补充资料已更新，请重新载入资料并预览本批变更。");}
    private static IllegalArgumentException invalid(String message){return new IllegalArgumentException(message);}
}
