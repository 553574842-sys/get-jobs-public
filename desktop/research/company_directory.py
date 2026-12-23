"""Search the cleaned Companies House export, with optional sourced project references."""

import csv
import json
import os
import re
import sqlite3
from contextlib import closing
from functools import lru_cache
from pathlib import Path
from threading import Lock
from uuid import uuid4

ROOT = Path(__file__).resolve().parent
EXPORT = Path(os.environ.get("GETJOBS_COMPANY_DIRECTORY", ROOT.parents[1] / "companies-house-export")).resolve()
SOURCE = EXPORT / "output_uk"
INDEX = Path(os.environ.get("GETJOBS_COMPANY_INDEX", SOURCE / "company_index.sqlite3")).resolve()
INPUT_FILES = ("uk_micro_entity.csv", "uk_small.csv", "uk_full_group.csv")
UNFILED_ACCOUNTS_FILE = "uk_no_accounts_filed.csv"
INDEX_VERSION = 2
INDEX_READ_ONLY = os.environ.get("GETJOBS_COMPANY_INDEX_READ_ONLY") == "1"
INDEX_LOCK = Lock()
RESULT_LIMIT = 100
RECOGNITION_LEVELS = frozenset({"public", "industry"})
EVENT_PLANNER = "event-planner"
EVENT_PLANNING_TAG = "活动策划"
UK = {"英国", "uk", "gb", "united kingdom"}
COMMON_TAGS = {"财务/会计", "人事/行政"}
TAG_SIGNALS = {
    "AI/算法": "(?<![A-Za-z])AI(?![A-Za-z])|人工智能|大模型|机器学习|深度学习|算法|自然语言|视觉识别",
    "产品经理": "产品经理|产品专员|产品助理|产品管理|产品$",
    "人事/行政": "人力资源|人事|行政|后勤|招聘|HR",
    "程序员": "后端|前后端|全栈|程序员|软件|系统开发|^技术$|IT/互联网",
    "前端开发": "前端|Web开发",
    "移动开发": "移动开发|Android|iOS|小程序",
    "数据/BI": "数据|商业分析|BI|统计",
    "运维/IT支持": "运维|技术支持|信息安全|网络工程",
    "测试": "测试|质量保证",
    "财务/会计": "财务|会计|出纳|总账|对账|成本核算",
    "审计/税务": "审计|税务",
    "金融/投资": "金融|投融资|投资|证券|基金|并购|资产|财富|风控",
    "银行": "银行|信贷|柜员",
    "保险": "保险|精算",
    "硬件/电子": "半导体|电子|芯片|硬件|嵌入式|单片机|FPGA|PCB|集成电路",
    "通信工程": "通信|射频",
    "机械/机电": "机械|机电|设备|自动化|维修|电气",
    "建筑/土木": "建筑|土木|结构|工程造价",
    "房地产/物业": "房地产|物业|地产",
    "装修/技工": "装修|装饰|技工|管道",
    "生产/制造": "制造|生产|装配|普工|加工|工艺|质检",
    "化工/材料": "化工|材料|化学",
    "汽车制造": "汽车制造|汽车研发|新能源车|整车|车辆",
    "汽车维修": "汽车维修|汽车保养|汽修|汽车服务",
    "物流/仓储": "物流|仓储|库管|理货",
    "司机/配送": "司机|驾驶员|配送|运输设备",
    "采购/供应链": "采购|供应链|贸易|报关",
    "医疗/护理": "医院|医疗|医生|护理|护士|康复|医师|医技",
    "医药研发": "医药(?!事务)|药学|临床研究|制药|生物|药品(?!信息)|药物设计|药物研发|制剂研发",
    "医学事务": "医学事务|医药事务|医学联络|医学信息|药品信息",
    "教育培训": "教育|教学|教师|讲师|培训|学校|课程",
    "科研": "科研|科学|研究员|实验室",
    "法律": "法律|法务|律师|合规",
    "咨询": "咨询|顾问",
    "翻译": "翻译|口译|笔译",
    "新媒体/内容": "新媒体|内容运营|内容策划|主播|直播|传媒运营",
    "影视/传媒": "影视|传媒|广播|制片|导演|剪辑|动画|摄像|摄影",
    "出版/编辑": "出版|编辑|撰稿|记者",
    "市场/公关/广告": "市场|营销|广告|公关|推广|媒介|会展|品牌",
    "电商运营": "电商|店铺|跨境运营",
    "运营": "运营|管培",
    "销售": "销售|商务|跟单|渠道",
    "客服": "客服|客户服务|售后",
    "零售": "零售|门店|营业员|导购|店员|收银",
    "设计": "(?<!药物)设计|美工|UI|UX",
    "游戏开发": "游戏|游戏策划",
    "项目管理": "项目管理|项目经理|PMO|项目协调",
    "能源": "能源(?!交易|贸易)|电力(?!交易|贸易)|光伏|风电|储能",
    "能源交易": "(?:能源|电力|油气|原油|电煤)(?:交易|贸易)|大宗商品交易",
    "环保": "环保|环境工程|污水|生态",
    "矿业": "采矿|矿业|地质",
    "社工/公益": "社工|社会工作|公益",
    "公务员/公共管理": "公务员|公共管理|政府事务",
    "农业/畜牧": "农业|林业|园艺|畜牧|养殖|农/林/牧/渔",
    "服装/纺织": "服装|纺织|服饰|鞋类|皮革",
    "美容/健身": "美容|美发|健身|美甲",
    "酒店/旅游": "酒店|旅游|导游|民宿",
    "餐饮": "餐饮|厨|茶饮|烘焙|餐厅|面点",
    "安保/保洁": "安保|保洁|安检|保安",
    "生活服务": "生活服务|物业服务|家政|宠物",
}


