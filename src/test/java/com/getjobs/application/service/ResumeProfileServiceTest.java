package com.getjobs.application.service;

import com.fasterxml.jackson.databind.*;
import com.getjobs.application.service.OnlineExperienceService.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ResumeProfileServiceTest {
    @TempDir Path directory;SQLiteDataSource data;ObjectMapper json=new ObjectMapper();ResumeService resumes;ResumeProfileService profiles;
    String body="• 需求分析　已确认原文  两个空格。";
    String content="教育经历\n示例大学｜2019-2024\n建筑学 本科\n工作经历\n示例公司｜产品经理｜2026.07–至今\n"+body+"\n实习经历\n示例实习公司｜实习生｜2025.01–2025.03\n"+body+"\n项目经历\n示例工具｜个人项目｜2026.11\n"+body;
    @BeforeEach void setup(){
        data=new SQLiteDataSource();data.setUrl("jdbc:sqlite:"+directory.resolve("profiles.db"));resumes=mock(ResumeService.class);
        when(resumes.document("source")).thenReturn(document(17,content));profiles=new ResumeProfileService(data,json,resumes);profiles.initialize();
    }
    ResumeService.Document document(int revision,String text){return new ResumeService.Document("source","已确认简历",text,"MASTER",null,null,revision,"created","updated");}
    ResumeProfileService.Draft draft(Kind kind,String name,String role,String start,String end,int line,int last){
        var entry=json.valueToTree(new Entry(kind,name,role,start,end,kind==Kind.EDUCATION?"建筑学 本科":body,"","",false));
        // The actual parser fingerprints original date spelling before Entry normalizes it.
        ((com.fasterxml.jackson.databind.node.ObjectNode)entry).put("start",start).put("end",end);
        String title=content.split("\n")[line-1];return new ResumeProfileService.Draft(title,entry,new SourceRef("source",17,ResumeProfileService.fingerprint(entry),line,last));
    }
    List<ResumeProfileService.Draft> all(){return List.of(draft(Kind.EDUCATION,"示例大学","","2019","2024",2,3),draft(Kind.WORK,"示例公司","产品经理","2026.07","至今",5,6),draft(Kind.INTERNSHIP,"示例实习公司","实习生","2025.01","2025.03",8,9),draft(Kind.PROJECT,"示例工具","","2026.11","2026.11",11,12));}
    Entry completeEducation(){return new Entry(Kind.EDUCATION,"示例大学","","2019-09","2024-06","建筑学 本科","","",false,"本科","建筑学","");}
    @Test void fourKindsAndExplicitCorrectionsPersistAcrossRestartWithoutRewritingTheSource(){
        var p=profiles.loadOrCreate("source",17,all());assertEquals(4,p.items().size());assertEquals(Set.of(Kind.EDUCATION,Kind.WORK,Kind.INTERNSHIP,Kind.PROJECT),new HashSet<>(p.items().stream().map(r->r.entry().kind()).toList()));
        var id=p.items().getFirst().source().entryId();var saved=profiles.update(p.id(),1,List.of(new ResumeProfileService.Edit(id,completeEducation())));
        assertEquals(2,saved.revision());assertEquals(id,saved.items().getFirst().source().entryId());assertEquals("2019",saved.items().getFirst().original().start());
        var restart=new ResumeProfileService(data,json,resumes);restart.initialize();var recovered=restart.loadOrCreate("source",17,all());
        assertEquals(p.id(),recovered.id());assertEquals(completeEducation(),recovered.items().getFirst().entry());assertEquals("",recovered.items().getFirst().original().degree());
        assertEquals(body,recovered.items().get(1).entry().description());assertEquals(content,resumes.document("source").content());
        assertTrue(mockingDetails(resumes).getInvocations().stream().allMatch(call->call.getMethod().getName().equals("document")));
    }
    @Test void staleProfilesAndConflictingEditsAreRejectedBeforeBrowserWork(){
        var p=profiles.loadOrCreate("source",17,all());var old=p.items().getFirst();profiles.update(p.id(),1,List.of(new ResumeProfileService.Edit(old.source().entryId(),completeEducation())));
        assertThrows(Pause.class,()->profiles.validate(old.source(),old.entry()));
        assertThrows(Pause.class,()->profiles.update(p.id(),1,List.of(new ResumeProfileService.Edit(old.source().entryId(),old.entry()))));
        var latest=profiles.get(p.id()).items().getFirst();profiles.validate(latest.source(),latest.entry());
        when(resumes.document("source")).thenReturn(document(18,content+"\n补充原文"));
        assertFalse(profiles.get(p.id()).sourceCurrent());assertThrows(Pause.class,()->profiles.validate(latest.source(),null));
        var browser=mock(com.getjobs.worker.manager.PlaywrightManager.class);var online=new OnlineExperienceService(browser);ReflectionTestUtils.setField(online,"profiles",profiles);
        assertEquals("source_changed",online.preview("51job",List.of(new Input(latest.entry(),"",false,latest.source()))).status());verifyNoInteractions(browser);
    }
    @Test void anEntryFromADifferentDocumentOrAnUnrelatedLineCannotClaimSourceProvenance(){
        var d=all().getFirst();var foreign=new ResumeProfileService.Draft(d.title(),d.entry(),new SourceRef("another",17,d.source().entryId(),2,3));
        assertThrows(IllegalArgumentException.class,()->profiles.loadOrCreate("source",17,List.of(foreign)));
        var wrongLine=new ResumeProfileService.Draft(d.title(),d.entry(),new SourceRef("source",17,d.source().entryId(),5,6));
        assertThrows(IllegalArgumentException.class,()->profiles.loadOrCreate("source",17,List.of(wrongLine)));
        assertThrows(IllegalArgumentException.class,()->profiles.loadOrCreate("source",17,List.of(d,d)));assertTrue(profiles.list().isEmpty());
    }
    @Test void sourceChangesCreateANewProfileAndKeepTheEarlierConfirmedArchive(){
        var old=profiles.loadOrCreate("source",17,all());profiles.update(old.id(),1,List.of(new ResumeProfileService.Edit(old.items().getFirst().source().entryId(),completeEducation())));
        when(resumes.document("source")).thenReturn(document(18,content));
        var drafts=all().stream().map(d->new ResumeProfileService.Draft(d.title(),d.entry(),new SourceRef("source",18,d.source().entryId(),d.source().startLine(),d.source().endLine()))).toList();
        var current=profiles.loadOrCreate("source",18,drafts);assertNotEquals(old.id(),current.id());assertEquals("2019",current.items().getFirst().entry().start());
        assertEquals(completeEducation(),profiles.get(old.id()).items().getFirst().entry());assertEquals(2,profiles.list().size());
    }
}
