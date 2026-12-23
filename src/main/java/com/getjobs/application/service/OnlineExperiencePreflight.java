package com.getjobs.application.service;

import com.getjobs.application.service.OnlineExperienceService.*;
import java.util.*;

/** Groups known required facts across platform previews; it does not invent missing facts. */
public final class OnlineExperiencePreflight {
    public record Selection(String platform,List<Input> entries) {}
    public record PlatformResult(String platform,Preview preview) {}
    public record Gap(int index,String entryKey,SourceRef source,String field,String label,List<String> platforms,String message) {}
    public record Report(List<PlatformResult> platforms,List<Gap> gaps) {}
    private OnlineExperiencePreflight() {}

    public static Report collect(List<Selection> selections,List<PlatformResult> results){
        Map<String,Gap> grouped=new LinkedHashMap<>();
        for(int s=0;s<selections.size();s++){
            Selection selection=selections.get(s);Preview preview=results.get(s).preview();
            for(int i=0;i<selection.entries().size();i++){
                Input input=selection.entries().get(i);if(input==null||input.entry()==null)continue;
                final int index=i;Change change=preview.changes().stream().filter(c->c.index()==index).findFirst().orElse(null);
                Entry e=change!=null&&change.after()!=null?change.after():input.entry();
                boolean supported=Set.of("boss","51job").contains(selection.platform());
                if(!supported)continue; // Do not ask users to supply facts for forms not yet implemented.
                Map<String,Gap> fields=new LinkedHashMap<>();
                boolean education=e.kind()==Kind.EDUCATION,project=e.kind()==Kind.PROJECT;
                if(e.kind()==null)add(fields,i,"kind","经历类型",selection.platform(),"请选择教育、工作、实习或项目。");
                if(e.name().isBlank())add(fields,i,"name",education?"学校名称":project?"项目名称":"公司名称",selection.platform(),"填写实际名称。");
                String date=education&&selection.platform().equals("boss")?"[1-9]\\d{3}(?:-(?:0[1-9]|1[0-2]))?":"[1-9]\\d{3}-(?:0[1-9]|1[0-2])";
                if(!e.start().matches(date))add(fields,i,"start",education?"入学时间":"开始时间",selection.platform(),selection.platform().equals("51job")?"需要真实年月 YYYY-MM。":"教育可填年份，其他经历需年月。");
                if(!e.end().equals("至今")&&!e.end().matches(date))add(fields,i,"end",education?"毕业时间":"结束时间",selection.platform(),selection.platform().equals("51job")?"需要真实年月 YYYY-MM 或至今。":"教育可填年份，其他经历需年月。");
                if(e.start().matches(date)&&e.end().matches(date)){
                    String start=education&&selection.platform().equals("boss")?e.start().substring(0,4):e.start();
                    String end=education&&selection.platform().equals("boss")?e.end().substring(0,4):e.end();
                    if(end.compareTo(start)<0)add(fields,i,"end",education?"毕业时间":"结束时间",selection.platform(),"结束时间不能早于开始时间。");
                }
                if(education){
                    if(e.degree().isBlank())add(fields,i,"degree","学历",selection.platform(),"填写已取得或在读学历。");
                    if(e.major().isBlank())add(fields,i,"major","专业",selection.platform(),"填写实际专业。");
                    // During a login failure the existing record is unknown. Leave this for a confirmed ADD.
                    if(change!=null&&change.before()==null&&e.educationType().isBlank())add(fields,i,"educationType","就读形式",selection.platform(),"新增教育需要全日制或非全日制等实际形式。");
                }else{
                    if((!project||selection.platform().equals("boss"))&&e.role().isBlank())add(fields,i,"role",project?"项目角色":"职位名称",selection.platform(),"填写本人实际角色。");
                    if(e.description().isBlank())add(fields,i,"description","经历描述",selection.platform(),"补充本人实际工作或项目内容。");
                    int max=selection.platform().equals("51job")?2000:3000;
                    if(e.description().length()>max)add(fields,i,"description","经历描述",selection.platform(),"该平台最多 "+max+" 字，请先调整内容。");
                    if(!project&&selection.platform().equals("boss")&&change!=null&&(change.before()==null||!change.before().entry().name().equals(e.name()))&&e.industry().isBlank())add(fields,i,"industry","所属行业",selection.platform(),"BOSS 新增工作/实习需要选择行业。");
                }
                String entryKey=input.source()==null?selection.platform()+":"+i:input.source().documentId()+":"+input.source().entryId();
                for(Gap gap:fields.values()){
                    String key=entryKey+":"+gap.field();Gap prior=grouped.get(key);var sites=new ArrayList<String>();
                    if(prior!=null)sites.addAll(prior.platforms());if(!sites.contains(selection.platform()))sites.add(selection.platform());
                    String message=prior==null||prior.message().equals(gap.message())?gap.message():prior.message()+" "+gap.message();
                    grouped.put(key,new Gap(gap.index(),entryKey,input.source(),gap.field(),gap.label(),List.copyOf(sites),message));
                }
            }
        }
        return new Report(List.copyOf(results),List.copyOf(grouped.values()));
    }
    private static void add(Map<String,Gap> grouped,int index,String field,String label,String platform,String message){
        String key=index+":"+field;Gap before=grouped.get(key);var sites=new ArrayList<String>();
        if(before!=null)sites.addAll(before.platforms());if(!sites.contains(platform))sites.add(platform);
        grouped.put(key,new Gap(index,"",null,field,label,List.copyOf(sites),before==null?message:before.message().equals(message)?message:before.message()+" "+message));
    }
}