@lru_cache(maxsize=1)
def references():
    return json.loads((ROOT / "reference_material.json").read_text(encoding="utf-8"))


@lru_cache(maxsize=1)
def industry_catalog():
    return json.loads((ROOT / "industry_catalog.json").read_text(encoding="utf-8"))


def industry_filter(industry, subindustry):
    if not industry and not subindustry:
        return None
    for group in industry_catalog():
        matches_group = industry in ("", group["id"], group["label"])
        if not matches_group:
            continue
        if not subindustry:
            rules = [group, *group["children"]]
            break
        child = next((item for item in group["children"] if subindustry in (item["id"], item["label"])), None)
        if child:
            rules = [child]
            break
    else:
        raise ValueError("请选择有效的行业和细分行业。")
    prefixes = tuple(dict.fromkeys(prefix for rule in rules for prefix in rule["sic"]))
    terms = tuple(dict.fromkeys(term.casefold() for rule in rules for term in rule["terms"]))
    return prefixes, terms


@lru_cache(maxsize=1)
def role_index():
    profiles = {}
    for role in references()["roles"]:
        for name in [role["displayName"], role["roleId"], *role["synonyms"]]:
            profiles.setdefault(normalize(name), role)
    return profiles


def normalize(value):
    return re.sub(r"\s+", "", value.strip()).casefold()


def match_tags(value):
    return tuple(tag for tag, pattern in TAG_SIGNALS.items() if re.search(pattern, value, re.IGNORECASE))


def role_context(role, jd):
    profile = role_index().get(normalize(role), {})
    name = profile.get("displayName", role)
    tags = (EVENT_PLANNING_TAG,) if profile.get("roleId") == EVENT_PLANNER else (
        match_tags(name.replace(" ", "")) or match_tags(role)
    )
    if "建筑/土木" in tags:
        tags = tuple(tag for tag in tags if tag != "设计")
    if not tags:
        groups = references()["roleGroups"].get(normalize(role), [])
        tags = tuple(dict.fromkeys(tag for group in groups for tag in match_tags(group)))
    context = {
        "name": name, "id": profile.get("roleId"),
        "capabilities": profile.get("capabilities", []),
        "tags": tags or match_tags(jd),
    }
    context.update(match_role_capabilities(profile.get("roleId"), jd))
    return context


@lru_cache(maxsize=1)
def capability_library():
    path = ROOT / "capability_library.json"
    if path.exists():
        return json.loads(path.read_text(encoding="utf-8"))
    return {"roles": {}}


def extract_jd_requirements(jd):
    """把 JD 拆成要求条目，标记必备/加分。"""
    requirements = []
    bonus = False
    for raw in re.split(r"[\n\r]+|(?<=[。；;])", jd or ""):
        line = re.sub(r"^\s*(?:[•\-*·●○▪◦]+|\d+[.、)）](?!\d))\s*", "", raw).strip()
        heading = re.match(r"^(岗位职责|工作职责|岗位要求|任职要求|加分项|优先条件|responsibilities|requirements|nice to have|preferred qualifications)\s*[：:]?\s*", line, re.I)
        if heading:
            bonus = heading[1].casefold() in {"加分项", "优先条件", "nice to have", "preferred qualifications"}
            line = line[heading.end():].strip()
        if (len(line) < 4 or re.match(r"^(公司简介|团队介绍|福利待遇|工作地点|薪资|职位名称|岗位名称)\s*[：:]", line)
                or (not requirements and len(line) <= 80 and re.search(r"(岗位描述|职位描述|实习生|JD)[）)]?\s*$", line, re.I)
                    and not re.search(r"^(负责|协助|参与|支持|熟悉|了解|掌握|能够)", line))):
            continue
        optional = bonus or bool(re.search(r"加分|优先|更佳|nice to have|preferred", line, re.I))
        qualification = bool(re.match(r"^(?:学历|本科|硕士|博士|大专|\d+\s*年|bachelor|master|degree|education)", line, re.I))
        if line not in {item["text"] for item in requirements}:
            requirements.append({"text": line, "type": "加分" if optional else "任职条件" if qualification else "必备"})
    return requirements


