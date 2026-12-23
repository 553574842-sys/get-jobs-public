package com.getjobs.worker.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class SearchCursorStabilityTest {
    @TempDir Path dir;
    DeliveryTaskStore store;
    @BeforeEach void setup(){var ds=new SQLiteDataSource();ds.setUrl("jdbc:sqlite:"+dir.resolve("test.db"));store=new DeliveryTaskStore(ds,new ObjectMapper());store.initialize();}
    @Test void duplicateOnlyPageStillSavesCheckpoint(){
        var c=store.cursor("task"); c.finish("123"); c.at("scope",5,0,"@page");
        c.at("scope",5,19,"123"); assertTrue(c.visited("123"));
        var recovered=store.cursor("task"); assertTrue(recovered.visited("123"));assertEquals(5,recovered.page());assertEquals("123",recovered.anchor());
    }
    @Test void nextKeywordIsDurableAndHistoryRemains(){
        var c=store.cursor("task");c.at("A",29,19,"1");c.finish("1");c.nextScope("B");
        var r=store.cursor("task"); assertFalse(r.accepts("A"));assertTrue(r.accepts("B"));assertEquals(1,r.page());assertTrue(r.visited("1"));
    }
    @Test void repeatedAnchorsAreNotProgress(){
        var c=store.cursor("task");c.at("A",5,1,"1");c.finish("1");String initial=store.progressStamp("task");
        c.at("A",5,2,"2");assertEquals(initial,store.progressStamp("task"));c.at("A",6,0,"@page");assertNotEquals(initial,store.progressStamp("task"));
    }
    @Test void stagnantSlicesStopWithoutSending(){
        var state=new DeliveryTaskState("51job",1);state.attach(store);var calls=new AtomicInteger();
        state.execute(m->{},()->{calls.incrementAndGet();return new DeliveryTaskState.Round(0,null,true);});
        assertEquals(3,calls.get());assertEquals("blocked",state.snapshot().get("phase"));
    }
}
