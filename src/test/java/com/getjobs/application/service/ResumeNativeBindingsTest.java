package com.getjobs.application.service;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.getjobs.application.service.OnlineExperienceService.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class ResumeNativeBindingsTest {
    @Test void savedAliasIsScopedToAccountResumeAndSourceAndNeverOverridesALaterCompanyCorrection(){
        try(var data=new SingleConnectionDataSource("jdbc:sqlite::memory:",true)){
            var json=new ObjectMapper();var store=new OnlineExperienceTaskStore(data,json);store.initialize();var profiles=mock(ResumeProfileService.class);
            var canonical=new Entry(Kind.WORK,"品牌简称","AI 产品经理","2026-07","至今","新内容","","",false);
            var nativeEntry=new Entry(Kind.WORK,"既有完整公司名","AI产品经理","2026-07","至今","旧内容","","",false);
            var target=new Existing("native-id",nativeEntry);var source=new SourceRef("d",17,"e",1,2,"p",3);
            when(profiles.requireCurrent("p",3)).thenReturn(new ResumeProfileService.Profile("p","d",17,3,true,List.of(new ResumeProfileService.Row("t",canonical,canonical,source))));
            var snapshot=new Snapshot("account-a",List.of(target),"cv-a");store.create("batch","token",new BatchSelection("51job",snapshot,List.of(new Change(0,Action.UPDATE,target,nativeEntry,null,source))));
            var service=new ResumeNativeBindings(data,json,profiles);var input=new Input(canonical,null,false,source);
            var mapped=service.resolve("51job",List.of(input),snapshot).getFirst();assertEquals("native-id",mapped.targetId());assertEquals(nativeEntry.name(),mapped.entry().name());assertEquals("新内容",mapped.entry().description());
            assertNull(service.resolve("51job",List.of(input),new Snapshot("account-b",List.of(target),"cv-a")).getFirst().targetId());
            assertNull(service.resolve("51job",List.of(input),new Snapshot("account-a",List.of(target),"cv-b")).getFirst().targetId());
            var changed=new Entry(Kind.WORK,"用户新确认公司","AI 产品经理","2026-07","至今","新内容","","",false);
            assertEquals(changed,service.resolve("51job",List.of(new Input(changed,null,false,source)),snapshot).getFirst().entry());
        }
    }
}