def match_role_capabilities(role_id, jd):
    """按 JD 方向匹配深能力；无 JD 时给同岗共通能力画像。"""
    empty = {"capabilityRecords": [], "matchedDirections": [], "jdRequirements": [], "jdGaps": []}
    role = capability_library()["roles"].get(role_id)
    requirements = extract_jd_requirements(jd)
    if not role:
        return {**empty, "jdRequirements": requirements, "jdGaps": [item["text"] for item in requirements]}
    directions = role["directions"]
    jd_low = jd.casefold()
    scored = []
    for direction in directions:
        keywords = direction.get("jdKeywords", [])
        hits = sum(1 for k in keywords if k.casefold() in jd_low) if jd else 0
        scored.append((hits, direction))
    if jd:
        selected = [d for hits, d in scored if hits > 0]
        selected.sort(key=lambda d: -sum(1 for k in d.get("jdKeywords", []) if k.casefold() in jd_low))
        if not selected:
            selected = directions
    else:
        selected = directions
    records, matched = [], []
    covered_keywords = set()
    for direction in selected:
        keywords = direction.get("jdKeywords", [])
        covered_keywords.update(k.casefold() for k in keywords)
        matched.append(direction["direction"])
        for cap in direction["capabilities"]:
            linked = [r["text"] for r in requirements
                      if any(k.casefold() in r["text"].casefold() for k in keywords)]
            records.append({**cap, "direction": direction["direction"], "jdRequirements": linked})
    gaps = [r["text"] for r in requirements
            if not any(k in r["text"].casefold() for k in covered_keywords)] if jd else []
    return {"capabilityRecords": records, "matchedDirections": matched,
            "jdRequirements": requirements, "jdGaps": gaps}


def input_files():
    required = [SOURCE / name for name in INPUT_FILES]
    unfiled = SOURCE / UNFILED_ACCOUNTS_FILE
    return [*required, unfiled] if unfiled.is_file() else required


def file_signature(files):
    if not all(file.is_file() for file in files):
        raise FileNotFoundError("未找到新版英国企业名录。请配置 GETJOBS_COMPANY_DIRECTORY 指向 companies-house-export。")
    return json.dumps([INDEX_VERSION, [(str(file), file.stat().st_size, file.stat().st_mtime_ns) for file in files]])


def index_ready(signature):
    try:
        with closing(sqlite3.connect(INDEX.as_uri() + "?mode=ro", uri=True)) as db:
            return db.execute("SELECT signature FROM metadata").fetchone() == (signature,)
    except sqlite3.Error:
        return False


def index_rows(files):
    for file in files:
        with file.open(encoding="utf-8-sig", newline="") as stream:
            for row in csv.DictReader(stream):
                city, number = row["城市"], row["CompanyNumber"]
                day = row["IncorporationDate"]
                if re.fullmatch(r"\d{2}/\d{2}/\d{4}", day):
                    day = f"{day[-4:]}-{day[3:5]}-{day[:2]}"
                if not re.fullmatch(r"\d{4}-\d{2}-\d{2}", day):
                    day = ""
                if not city or not number:
                    continue
                codes = ";".join(row[f"SICCode.SicText_{n}"].split(" - ", 1)[0] for n in range(1, 5))
                yield (
                    number, row["CompanyName"], city, row["城市中文"], day, row["SizeBand"],
                    row["业务标签"], ";" + row["岗位标签"] + ";", codes,
                )


def ensure_index():
    if INDEX_READ_ONLY:
        with closing(sqlite3.connect(INDEX.as_uri() + "?mode=ro", uri=True)) as db:
            if db.execute("PRAGMA user_version").fetchone() != (INDEX_VERSION,):
                raise ValueError("预建企业索引版本不兼容，请更新 SQLite 文件。")
        return
    with INDEX_LOCK:
        files = input_files()
        signature = file_signature(files)
        if index_ready(signature):
            return
        INDEX.parent.mkdir(parents=True, exist_ok=True)
        partial = INDEX.with_name(INDEX.name + "." + uuid4().hex + ".tmp")
        try:
            with closing(sqlite3.connect(partial)) as db:
                db.execute("PRAGMA journal_mode=OFF")
                db.executescript("""
                    CREATE TABLE companies (
                        number TEXT PRIMARY KEY, name TEXT, city TEXT COLLATE NOCASE, city_zh TEXT,
                        incorporated TEXT, band TEXT, business TEXT, tags TEXT, sic TEXT
                    ) WITHOUT ROWID;
                    CREATE TABLE metadata(signature TEXT);
                """)
                db.executemany("INSERT OR IGNORE INTO companies VALUES (?,?,?,?,?,?,?,?,?)", index_rows(files))
                db.executescript("""
                    CREATE INDEX companies_city ON companies(city);
                    CREATE TABLE cities AS SELECT city,city_zh FROM companies GROUP BY city,city_zh;
                    CREATE INDEX cities_name ON cities(city);
                    CREATE INDEX cities_zh ON cities(city_zh);
                """)
                db.execute("INSERT INTO metadata VALUES (?)", (signature,))
                db.execute(f"PRAGMA user_version={INDEX_VERSION}")
                db.commit()
            os.replace(partial, INDEX)
        finally:
            partial.unlink(missing_ok=True)


def industry_role_match(primary_sic, role_tags):
    if "人事/行政" in role_tags and primary_sic.startswith("78"):
        return 45, "人力资源服务"
    if "财务/会计" in role_tags:
        if primary_sic.startswith("6920"):
            return 45, "会计、审计或税务服务"
        if primary_sic[:2] in {"64", "65", "66"}:
            return 15, "金融业务的财务职能"
    return 0, ""


def matching_business_terms(business, jd):
    return [term for term in business.split(";") if len(term.casefold()) >= 2 and term.casefold() in jd]


