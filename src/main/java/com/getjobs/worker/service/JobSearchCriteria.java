package com.getjobs.worker.service;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/** Explicit shared search scope. Amounts are CNY/month; advertised annual pay is divided by 12. */
public record JobSearchCriteria(List<String> keywords,String city,Integer minMonthly,Integer maxMonthly,List<String> platforms) {
    public static final Set<String> SUPPORTED=Set.of("boss","liepin","51job","zhilian");
    public JobSearchCriteria {
        keywords=keywords==null?List.of():keywords.stream().filter(Objects::nonNull).map(String::strip).filter(s->!s.isEmpty()).distinct().toList();
        city=city==null?"":city.strip();platforms=platforms==null?List.of():platforms.stream().distinct().toList();
        if(keywords.isEmpty()||keywords.size()>10||keywords.stream().anyMatch(s->s.length()>100))throw new IllegalArgumentException("请填写 1–10 个岗位关键词，每个不超过 100 字。");
        if(city.isEmpty()||city.length()>80)throw new IllegalArgumentException("请选择求职城市或全国。");
        if(minMonthly!=null&&minMonthly<0||maxMonthly!=null&&maxMonthly<0||minMonthly!=null&&maxMonthly!=null&&minMonthly>maxMonthly)
            throw new IllegalArgumentException("请填写有效月薪区间（人民币元/月）。");
        if(platforms.isEmpty()||platforms.stream().anyMatch(Objects::isNull)||!SUPPORTED.containsAll(platforms))throw new IllegalArgumentException("请选择已接入的国内招聘平台。");
    }
    public record Pay(double minimum,double maximum) {}
    public static boolean matches51Title(String title,String keyword){
        String name=normalize(title);
        if(ProductTechPolicy.ACTIVE && normalize(keyword).equals("ai产品经理"))return ProductTechPolicy.role(title);
        if(!normalize(keyword).equals("ai产品经理"))
            return com.getjobs.worker.utils.JobUtils.matchesRequestedTitle(title,keyword);
        // Require a product manager role and an explicit AI domain, in either order.
        return name.contains("产品经理") && Pattern.compile("(?<![a-z])(?:ai|aigc|agent|llm)(?![a-z])|人工智能|大模型|智能体").matcher(name).find();
    }
    public String exclusion51(String title,String location,String salary){
        String name=normalize(title);
        if(keywords.stream().noneMatch(k->normalize(k).equals("ai产品经理") ? matches51Title(title,k) : name.contains(normalize(k))))
            return "岗位名称不在统一关键词范围内";
        return locationAndPay(location,salary,ProductTechPolicy.FLEXIBLE);
    }
    public String exclusion(String title,String location,String salary){
        String name=normalize(title);
        if(keywords.stream().noneMatch(k->name.contains(normalize(k))))return "岗位名称不在统一关键词范围内";
        return locationAndPay(location,salary,false);
    }
    String locationAndPay(String location,String salary,boolean includeUnknown){
        if(!national(city)&&!normalize(location).contains(normalize(cityName(city))))return "岗位城市与统一条件不符";
        if(minMonthly==null&&maxMonthly==null)return null;
        String value=normalize(salary);
        if(includeUnknown && value.matches("[-—–·*]*|面议|面谈|薪资面议|薪资面谈|薪酬面议|薪资保密|未披露|未公开|保密|未知|待定|negotiable"))return null;
        Pay pay=monthlyPay(salary);if(pay==null)return "薪资未披露或计薪单位无法按月核对";
        if(minMonthly!=null&&pay.maximum()<minMonthly||maxMonthly!=null&&pay.minimum()>maxMonthly)return "岗位薪资区间与期望月薪没有交集";
        return null;
    }
    public static boolean national(String value){return Set.of("全国","不限").contains(value);}
    public static String cityName(String value){return value.endsWith("市")?value.substring(0,value.length()-1):value;}
    private static String normalize(String text){return Normalizer.normalize(text==null?"":text,Normalizer.Form.NFKC).replaceAll("\\s+","").toLowerCase(Locale.ROOT);}
    public static Pay monthlyPay(String text){
        if(text==null||text.isBlank()||text.matches(".*(面议|面谈|/天|每天|元/日|/小时|日薪|时薪).*"))return null;
        String s=text.replaceAll("\\s+","").replaceAll("[·•]\\d+薪$","").replace("万元","万").replace("千元","千");
        boolean annual=s.startsWith("年薪")||s.endsWith("/年");s=s.replaceFirst("^(月薪|年薪|人民币|￥|¥|约)","");
        var m=Pattern.compile("^(\\d+(?:\\.\\d+)?)(万|千|[Kk]|元)?(?:[-–—~至](\\d+(?:\\.\\d+)?)(万|千|[Kk]|元)?)?(以下|以上|起)?(?:/(月|年))?$").matcher(s);
        if(!m.matches())return null;
        String left=m.group(2),right=m.group(4);if(left==null)left=right;if(right==null)right=left;
        double low=Double.parseDouble(m.group(1))*unit(left),high=m.group(3)==null?low:Double.parseDouble(m.group(3))*unit(right);
        if("以下".equals(m.group(5))){high=low;low=0;}else if(Set.of("以上","起").contains(m.group(5)==null?"":m.group(5)))high=Double.POSITIVE_INFINITY;
        if(high<low)return null;if(annual||"年".equals(m.group(6))){low/=12;high/=12;}
        return new Pay(low,high);
    }
    private static double unit(String value){if(value==null||value.equals("元"))return 1;return value.equals("万")?10000:1000;}
}
