package com.getjobs.worker.service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Opt-in for this local workspace. Read once so a running task cannot change scope. */
public final class ProductTechPolicy {
    private ProductTechPolicy() {}
    public static final boolean ACTIVE=Files.isRegularFile(Path.of("db","product-tech.enabled"));
    public static final boolean ALL_EMPLOYERS=ACTIVE && Files.isRegularFile(Path.of("db","all-employers.enabled"));
    public static final boolean FLEXIBLE=ALL_EMPLOYERS && Files.isRegularFile(Path.of("db","flexible-ai.enabled"));
    private static final Pattern EXPLICIT_AI=Pattern.compile("(?<![a-z])(ai|agent|llm|aigc)(?![a-z])|人工智能|智能体|大模型|具身智能");
    static boolean explicitAiRole(String title){
        return openRole(title) && (EXPLICIT_AI.matcher(clean(title)).find()
            || EXPLICIT_AI.matcher(Normalizer.normalize(title,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)).find());
    }
    public static boolean titleSufficient(String title){
        return FLEXIBLE && explicitAiRole(title);
    }
    private static final Set<String> DIRECT=Set.of(
        "月之暗面","moonshotai","minimax","智谱","智谱ai","面壁智能","阶跃星辰","影刀","影刀rpa","实在智能","秘塔","秘塔科技","monica",
        "小米","小米集团","追觅","追觅科技","石头科技","影石","影石insta360","大疆","大疆创新","dji","美团","小红书","快手","快手科技","京东","京东集团","网易",
        "宇树科技","智元机器人","自变量机器人","泡泡玛特","瑞幸","瑞幸咖啡","keep","蔚来","蔚来汽车","理想汽车",
        "百度","百度在线","shopee","滴滴","滴滴出行","腾讯","阿里巴巴","阿里云","360集团","作业帮","猿辅导","boss直聘");
    private static final Pattern SERVICE=Pattern.compile("数字化承建|交付服务|软件服务商|外包|驻场|驻点开发|派遣|外派|猎头|代招|人力资源|人才服务|管理咨询|系统集成|政企信息化|政务信息化|交付中心|it服务|软件定制|客户定制|银行核心|保险核心|金融软件|erp实施|实施顾问|售前方案|项目验收|客户现场|项目制交付");
    private static final Pattern PRODUCT=Pattern.compile("自研产品|自有产品|旗下产品|自主研发.{0,15}(产品|平台|机器人|模型)|[万亿](名|位)?用户|月活用户|日活用户|消费电子品牌|智能硬件品牌|通用大模型研发");
    private static final Pattern DOMAIN=Pattern.compile("(?<![a-z])(ai|aigc|agent|llm)(?![a-z])|人工智能|智能体|大模型|智能硬件|具身智能|机器人");
    private static final Pattern WORK=Pattern.compile("产品(设计|规划|定义|迭代|研发|体验|功能|策略|路线|优化)|用户(需求|调研|研究|体验|反馈|增长)|原型设计|需求分析|模型评测|功能迭代|产品从0到1");
    private static String clean(String s){
        return Normalizer.normalize(s==null?"":s,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{Cf}]+","");
    }
    public static java.util.List<String> searches(java.util.List<String> configured){
        if(!ACTIVE || configured.stream().noneMatch(k->clean(k).equals("ai产品经理")))return configured;
        var queries=new java.util.LinkedHashSet<>(java.util.List.of("AI应用产品经理","Agent产品经理","智能硬件产品经理","AI Native产品经理","AI创新业务产品经理"));
        queries.addAll(configured);
        return java.util.List.copyOf(queries);
    }
    public static boolean forbidden(String name,String intro){
        String n=clean(name), info=clean(intro);
        return n.isBlank() || DeliveryCompanyFilter.excluded(name,intro)||n.contains("某")||n.contains("知名公司")||n.contains("...")||n.contains("金科")||n.contains("金融")||n.contains("银行")||n.contains("保险")||SERVICE.matcher(n+" "+info).find();
    }
    public static boolean company(String name,String intro){
        if(name==null || forbidden(name,intro))return false;
        String n=clean(name), info=clean(intro);
        return DIRECT.contains(n)||PRODUCT.matcher(info).find();
    }
    public static String evidence(String intro,String profile,String jd){
        // Only explicit first-party ownership counts in the vacancy itself.
        String full=intro+" "+profile;
        if(clean(jd).matches(".*(本公司|公司|我们)(的)?(自主研发|自研|自有|旗下)(的)?(ai|智能|大模型|智能体)?(产品|平台|机器人|应用).*"))
            full+=" 自研产品";
        return full;
    }
    public static boolean role(String title){
        String t=clean(title);
        if(ALL_EMPLOYERS)return openRole(title);
        return t.contains("产品经理") && DOMAIN.matcher(t).find() && !SERVICE.matcher(t).find()
            && !t.matches(".*(项目交付|售前|实施经理|解决方案销售|客户经理|银行系统|保险系统|erp).*");
    }
    static boolean openRole(String title){
        String t=clean(title);
        String words=Normalizer.normalize(title==null?"":title,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        return t.contains("产品经理") && (DOMAIN.matcher(t).find() || DOMAIN.matcher(words).find())
            && !t.matches(".*(售前|实施经理|解决方案销售|客户经理).*");
    }
    static boolean matchesWork(String title,String description){
        String jd=clean(description);
        return openRole(title) && jd.length()>=30 && WORK.matcher(jd).find()
            && (DOMAIN.matcher(jd).find() || DOMAIN.matcher(description.toLowerCase(Locale.ROOT)).find());
    }
    public static boolean matchesListing(String name,String intro,String title,String description){
        if(titleSufficient(title))return true;
        return ALL_EMPLOYERS ? matchesWork(title,description) : accepts(name,intro,title,description);
    }
    public static boolean accepts(String name,String intro,String title,String description){
        String jd=clean(description);
        return company(name,intro)&&role(title)&&jd.length()>=30
            && !DeliveryCompanyFilter.excluded(name,title,jd)
            && !SERVICE.matcher(jd).find() && !jd.matches(".*(项目交付|定制开发|招投标|客户实施|政企项目|erp系统).*")
            && DOMAIN.matcher(jd).find() && WORK.matcher(jd).find();
    }
}