def match_score(tags, primary_sic, business, role_tags, jd, band, verified_roles=False):
    tags = set(tags.strip(";").split(";"))
    direct = tags.intersection(role_tags) - COMMON_TAGS
    shared = tags.intersection(role_tags)
    if not shared:
        return 0
    score = 35 + 30 * bool(direct)
    relevance, _ = industry_role_match(primary_sic, role_tags)
    jd_bonus = 15 * len(matching_business_terms(business, jd)) if jd else 0
    if not direct and not relevance and not jd_bonus and band != "full_group" and not verified_roles:
        return 0
    return score + relevance + jd_bonus + {"full_group": 6, "small": 3, "micro": 0}.get(band, 0)


def matching_project(record, role_id, cities, start, end, requirements=()):
    core = [item["text"].casefold() for item in requirements if item["type"] == "必备"]
    city_keys = {normalize(city) for city in cities}
    for project in record.get("projects", []):
        if (role_id not in project["roles"] or normalize(project["city"]) not in city_keys
                or not any(start <= month <= end for month in project["months"]) or not project.get("sources")):
            continue
        signals = [word.casefold() for word in project.get("taskSignals", [])]
        if all(any(signal in duty for signal in signals) for duty in core):
            return project
    return None


# Business evidence and duty signals are separate. A match describes a relevant
# work scenario; it does not establish the employer's internal division of work.
BUSINESS_DUTY_BRIDGES = (
    (r"品牌营销|市场营销|市场运营|品牌推广|品牌传播|营销活动|整合营销",
     {"市场/公关/广告"}, r"多渠道营销|营销活动策划|\b(?:(?:multi[- ]channel|integrated) (?:marketing )?campaigns?|campaign planning)\b",
     "策划多渠道营销活动，明确传播受众、渠道分工和交付时间。"),
    (r"媒介规划|广告采买|广告投放|程序化广告|数字广告|广告解决方案",
     {"市场/公关/广告"}, r"媒介规划|广告投放|付费社媒|\b(?:paid social|paid media|ppc|media planning)\b",
     "把投放计划分解至付费渠道和创意素材，核对执行进度。"),
    (r"营销效果分析|广告效果|投放效果|营销归因|广告测量",
     {"市场/公关/广告"}, r"营销效果|投放复盘|营销归因|\b(?:campaign performance|performance tracking|campaign attribution|a/b testing)\b",
     "按渠道核对营销数据，比较表现并输出活动复盘。"),
    (r"营销自动化|CRM 营销|客户关系管理软件|分群触达|邮件营销",
     {"市场/公关/广告"}, r"营销自动化|邮件营销|人群分群|\b(?:email campaigns?|segmentation|crm data|marketing automation)\b",
     "按客户分群设计邮件或自动触达，跟踪互动和转化。"),
    (r"品牌合作|商业赞助|品牌赞助|赞助合作|赞助和比赛日",
     {"市场/公关/广告"}, r"品牌合作|赞助|合作推广|\b(?:sponsorship|brand partnerships?)\b",
     "协调合作方的传播素材和交付安排，跟踪赞助权益执行。"),
    (r"共创工作坊|AI.{0,12}(?:演示|原型|联合开发)|方案的演示与联合开发",
     {"产品经理"}, r"客户(?:访谈|需求)|用例|试点|原型|演示|\b(?:prototype|proof of concept|poc|user research)\b",
     "把企业客户用例拆成可演示的原型场景，整理试点需求和原型验收标准。"),
    (r"语言模型|基础模型|大模型研发|模型与产品工程",
     {"产品经理", "AI/算法"}, r"模型(?:输出|评测|工具|对比|回归)|评测集|基础模型|质量阈值|\b(?:model evaluation|foundation models?|benchmark)\b",
     "按使用场景设计语言模型输出的评测集和验收阈值，比较版本差异并记录回归坏例。"),
    (r"编码\s*Agent|评测算法|算法自动评测",
     {"产品经理", "AI/算法"}, r"候选算法|候选程序|算法优化|算法评分|评分规则|\b(?:algorithm discovery|algorithm optimization)\b",
     "围绕候选算法定义正确性与运行效率的验收标准，整理对照用例并归因失败样本。"),
    (r"智能体|AI\s*助手|\bagents?\b",
     {"产品经理", "AI/算法", "程序员"}, r"工具调用|工作流|参数校验|失败恢复|任务完成率|\b(?:agents?|tool calling|workflow)\b",
     "拆解 Agent 工作流，列出工具调用参数和失败分支，用任务用例检查整条流程的完成情况。"),
    (r"影视制作|影视制片|影视节目制作|视频制作|节目制作|内容制作|广播制作|后期制作",
     {"新媒体/内容", "影视/传媒", "出版/编辑"}, r"素材采集|视频剪辑|内容制作|\b(?:capture .{0,25}(?:photo|video|audio)|edit video|(?:long- and )?short-form video edits?|(?:artist|player) interviews?)\b",
     "根据制作对象采集、筛选和剪辑素材，核对交付版本。"),
    (r"制作与发行|剧集发行|影视内容|流媒体|内容发行|内容分发|节目制作播出",
     {"新媒体/内容", "影视/传媒", "出版/编辑"}, r"内容排期|发布排期|内容分发|平台改编|\b(?:platform-specific content|content distribution)\b",
     "围绕节目或视频素材制定分平台发布排期，整理素材版本并复盘受众反馈。"),
    (r"内容运营|社媒运营|社交媒体运营|球迷内容|短视频内容|新媒体运营|社媒内容",
     {"新媒体/内容", "影视/传媒", "出版/编辑"}, r"社媒内容|内容日历|社交媒体运营|\b(?:publish organic social media content|digital content calendars?|posting schedules?|social media strategy)\b",
     "维护社媒内容日历，准备发布素材并跟踪互动反馈。"),
    (r"混合(?:形式)?(?:会议|活动|会展)|线上线下.{0,8}(?:会议|活动|会展)|\bhybrid events?\b",
     {"活动策划"}, r"混合(?:形式)?(?:会议|活动)|线上线下|\bhybrid events?\b",
     "统筹线上和线下两路的活动流程、参与人通知和协调分工。", 7),
    (r"政策(?:研讨会|会议|活动)|行业(?:活动|会议|峰会|论坛)|成员年会|企业.{0,8}论坛|大型会展|专业展会|组织展商",
     {"活动策划"}, r"现场执行|活动后勤|场地协调|活动物流|\b(?:manage all logistics|event logistics|on[- ]site|(?:venue|room) (?:liaison|management))\b",
     "统筹会议、论坛或展会的议程、参与方沟通和现场交付。", 6),
    (r"场馆|球场|会展|展览|赛事|演唱会|现场活动|球迷活动|比赛日|活动执行|会议|年会",
     {"活动策划"}, r"现场执行|活动后勤|场地协调|活动物流|\b(?:manage all logistics|event logistics|on[- ]site|(?:venue|room) (?:liaison|management))\b",
     "按活动场次编排现场排期，核对场地、供应商和人员分工并准备执行清单。"),
    (r"影音设备|音视频设备|供应商|餐饮服务|场地预订|场地租赁|场地租用",
     {"活动策划"}, r"场地预订|音视频|供应商|餐饮|\b(?:rooms and av|catering|site visits?|suppliers?|vendors?)\b",
     "核对活动场地和供应商交付清单，跟进 AV 与餐饮安排。"),
    (r"电商平台|在线零售|跨境电商|商户和消费者|卖家服务",
     {"电商运营", "运营"}, r"订单|商户|跨境|商品|转化|售后|\b(?:orders?|ecommerce|merchants?|conversion)\b",
     "跟踪商品、订单和售后流程的数据，定位转化流失及高频服务问题并提出改进建议。"),
    (r"存款业务|存款服务|商业银行|零售银行|银行业务",
     {"财务/会计"}, r"对账|清算|账务核对|资金流水|凭证|\b(?:reconciliation|ledger|clearing)\b",
     "将资金流水与账簿和凭证逐笔核对，整理差异台账并跟踪未达账项。"),
    (r"会计.{0,3}审计|会计师事务所|会计服务|审计服务",
     {"财务/会计", "审计/税务"}, r"会计|审计|财务报表|底稿|凭证|\b(?:audit|financial statements|working papers)\b",
     "核对原始凭证及科目余额，把差异追溯到单据并整理财务或审计底稿。"),
    (r"真实世界数据|数据质量|数据仓库|数据分析|商业分析",
     {"数据/BI", "科研"}, r"数据质量|清洗|分析|指标|数据核验|\b(?:analytics|data quality|data validation)\b",
     "明确数据口径，核对缺失和重复记录，整理异常清单并验证分析结果。"),
    (r"仓配|货运|快件集散|供应链|订单履约",
     {"采购/供应链", "物流/仓储"}, r"运输|订单|交付|库存|履约|\b(?:freight|fulfilment|orders?|inventory)\b",
     "核对订单、运输节点和交付时效，跟踪延误或差异并更新履约台账。"),
    (r"能源交易|电力交易|大宗商品交易|交易.{0,8}交割",
     {"能源交易"}, r"能源交易|头寸|敞口|成交|交割|\b(?:positions?|exposure|settlement)\b",
     "按合约月份核对成交单和交割字段，记录未确认交易及其头寸差异。"),
)


