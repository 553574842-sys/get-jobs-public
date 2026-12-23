package com.getjobs.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.getjobs.worker.service.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class JobSearchPreferencesServiceTest {
    @TempDir Path directory;
    SingleConnectionDataSource data; JdbcTemplate db; JobSearchPreferencesService service;
    DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
    final List<String> platforms=List.of("boss","liepin","51job","zhilian");
    @BeforeEach void setup(){
        data=new SingleConnectionDataSource("jdbc:sqlite:"+directory.resolve("scope.db"),true);db=new JdbcTemplate(data);
        for(String table:List.of("boss_config","liepin_config","job51_config","zhilian_config")){
            db.execute("CREATE TABLE "+table+"(id INTEGER PRIMARY KEY,keywords TEXT,city_code TEXT,city TEXT,job_area TEXT,salary TEXT,salary_code TEXT,expected_salary_min INTEGER,expected_salary_max INTEGER,greeting TEXT,resume_name TEXT,updated_at TEXT)");
            db.update("INSERT INTO "+table+"(id,keywords,greeting,resume_name) VALUES(1,'旧岗位','保留原招呼','保留原附件.pdf')");
        }
        for(String table:List.of("boss_option","liepin_option","job51_option","zhilian_option")){
            db.execute("CREATE TABLE "+table+"(id INTEGER PRIMARY KEY,type TEXT,name TEXT,code TEXT)");
            db.update("INSERT INTO "+table+"(type,name,code) VALUES(?,?,?)",table.equals("job51_option")?"jobArea":"city","北京","101");
            db.update("INSERT INTO "+table+"(type,name,code) VALUES('salary','10-20K','01'),('salary','20-30K','02'),('salary','3K以下','03')");
        }
        connect();
    }
    void connect(){service=new JobSearchPreferencesService(data,new ObjectMapper(),beans.getBeanProvider(JobPlatformService.class));service.initialize();}
    @AfterEach void close(){data.destroy();}
    JobSearchCriteria criteria(){return new JobSearchCriteria(List.of("AI产品经理","Agent产品经理"),"北京市",15000,30000,platforms);}
    @Test void appliesFourScopesAtomicallyAndPreservesUnrelatedConfigAcrossRestart(){
        var saved=service.save(0,criteria());assertEquals(List.of(),saved.appliedPlatforms());
        assertThrows(IllegalStateException.class,()->service.boundCriteria("boss"));
        var applied=service.apply(saved.revision(),platforms);assertEquals(new HashSet<>(platforms),new HashSet<>(applied.appliedPlatforms()));
        assertEquals("北京",db.queryForObject("SELECT city_code FROM boss_config",String.class));
        assertEquals("[\"北京\"]",db.queryForObject("SELECT job_area FROM job51_config",String.class));
        assertEquals("",db.queryForObject("SELECT salary_code FROM liepin_config",String.class));
        assertEquals("[\"10-20K\",\"20-30K\"]",db.queryForObject("SELECT salary FROM boss_config",String.class));
        for(String table:List.of("boss_config","liepin_config","job51_config","zhilian_config")){
            assertEquals("保留原招呼",db.queryForObject("SELECT greeting FROM "+table,String.class));
            assertEquals("保留原附件.pdf",db.queryForObject("SELECT resume_name FROM "+table,String.class));
        }
        connect();assertEquals(criteria(),service.boundCriteria("zhilian"));
        db.update("UPDATE zhilian_config SET city_code='上海'");
        assertThrows(IllegalStateException.class,()->service.boundCriteria("zhilian"));
        assertFalse(service.current().appliedPlatforms().contains("zhilian"));
        assertEquals(criteria(),service.boundCriteria("boss"));
    }
    @Test void anUnmappedPlatformPreventsEveryPlatformWrite(){
        db.update("DELETE FROM liepin_option WHERE type='city'");
        var saved=service.save(0,criteria());assertFalse(saved.mappings().stream().filter(m->m.platform().equals("liepin")).findFirst().orElseThrow().ready());
        assertThrows(IllegalStateException.class,()->service.apply(saved.revision(),platforms));
        assertEquals("旧岗位",db.queryForObject("SELECT keywords FROM boss_config",String.class));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM job_search_bindings",Integer.class));
    }
    @Test void rejectsConcurrentRevisionAndRunningTasks(){
        service.save(0,criteria());assertThrows(IllegalStateException.class,()->service.save(0,criteria()));
        var running=mock(JobPlatformService.class);when(running.getPlatformName()).thenReturn("boss");when(running.isRunning()).thenReturn(true);beans.registerSingleton("running",running);
        assertThrows(IllegalStateException.class,()->service.apply(1,platforms));
        assertThrows(IllegalStateException.class,()->service.save(1,criteria()));
        assertEquals("旧岗位",db.queryForObject("SELECT keywords FROM boss_config",String.class));
    }
    @Test void aLaterDraftInvalidatesOlderBindingsAndDoesNotStartExcludedPlatforms(){
        service.save(0,criteria());service.apply(1,platforms);
        service.save(1,new JobSearchCriteria(List.of("数据产品经理"),"全国",null,null,List.of("51job")));
        assertThrows(IllegalStateException.class,()->service.boundCriteria("boss"));
        assertThrows(IllegalStateException.class,()->service.boundCriteria("51job"));
        service.apply(2,List.of("51job"));assertNull(service.boundCriteria("51job").exclusion("数据产品经理","上海","面议"));
    }
}
