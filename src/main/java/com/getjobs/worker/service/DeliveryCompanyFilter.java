package com.getjobs.worker.service;
import java.text.Normalizer;
import java.util.Locale;
public final class DeliveryCompanyFilter {
  private static final String[] DENY="字节 字節 bytedance 抖音 tiktok 飞书 飛書 larksuite 火山引擎 火山小视频 volcengine byteplus 今日头条 今日頭條 toutiao 剪映 capcut 豆包 番茄小说 番茄免费小说 西瓜视频 巨量引擎 大力教育 朝夕光年 有竹居 微播视界 北京空间变换 北京字跳 北京量子跃动 北京星云创迹 北京时光荏苒 北京大眼星空 北京引力弹弓 北京潜龙在渊 幸福里 懂车帝 皮皮虾 小荷健康 轻颜相机 醒图 汽水音乐 picosdk picoxr 北京小鸟看看 nuverse 扣子空间 字跳网络 seedance".split(" ");
  private static String norm(String x) {
    return x==null ? "" : Normalizer.normalize(x,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
  }
  public static boolean blocked(String company, String... labels) {
    if (!enabled()) return false;
    return excluded(company,labels);
  }
  public static boolean enabled(){ return !ProductTechPolicy.ALL_EMPLOYERS && (ProductTechPolicy.ACTIVE || Boolean.getBoolean("getjobs.exclude-byte")); }
  static boolean excluded(String company,String... labels) {
    String name=norm(company);
    if(name.equals("lark"))return true;
    if(name.isBlank()||name.matches(".*(保密|未知|匿名|未公开|未披露|某公司|某知名|代招|confidential|未透露).*|null|undefined|公司|某.*")||company.contains("**"))return true;
    StringBuilder fields=new StringBuilder(name);
    for(String s:labels)fields.append('|').append(norm(s));
    for(String word:DENY)if(fields.indexOf(word)>=0){
      System.getLogger("DeliveryCompanyFilter").log(System.Logger.Level.INFO,"本轮已排除匹配项 "+word);return true;
    }
    return false;
  }
}