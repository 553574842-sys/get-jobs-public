package com.getjobs.application.service;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class OneClickAttachmentServiceTest {
    @TempDir Path dir;
    @Test void bindsOnlyEquivalentSourcePdfAndKeepsTheBindingAfterRestart(){
        var data=new SingleConnectionDataSource("jdbc:sqlite:"+dir.resolve("attachments.db"),true);
        var resumes=mock(ResumeService.class);var artifacts=mock(ResumeArtifactService.class);var online=mock(OnlineExperienceService.class);
        var source=new ResumeService.Document("source","本人","# 测试候选人\n项目 A 18/20","MASTER",null,null,17,"now","now");
        var formatted=new ResumeService.Document("version","本人","测试候选人\n\n### 项目 A 18/20","VERSION","source",null,1,"now","now");
        when(resumes.document("source")).thenReturn(source);when(resumes.document("version")).thenReturn(formatted);
        var artifact=new ResumeArtifactService.Artifact("pdf","本人","DOCUMENT","version",1,"blue",2,6,"a".repeat(64),"now");
        when(artifacts.list()).thenReturn(List.of(artifact));when(artifacts.get("pdf")).thenReturn(artifact);when(artifacts.bytes("pdf")).thenReturn(new byte[]{1,2,3});
        when(online.ensureJob51Attachment("简历_aaaaaaaaaaaa.pdf",new byte[]{1,2,3})).thenReturn("已上传");
        var profile=new ResumeProfileService.Profile("p","source",17,3,true,List.of());var snapshot=new OnlineExperienceService.Snapshot("account",List.of(),"简历1");
        var service=new OneClickAttachmentService(data,resumes,artifacts,online);service.initialize();
        var b=service.ensure("flow",profile,snapshot);assertEquals("pdf",b.artifactId());assertEquals("a".repeat(64),b.sha256());
        var restart=new OneClickAttachmentService(data,resumes,artifacts,online);restart.initialize();assertEquals(b,restart.list("flow").getFirst());
        assertThrows(IllegalStateException.class,()->restart.ensure("flow",profile,new OnlineExperienceService.Snapshot("other",List.of())));
        verify(artifacts,never()).fromDocument(anyString(),anyInt(),any());data.destroy();
    }
    @Test void formattingEquivalenceNeverIgnoresChangedNumbersOrWords(){
        assertTrue(OneClickAttachmentService.equivalent("### 项目A\n18/20","项目A 18/20"));
        assertFalse(OneClickAttachmentService.equivalent("项目A 18/20","项目A 20/20"));
        assertFalse(OneClickAttachmentService.equivalent("模拟工单","工单"));
    }
}