def has_term(text, term):
    if re.fullmatch(r"[a-z0-9 _-]+", term):
        return re.search(rf"(?<![a-z0-9]){re.escape(term)}(?![a-z0-9])", text) is not None
    return term in text


def candidate_business(row, display, location, project, activity):
    if project:
        detail = f"{project['city']}公开项目「{project['name']}」"
        if project.get("summary"):
            detail += f" · {project['summary']}"
        return "project", detail, project["sources"][0]["url"]
    if activity:
        return "activity", f"{activity['city']}活动业务 · {activity['summary']}", activity["source"]
    source = display.get("businessSource")
    description = display.get("mainBusiness")
    if source and description:
        city = location["cityZh"] if location else ""
        specific = display.get("matchBusiness", {})
        if city and normalize(specific.get("city", "")) == normalize(city):
            return "local", specific["summary"], source
        if city and (city in description or has_term(description.casefold(), location["city"].casefold()) or
                     source == location["source"]):
            return "local", description, source
        return "business", description, source
    return "registry", "、".join(row["business"].split(";")), None


def candidate_match_reason(row, display, location, role, project, jd_project, activity):
    evidence = jd_project or project
    kind, business, source = candidate_business(row, display, location, evidence, activity)
    description = business.casefold()
    local_evidence = kind in {"local", "project", "activity"}
    role_tags = set(role["tags"])
    # A broad operations tag does not bridge a specialized content or e-commerce role.
    duty_tags = role_tags - {"运营"} or role_tags
    bridges = []
    for pattern, tags, duty, task, *weight in BUSINESS_DUTY_BRIDGES:
        if not duty_tags or duty_tags.intersection(tags):
            if match := re.search(pattern, business, re.I):
                bridges.append((match[0], duty, task, weight[0] if weight else 3))
    capabilities = role.get("capabilityRecords", [])
    directions = capability_library()["roles"].get(role["id"], {}).get("directions", [])
    business_keywords = {term.casefold() for direction in directions for term in direction.get("jdKeywords", [])
                         if term.casefold() not in {"ai", "产品", "模型", "运营", "数据"} and
                         has_term(description, term.casefold())}
    project_signals = {term.casefold() for term in (evidence or {}).get("taskSignals", [])}
    requirements = [item for item in role["jdRequirements"] if item["type"] != "任职条件"]
    requirements.sort(key=lambda item: item["type"] != "必备")
    notes = []
    duty_signals = []
    local_duty_score = 0
    if kind == "registry":
        notes.append("仅有登记行业信息，当地团队与分工待核。")
    elif kind == "business":
        notes.append("已收录企业业务，当地执行情况待核。")

    if requirements:
        matches = []
        covered = set()
        for item in requirements:
            text = item["text"]
            signals = {}
            for index, (business_term, pattern, _, weight) in enumerate(bridges):
                if match := re.search(pattern, text, re.I):
                    key = match[0].casefold()
                    if key not in signals or weight > signals[key][0]:
                        signals[key] = (weight, ("bridge", index), business_term, match[0])
            for term in sorted(project_signals | business_keywords):
                if has_term(text.casefold(), term):
                    weight = 5 if term in project_signals else 2
                    if term not in signals or weight > signals[term][0]:
                        signals[term] = (weight, ("term", term), term, term)
            if not signals:
                continue
            required = item["type"] == "必备"
            matches.append((required, sum(s[0] for s in signals.values()), text, signals))
            if required:
                covered.update(signal[1] for signal in signals.values())

        if matches:
            required, strength, duty_text, signals = max(matches, key=lambda m: m[:2])
            duty_label = "JD 职责" if required else "JD 加分项"
            if local_evidence:
                duty_label += " · 业务可关联"
                # Count distinct required signals only once when a JD repeats
                # a responsibility in multiple bullets.
                local_duty_score = strength + 3 * len(covered) + (5 if required else 0)
                duty_signals = [{"business": business_term, "jd": jd_term}
                                for _, _, business_term, jd_term in
                                sorted(signals.values(), key=lambda s: -s[0])[:3]]
                if role["id"] == EVENT_PLANNER and re.search(r"\bpolicy events?\b|政策活动", duty_text, re.I) and not (
                    re.search(r"\bpolicy events?\b|政策(?:活动|会议|研讨会)", business, re.I)
                ):
                    notes.append("当地证据可参考活动后勤，政策活动场景仍待核。")
        else:
            duty_label = "JD 职责"
            duty_text = requirements[0]["text"] if len(requirements) == 1 else ""
            notes.append("现有业务依据不足以对应所填 JD 的具体职责。")
        if project and any(item["type"] == "必备" for item in requirements) and not jd_project:
            notes.append("项目对 JD 必备职责的完整覆盖待核。")
    elif bridges:
        duty_label, duty_text = "可参考职责", bridges[0][2]
        local_duty_score = 3 * len(bridges) if local_evidence else 0
    else:
        matching_directions = {d["direction"] for d in directions
                               if any(term.casefold() in business_keywords for term in d.get("jdKeywords", []))}
        capability = next((item for item in capabilities if item["direction"] in matching_directions), None)
        if capability:
            duty_label = "可参考职责"
            local_duty_score = len(business_keywords) if local_evidence else 0
        else:
            capability = capabilities[0] if capabilities else None
            duty_label = "岗位常见职责"
            notes.append("现有业务依据不足以定位该岗位的具体分工。")
        task = capability["fields"].get("internTask", "") if capability else ""
        duty_text = "，".join(re.split(r"[，。；;]", task, maxsplit=2)[:2]).rstrip("，") if task else ""

    return {"kind": kind, "detail": business, "source": source, "dutyLabel": duty_label,
            "duty": duty_text, "note": "".join(notes), "dutySignals": duty_signals,
            "localDutyScore": local_duty_score}


