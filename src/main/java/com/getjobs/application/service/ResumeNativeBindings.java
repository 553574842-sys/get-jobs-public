package com.getjobs.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.getjobs.application.service.OnlineExperienceService.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import javax.sql.DataSource;
import java.util.*;

/** Reuses an explicitly selected native record only in its original account and résumé. */
@Service
public class ResumeNativeBindings {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final ResumeProfileService profiles;
    public ResumeNativeBindings(DataSource source,ObjectMapper json,ResumeProfileService profiles){
        db=new JdbcTemplate(source);this.json=json;this.profiles=profiles;
    }
    List<Input> resolve(String platform,List<Input> inputs,Snapshot current){
        var history=db.queryForList("SELECT t.snapshot,i.change_json,i.status FROM online_experience_tasks t JOIN online_experience_items i ON i.task_id=t.id WHERE t.platform=? ORDER BY t.updated_at DESC,i.rowid DESC",platform);
        return inputs.stream().map(input->{
            if(input==null||input.source()==null||input.source().profileId()==null||input.distinctEntry()
                    ||input.targetId()!=null&&!input.targetId().isBlank())return input;
            var source=input.source();
            var original=profiles.requireCurrent(source.profileId(),source.profileRevision()).items().stream()
                    .filter(r->r.source().entryId().equals(source.entryId())).findFirst().orElseThrow().original();
            // A later explicit company/role correction takes precedence over a saved website alias.
            if(!input.entry().name().equals(original.name())||!input.entry().role().equals(original.role()))return input;
            for(var row:history){
                try{
                    var old=json.readValue((String)row.get("change_json"),Change.class);
                    if(old.source()==null||!Objects.equals(old.source().documentId(),source.documentId())
                            ||!Objects.equals(old.source().revision(),source.revision())||!Objects.equals(old.source().entryId(),source.entryId()))continue;
                    var snapshot=json.readValue((String)row.get("snapshot"),Snapshot.class);
                    if(!OnlineExperienceService.sameOwner(snapshot,current))continue;
                    Existing target=null;
                    if(old.before()!=null)target=current.entries().stream().filter(e->e.id().equals(old.before().id())).findFirst().orElse(null);
                    if(target==null&&Set.of("verified","unchanged").contains(row.get("status"))){
                        var matches=current.entries().stream().filter(e->OnlineExperienceService.sameFields(e.entry(),old.after())).toList();
                        if(matches.size()==1)target=matches.getFirst();
                    }
                    if(target==null)continue;
                    Entry e=input.entry(),nativeEntry=target.entry();
                    return new Input(new Entry(e.kind(),nativeEntry.name(),nativeEntry.role(),e.start(),e.end(),e.description(),
                            e.achievement(),e.industry(),e.simulated(),e.degree(),e.major(),e.educationType()),target.id(),false,source);
                }catch(java.io.IOException failure){throw new IllegalStateException("已保存的网站对应关系无法读取",failure);}
            }
            // A unique exact school identifies a correction to that school, including corrected dates.
            if(input.entry().kind()==Kind.EDUCATION){
                var schools=current.entries().stream().filter(e->e.entry().kind()==Kind.EDUCATION&&e.entry().name().equals(input.entry().name())).toList();
                if(schools.size()==1)return new Input(input.entry(),schools.getFirst().id(),false,source);
            }
            return input;
        }).toList();
    }
}
