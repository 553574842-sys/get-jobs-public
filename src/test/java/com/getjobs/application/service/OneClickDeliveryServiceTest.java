package com.getjobs.application.service;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.getjobs.application.service.OnlineExperienceService.*;
import com.getjobs.worker.service.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class OneClickDeliveryServiceTest {
    @TempDir Path dir;SingleConnectionDataSource data;OneClickDeliveryService service;
    ResumeProfileService profiles=mock(ResumeProfileService.class);OnlineExperienceService online=mock(OnlineExperienceService.class);
    OnlineExperienceBatchService batches=mock(OnlineExperienceBatchService.class);JobSearchPreferencesService preferences=mock(JobSearchPreferencesService.class);
    JobPlatformService worker=mock(JobPlatformService.class);DefaultListableBeanFactory beans=new DefaultListableBeanFactory();
    @BeforeEach void setup(){data=new SingleConnectionDataSource("jdbc:sqlite:"+dir.resolve("flow.db"),true);when(worker.getPlatformName()).thenReturn("51job");when(worker.getStatus()).thenReturn(Map.of("isLoggedIn",true,"phase","idle"));beans.registerSingleton("51job",worker);when(profiles.requireCurrent("p",3)).thenReturn(new ResumeProfileService.Profile("p","d",17,3,true,List.of()));service=new OneClickDeliveryService(data,new ObjectMapper(),profiles,online,batches,preferences,beans.getBeanProvider(JobPlatformService.class));service.initialize();}
    @AfterEach void close(){service.close();data.destroy();}
    @Test void repeatedCreateRetainsTheSameFlowAndStopSurvivesRestart(){
        var a=service.create("p",3,List.of("51job"));assertEquals(a.id(),service.create("p",3,List.of("51job")).id());
        assertThrows(IllegalStateException.class,()->service.conditions(a.id(),new JobSearchCriteria(List.of("AI产品经理"),"北京",15000,25000,List.of("51job"))));
        assertEquals("stopped",service.stop(a.id()).stage());
        var restart=new OneClickDeliveryService(data,new ObjectMapper(),profiles,online,batches,preferences,beans.getBeanProvider(JobPlatformService.class));restart.initialize();try{assertEquals("stopped",restart.get(a.id()).stage());verify(worker,never()).executeDelivery(any());}finally{restart.close();}
    }
    @Test void sourceChangesAndUnsupportedSelectionsAreRejectedBeforeAnyWebsiteWrite(){
        assertThrows(IllegalArgumentException.class,()->service.create("p",3,List.of("51job","51job")));
        when(profiles.requireCurrent("p",2)).thenThrow(new Pause("source_changed","source changed"));
        assertThrows(Pause.class,()->service.create("p",2,List.of("51job")));verifyNoInteractions(online,batches);
        when(worker.isRunning()).thenReturn(true);assertThrows(IllegalStateException.class,()->service.create("p",3,List.of("51job")));
    }
    @Test void changedWebsiteMaterialPreventsStartingAndRepeatedStartDoesNotCreateAnotherTask()throws Exception{
        service.close();var json=new ObjectMapper();var db=new org.springframework.jdbc.core.JdbcTemplate(data);
        var material=new Snapshot("account",List.of(),"online-cv");
        var flow=new OneClickDeliveryService.Flow("flow","p",3,"ready",1,List.of(new OneClickDeliveryService.PlatformFlow("51job","synced","ok","batch",material,null,0)),"now","now");
        db.update("INSERT INTO one_click_flows VALUES(?,?,?,?,?)",flow.id(),flow.profileId(),flow.stage(),json.writeValueAsString(flow),"now");
        var criteria=new JobSearchCriteria(List.of("AI产品经理"),"北京",15000,25000,List.of("51job"));
        when(preferences.current()).thenReturn(new JobSearchPreferencesService.Saved(1,criteria,"now",List.of(),List.of(),List.of("51job")));
        when(online.snapshot("51job")).thenReturn(new Snapshot("another-account",List.of(),"online-cv"));
        assertThrows(IllegalStateException.class,()->service.start("flow"));verify(worker,never()).executeDelivery(any());
        // A persisted running parent is idempotent even when its original HTTP response was lost.
        var running=new OneClickDeliveryService.Flow("flow","p",3,"running",1,flow.platforms(),"now","now");
        db.update("UPDATE one_click_flows SET stage=?,value_json=? WHERE id='flow'","running",json.writeValueAsString(running));
        assertEquals(running,service.start("flow"));verify(worker,never()).executeDelivery(any());
    }
    @Test void unifiedFlowOnlyAcceptsBossAnd51Job(){
        var error=assertThrows(IllegalArgumentException.class,()->service.create("p",3,List.of("liepin")));
        assertTrue(error.getMessage().contains("Boss"));
        assertDoesNotThrow(()->service.create("p",3,List.of("boss","51job")));
    }
    @Test void conditionsRejectUnsupportedPlatformsAndMultipleKeywords()throws Exception{
        var json=new ObjectMapper();var db=new org.springframework.jdbc.core.JdbcTemplate(data);
        var material=new Snapshot("account",List.of(),"online-cv");
        var flow=new OneClickDeliveryService.Flow("flow","p",3,"conditions",0,List.of(new OneClickDeliveryService.PlatformFlow("51job","synced","ok","batch",material,null,0)),"now","now");
        db.update("INSERT INTO one_click_flows VALUES(?,?,?,?,?)",flow.id(),flow.profileId(),flow.stage(),json.writeValueAsString(flow),"now");
        assertThrows(IllegalArgumentException.class,()->service.conditions("flow",new JobSearchCriteria(List.of("AI产品经理"),"北京",null,null,List.of("liepin"))));
        assertThrows(IllegalArgumentException.class,()->service.conditions("flow",new JobSearchCriteria(List.of("AI","产品经理"),"北京",null,null,List.of("51job"))));
        verifyNoInteractions(online);
    }
}
