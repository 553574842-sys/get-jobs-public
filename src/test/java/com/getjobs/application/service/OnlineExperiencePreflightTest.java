package com.getjobs.application.service;

import com.getjobs.application.service.OnlineExperienceService.*;
import com.getjobs.application.service.OnlineExperiencePreflight.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class OnlineExperiencePreflightTest {
    static Input education(String id,String start,String end){return new Input(new Entry(Kind.EDUCATION,"示例大学","",start,end,"原文","","",false,"本科","建筑学",""),"",false,new SourceRef("doc",3,id,1,5));}
    static Preview unknown(){return new Preview("login_required","请登录",null,List.of(),List.of());}
    @Test void reportsMissingMonthsWhilePreservingAWebsiteLoginBlockerAndTheOriginalInput(){
        Input input=education("edu","2019","2024");var selections=List.of(new Selection("boss",List.of(input)),new Selection("51job",List.of(input)));
        var report=OnlineExperiencePreflight.collect(selections,List.of(new PlatformResult("boss",unknown()),new PlatformResult("51job",unknown())));
        assertEquals(Set.of("start","end"),new HashSet<>(report.gaps().stream().map(Gap::field).toList()));
        assertTrue(report.gaps().stream().allMatch(g->g.platforms().equals(List.of("51job"))));
        assertEquals("2019",input.entry().start());assertEquals("login_required",report.platforms().getFirst().preview().status());
    }
    @Test void deduplicatesBySourceIdentityEvenWhenPlatformEntryOrderDiffers(){
        var first=education("first","","");var second=education("second","2019-09","2024-06");
        var selections=List.of(new Selection("boss",List.of(first,second)),new Selection("51job",List.of(second,first)));
        var report=OnlineExperiencePreflight.collect(selections,List.of(new PlatformResult("boss",unknown()),new PlatformResult("51job",unknown())));
        assertEquals(2,report.gaps().size());assertTrue(report.gaps().stream().allMatch(g->g.source().entryId().equals("first")&&g.platforms().size()==2));
    }
    @Test void usesResolvedWebsiteFieldsAndReportsAReversedRangeBeforeWriting(){
        var original=education("edu","2024-09","2023-06");var effective=new Entry(Kind.EDUCATION,"示例大学","","2024-09","2023-06","","","",false,"本科","建筑学","全日制");
        var existing=new Existing("edu",effective);var preview=new Preview("ready",null,"token",List.of(existing),List.of(new Change(0,Action.BLOCKED,existing,effective,"日期错误")));
        var report=OnlineExperiencePreflight.collect(List.of(new Selection("51job",List.of(original))),List.of(new PlatformResult("51job",preview)));
        assertEquals(1,report.gaps().size());assertEquals("end",report.gaps().getFirst().field());
    }
}