def add_verified_registry(db, facts):
    # Keep verified businesses with generic SIC codes available alongside the cleaned export.
    db.executescript("""
        CREATE TEMP TABLE verified_companies AS SELECT * FROM main.companies WHERE 0;
        CREATE TEMP VIEW candidate_companies AS
            SELECT * FROM main.companies WHERE number NOT IN (SELECT number FROM verified_companies)
            UNION ALL SELECT * FROM verified_companies;
    """)
    rows = [
        (number, record["name"], record["city"], record["cityZh"], record["incorporated"],
         record["reportingBand"], record["business"], ";" + ";".join(record["roleTags"]) + ";", record["sic"])
        for number, fact in facts.items() if (record := fact.get("registry"))
    ]
    db.executemany("INSERT INTO verified_companies VALUES (?,?,?,?,?,?,?,?,?)", rows)


def query_candidates(filters, company_id=None):
    empty = {"companies": [], "total": 0, "gaps": []}
    if filters["country"].casefold() not in UK:
        empty["gaps"] = [{"detail": "当前新版名录覆盖英国注册企业。"}]
        return empty
    role = role_context(filters["role"], filters.get("jd", ""))
    has_jd_duties = any(item["type"] != "任职条件" for item in role["jdRequirements"])
    has_required_duties = any(item["type"] == "必备" for item in role["jdRequirements"])
    if not role["tags"] and not has_jd_duties:
        empty["gaps"] = [{"detail": "当前岗位未命中名录的岗位标签，可选择相近岗位或补充 JD。"}]
        return empty
    ensure_index()
    facts = references()["companies"]
    verified_roles = {number for number, record in facts.items() if record.get("registry", {}).get("roleSources")}
    start, end = filters["start"], filters["end"]
    tier = filters.get("company_size", "any")
    recognition_level = filters.get("company_recognition", "any")
    recognition = {number: evidence for number, record in facts.items()
                   if (evidence := record.get("recognition"))}
    fortune_only = str(filters.get("fortune_only", "")).lower() in {"true", "1"}
    startup_only = str(filters.get("startup_only", "")).lower() in {"true", "1"}
    industry = industry_filter(filters.get("industry", ""), filters.get("subindustry", ""))
    display_profiles = references().get("companyDisplay", {})
    fortune_matches = {
        number: [entry for entry in record.get("fortune500", [])
                 if start[:4] <= str(entry["year"]) <= end[:4]]
        for number, record in facts.items()
    }
    qualified = [
        number for number, record in facts.items()
        if (tier in ("any", "unknown") or record.get("sizeTier") == tier)
        and (not fortune_only or fortune_matches[number])
        and (not startup_only or (record.get("startup") is True
                                 and record.get("startupVerifiedFrom", "") <= end))
        and (recognition_level not in RECOGNITION_LEVELS
             or recognition.get(number, {}).get("level") == recognition_level)
    ]
    jd = filters.get("jd", "").casefold()
    with closing(sqlite3.connect(INDEX.as_uri() + "?mode=ro", uri=True)) as db:
        db.row_factory = sqlite3.Row
        city = re.sub(r"\s+", " ", filters["city"].strip())
        add_verified_registry(db, facts)
        city_rows = db.execute("""
            SELECT city,city_zh FROM cities WHERE city=? OR city_zh=?
            UNION SELECT city,city_zh FROM verified_companies WHERE city=? OR city_zh=?
        """, (city.upper(), city) * 2).fetchall()
        if not city_rows:
            empty["gaps"] = [{"detail": "新版名录没有匹配该城市的登记地址，可尝试当地英文城市名。"}]
            return empty
        city_names = sorted({row["city"] for row in city_rows})
        display_cities = {row["city_zh"] or row["city"] for row in city_rows}
        sourced_matches = {number: project for number, record in facts.items()
                           if (project := matching_project(record, role["id"], display_cities, start, end))}
        activity_matches = {}
        if role["id"] == EVENT_PLANNER:
            city_keys = {normalize(name) for name in display_cities}
            for number, record in facts.items():
                for event in record.get("activityPlanning", []):
                    if normalize(event["city"]) in city_keys and event.get("summary") and event.get("source"):
                        activity_matches[number] = event
                        break
            for number, project in sourced_matches.items():
                activity_matches.setdefault(number, {
                    "city": project["city"], "summary": project.get("summary") or project["name"],
                    "source": project["sources"][0]["url"],
                })
        db.create_function("rank_company", 5, lambda number, tags, sic, business, band:
                           max(100 if number in sourced_matches else 71 if number in activity_matches else 0,
                               match_score(tags, sic.split(";", 1)[0], business, role["tags"], jd, band,
                                           verified_roles=number in verified_roles)),
                           deterministic=True)
        local_matches = {
            number: location for number, record in facts.items()
            for location in record.get("localOperations", [])
            if location["city"] in city_names or location["cityZh"] in display_cities
        }
        jd_projects = {number: matched for number in sourced_matches if has_required_duties and
                       (matched := matching_project(facts[number], role["id"], display_cities, start, end,
                                                    role["jdRequirements"]))}
        city_evidence = sorted(local_matches.keys() | sourced_matches.keys() | activity_matches.keys())
        reasons = {}
        if has_jd_duties or startup_only:
            evidence_candidates = sorted(set(city_evidence).intersection(qualified)) if startup_only else city_evidence
            for number in evidence_candidates:
                reasons[number] = candidate_match_reason(
                    {"business": ""}, display_profiles.get(number, {}), local_matches.get(number), role,
                    sourced_matches.get(number), jd_projects.get(number), activity_matches.get(number),
                )
        duty_scores = {number: reason["localDutyScore"] for number, reason in reasons.items()
                       if reason["localDutyScore"] > 0}
        city_filter = "city IN (" + ",".join("?" for _ in city_names) + ")"
        args = list(city_names)
        if city_evidence:
            city_filter = "(" + city_filter + " OR number IN (" + ",".join("?" for _ in city_evidence) + "))"
            args.extend(city_evidence)
        conditions = [city_filter, "incorporated<>''", "incorporated<=?"]
        args.append(end + "-31")
        if company_id is not None:
            conditions.append("number=?")
            args.append(company_id)
        if startup_only or fortune_only or tier not in ("any", "unknown") or recognition_level in RECOGNITION_LEVELS:
            conditions.append("number IN (" + ",".join("?" for _ in qualified) + ")")
            args.extend(qualified)
        if tier == "unknown":
            known = [number for number, record in facts.items() if record.get("sizeTier") not in (None, "unknown")]
            conditions.append("number NOT IN (" + ",".join("?" for _ in known) + ")")
            args.extend(known)
        if recognition_level == "unknown" and recognition:
            conditions.append("number NOT IN (" + ",".join("?" for _ in recognition) + ")")
            args.extend(recognition)
        if industry:
            prefixes, terms = industry

            def in_industry(number, sic, business):
                description = display_profiles.get(number, {})
                verified = description.get("mainBusiness", "") if description.get("businessSource") else ""
                activities = f"{business};{verified}".casefold()
                return any(code.startswith(prefixes) for code in sic.split(";")) or any(term in activities for term in terms)

            db.create_function("in_industry", 3, in_industry, deterministic=True)
            conditions.append("in_industry(number,sic,business)")
        limit = RESULT_LIMIT if company_id is None else 1
        rows = []
        scope = "role"
        if duty_scores:
            # Search the local evidence set independently of registry tags.
            db.create_function("local_duty_score", 1, duty_scores.get, deterministic=True)
            identifiers = ",".join("?" for _ in duty_scores)
            rows = db.execute(f"""
                SELECT *,local_duty_score(number) AS score,count(*) OVER () AS total
                FROM candidate_companies
                WHERE {" AND ".join(conditions)} AND number IN ({identifiers})
                ORDER BY score DESC,number LIMIT ?
            """, [*args, *duty_scores, limit]).fetchall()
            if rows:
                scope = "local-duty"

        if not rows:
            scope = "role-leads" if has_jd_duties or startup_only else "role"
            if role["id"] == EVENT_PLANNER:
                conditions.append("number IN (" + ",".join("?" for _ in activity_matches) + ")")
                args.extend(activity_matches)
            else:
                tags_filter = ["instr(tags,?)>0" for _ in role["tags"]]
                args.extend(f";{tag};" for tag in role["tags"])
                if sourced_matches:
                    tags_filter.append("number IN (" + ",".join("?" for _ in sourced_matches) + ")")
                    args.extend(sorted(sourced_matches))
                conditions.append("(" + " OR ".join(tags_filter) + ")" if tags_filter else "0")
            known_sizes = [number for number, record in facts.items()
                           if record.get("sizeTier") in ("large", "medium", "small")]
            known_size_order = ",".join("?" for _ in known_sizes)
            rows = db.execute(f"""
                WITH ranked AS MATERIALIZED (
                    SELECT *,rank_company(number,tags,sic,business,band) AS score
                    FROM candidate_companies WHERE {" AND ".join(conditions)}
                )
                SELECT *,count(*) OVER () AS total FROM ranked WHERE score>0
                ORDER BY score DESC,number IN ({known_size_order}) DESC,number LIMIT ?
            """, [*args, *known_sizes, limit]).fetchall()
    if not rows:
        empty["gaps"] = [{"detail": "当前城市、时期和筛选条件下没有匹配企业。"}]
        return empty
    companies = []
    for row in rows:
        number = row["number"]
        record = facts.get(number, {})
        display = display_profiles.get(number, {})
        location = local_matches.get(number)
        activity = activity_matches.get(number)
        project = sourced_matches.get(number)
        tags = [EVENT_PLANNING_TAG] if activity else sorted(
            set(row["tags"].strip(";").split(";")).intersection(role["tags"])
        )
        reason = reasons.get(number)
        if not reason or reason["kind"] == "registry":
            reason = candidate_match_reason(row, display, location, role, project, jd_projects.get(number), activity)
        companies.append({
            "companyId": row["number"], "name": row["name"], "business": row["business"],
            "nameZh": display.get("nameZh"), "nameZhTranslated": display.get("nameZhTranslated", False),
            "mainBusiness": display.get("mainBusiness") or "、".join(row["business"].split(";")),
            "businessSource": display.get("businessSource"),
            "registrationCity": row["city_zh"] or row["city"], "incorporated": row["incorporated"],
            "localOperation": location,
            "reportingBand": row["band"], "sizeTier": record.get("sizeTier", "unknown"),
            "recognition": recognition.get(row["number"]),
            "startup": {"isStartup": record.get("startup") is True,
                        "stage": record.get("startupStage", ""), "source": record.get("startupSource", "")},
            "fortune500": fortune_matches.get(row["number"], []),
            "activityPlanning": activity,
            "tags": tags,
            "sourcedMatch": project is not None,
            "matchReason": reason,
            "score": row["score"],
        })
    return {"companies": companies, "total": rows[0]["total"], "gaps": [], "scope": scope}


def selected_reference(filters, company_id):
    result = query_candidates(filters, company_id)
    if not result["companies"]:
        raise LookupError("该企业不符合当前岗位及地区的筛选条件。")
    company = result["companies"][0]
    role = role_context(filters["role"], filters.get("jd", ""))
    record = references()["companies"].get(company_id, {})
    location = company["localOperation"]
    cities = {filters["city"], location["cityZh"] if location else company["registrationCity"]}
    project = matching_project(record, role["id"], cities, filters["start"], filters["end"], role["jdRequirements"])
    return company, role, project
