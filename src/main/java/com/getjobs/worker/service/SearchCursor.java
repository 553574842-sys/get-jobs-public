package com.getjobs.worker.service;

import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;

/** A search pass can span many browser time slices. Never use a changing list index as identity. */
public final class SearchCursor {
    private final JdbcTemplate db;
    private final String task;
    private final Set<String> visited=new HashSet<>();
    private String scope="";
    private int page=1, position;
    private String anchor="";

    SearchCursor(JdbcTemplate db,String task) {
        this.db=db;
        this.task=task;
        db.query("SELECT scope,page_no,position,job_id FROM delivery_cursor WHERE task_id=?",rs->{
            scope=rs.getString(1);
            page=rs.getInt(2);
            position=rs.getInt(3);
            anchor=rs.getString(4);
        },task);
        visited.addAll(db.queryForList("SELECT job_id FROM delivery_visited WHERE task_id=?",String.class,task));
    }

    public boolean accepts(String key){return scope.isEmpty()||scope.equals(key);}
    public int page(){return page;}
    public int position(){return position;}
    public String anchor(){return anchor;}
    public boolean visited(String id){return visited.contains(id);}

    public void at(String scope,int page,int position,String job){
        if(job==null||job.isBlank())return;
        db.update("INSERT INTO delivery_cursor VALUES(?,?,?,?,?) ON CONFLICT(task_id) DO UPDATE SET scope=excluded.scope,page_no=excluded.page_no,position=excluded.position,job_id=excluded.job_id",
                task,scope,page,position,job);
    }
    public void finish(String id){
        if(id!=null&&!id.isBlank()&&visited.add(id))
            db.update("INSERT OR IGNORE INTO delivery_visited VALUES(?,?)",task,id);
    }
    public void nextScope(){
        db.update("DELETE FROM delivery_cursor WHERE task_id=?",task);
        scope="";page=1;position=0;anchor="";
    }
    /** Persist the next scope before yielding; no empty checkpoint between keywords. */
    public void nextScope(String next){
        if(next==null||next.isBlank()){nextScope();return;}
        at(next,1,0,"@list");
        scope=next;page=1;position=0;anchor="@list";
    }
    public void complete(){
        nextScope();
        db.update("DELETE FROM delivery_visited WHERE task_id=?",task);
        visited.clear();
    }
}
