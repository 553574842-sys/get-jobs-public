package com.getjobs.application.service;

import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;
import javax.sql.DataSource;
import java.util.*;
import java.time.Instant;

/** Durable PDF identity. The online snapshot remains a separate, independently verified material. */
@Service
public class OneClickAttachmentService {
    public record Binding(String flowId,String platform,String profileId,int profileRevision,String account,String artifactId,String sha256,String filename,String status,String updatedAt){}
    private final JdbcTemplate db;private final ResumeService resumes;private final ResumeArtifactService artifacts;private final OnlineExperienceService online;
    public OneClickAttachmentService(DataSource data,ResumeService resumes,ResumeArtifactService artifacts,OnlineExperienceService online){db=new JdbcTemplate(data);this.resumes=resumes;this.artifacts=artifacts;this.online=online;}
    @PostConstruct public void initialize(){db.execute("CREATE TABLE IF NOT EXISTS one_click_attachments(flow_id TEXT NOT NULL,platform TEXT NOT NULL,profile_id TEXT NOT NULL,profile_revision INTEGER NOT NULL,account TEXT NOT NULL,artifact_id TEXT NOT NULL,sha256 TEXT NOT NULL,filename TEXT NOT NULL,status TEXT NOT NULL,updated_at TEXT NOT NULL,PRIMARY KEY(flow_id,platform))");}
    public List<Binding> list(String flowId){return db.query("SELECT * FROM one_click_attachments WHERE flow_id=?",(r,n)->new Binding(r.getString("flow_id"),r.getString("platform"),r.getString("profile_id"),r.getInt("profile_revision"),r.getString("account"),r.getString("artifact_id"),r.getString("sha256"),r.getString("filename"),r.getString("status"),r.getString("updated_at")),flowId);}
    public synchronized Binding ensure(String flowId,ResumeProfileService.Profile profile,OnlineExperienceService.Snapshot material){
        var source=resumes.document(profile.documentId());
        if(source.revision()!=profile.sourceRevision())throw new IllegalStateException("源简历已更新，请重新同步附件。");
        var previous=list(flowId).stream().filter(b->b.platform().equals("51job")).findFirst();
        ResumeArtifactService.Artifact artifact;
        if(previous.isPresent()){
            var b=previous.get();
            if(!b.profileId().equals(profile.id())||b.profileRevision()!=profile.revision()||!b.account().equals(material.account()))throw new IllegalStateException("附件账号或简历版本已变化，请重新建立投递流程。");
            artifact=artifacts.get(b.artifactId());
            if(!artifact.sha256().equals(b.sha256())||!matches(artifact,source))throw new IllegalStateException("附件内容与当前简历不一致，请重新核对。");
        }else artifact=artifacts.list().stream().filter(a->matches(a,source)).findFirst().orElseGet(()->artifacts.fromDocument(source.id(),source.revision(),resumes.layout(source.id())));
        String filename=previous.map(Binding::filename).orElse("简历_"+artifact.sha256().substring(0,12)+".pdf");
        String status=online.ensureJob51Attachment(filename,artifacts.bytes(artifact.id()));
        var binding=new Binding(flowId,"51job",profile.id(),profile.revision(),material.account(),artifact.id(),artifact.sha256(),filename,status,Instant.now().toString());
        db.update("INSERT INTO one_click_attachments VALUES(?,?,?,?,?,?,?,?,?,?) ON CONFLICT(flow_id,platform) DO UPDATE SET status=excluded.status,updated_at=excluded.updated_at",binding.flowId(),binding.platform(),binding.profileId(),binding.profileRevision(),binding.account(),binding.artifactId(),binding.sha256(),binding.filename(),binding.status(),binding.updatedAt());
        return binding;
    }
    private boolean matches(ResumeArtifactService.Artifact a,ResumeService.Document source){
        if(a.documentId()==null)return false;
        try{var d=resumes.document(a.documentId());return d.revision()==a.documentRevision()&&(d.id().equals(source.id())||Objects.equals(d.sourceId(),source.id()))&&equivalent(d.content(),source.content());}catch(RuntimeException e){return false;}
    }
    static boolean equivalent(String a,String b){return a.replaceAll("[\\s#|｜]","").equals(b.replaceAll("[\\s#|｜]",""));}
}
