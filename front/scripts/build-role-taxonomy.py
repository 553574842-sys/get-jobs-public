"""Build the three-level picker from existing role names and capability IDs."""

import json
import re
import unicodedata
from collections import defaultdict
from pathlib import Path


FRONT = Path(__file__).resolve().parents[1]
CATALOG_PATH = FRONT / "public" / "experience-roles.json"
NAME_MAP_PATH = FRONT.parent / "desktop" / "research" / "capability" / "name_map.json"
OUTPUT_PATH = FRONT / "public" / "reference-role-taxonomy.json"

# Only the picker uses these paths. The original role names and capability IDs stay intact.
PATHS = {
    "互联网 / AI": {
        "后端开发": "software-developer av-engineer gis-engineer",
        "前端 / 移动开发": "frontend-developer mobile-developer",
        "测试": "test-development-engineer test-manager",
        "运维 / 技术支持": "systems-administrator devops-engineer technical-support-engineer dba technical-writer cloud-engineer",
        "网络与信息安全": "security-engineer security-forensics-analyst",
        "人工智能": "algorithm-engineer ml-engineer deep-learning-engineer nlp-engineer vision-algorithm-engineer llm-algorithm-engineer recommendation-algorithm-engineer search-algorithm-engineer anti-fraud-algorithm-engineer risk-algorithm-engineer data-annotation-specialist",
        "数据": "data-analyst business-data-analyst data-warehouse-engineer big-data-developer data-mining-engineer data-architect bi-engineer data-governance-engineer data-scientist",
        "技术项目与实施": "erp-consultant solutions-architect systems-analyst",
        "技术管理": "it-management",
    },
    "电子 / 电气 / 通信": {
        "电子 / 硬件开发": "hardware-engineer embedded-systems-engineer embedded-hardware-engineer driver-development-engineer mcu-engineer arm-engineer dsp-engineer fpga-engineer",
        "半导体 / 芯片": "semiconductor-engineer",
        "电气 / 自动化": "electrical-power-energy-engineer",
        "通信": "network-engineer standards-engineer",
        "技术销售": "sales-engineer",
    },
    "产品": {
        "产品经理": "product-manager ai-product-manager data-product-manager financial-product-manager",
        "需求分析 / 产品策划": "requirements-engineer",
        "游戏策划 / 制作": "game-designer",
        "游戏开发": "game-developer",
    },
    "客服 / 运营": {
        "客服": "customer-service customer-service-operations",
        "内容运营": "media-content-ops new-media-operations video-operations content-moderation",
        "电商运营": "ecommerce-specialist cross-border-ecommerce-operations store-promotion",
        "业务运营": "platform-operations operations-specialist ai-product-operations user-operations overseas-operations",
        "线下运营": "retail-ecommerce-ops",
    },
    "销售": {
        "销售代表": "sales-representative",
        "销售管理": "sales-management",
        "渠道 / 商务": "channel-sales",
        "大客户销售": "key-account-sales",
        "销售支持": "sales-support",
        "顾问式销售": "consultative-sales",
        "金融销售": "financial-sales",
        "医疗销售": "pharma-medical-sales",
    },
    "人力 / 行政 / 法务": {
        "人力资源": "human-resources",
        "行政 / 后勤": "administration",
        "法务 / 合规": "legal-compliance compliance-officer",
    },
    "财务 / 审计 / 税务": {
        "会计": "accountant accounting-finance cost-management",
        "审计 / 税务": "auditor tax-specialist",
        "财务分析": "financial-analysis finance-bp",
    },
    "技工 / 普工": {
        "普工 / 操作工": "machine-operator",
        "设备维修": "maintenance-technician",
        "机械加工": "cad-cnc-technician",
    },
    "生产制造": {
        "机械设计 / 制造": "mechanical-engineer",
        "质量管理": "quality-engineer",
        "生产营运": "production-operations-manager industrial-lean-engineer",
        "化工 / 材料": "materials-chemical-environment-engineer",
        "服装 / 纺织": "textile-apparel-engineer",
        "包装 / 印刷": "packaging-engineer",
        "轨道 / 航空 / 船舶制造": "aerospace-marine-rail-engineer",
    },
    "零售 / 生活服务": {
        "零售 / 门店": "retail-store retail-store-operations",
        "美容 / 家政": "beauty-wellness",
        "运动 / 健身": "sports-coach",
        "安保服务": "security-safety",
    },
    "餐饮": {
        "餐饮服务": "hospitality-food",
    },
    "酒店 / 旅游": {
        "旅游服务": "travel-tourism",
    },
    "教育培训": {
        "学校教师": "school-teacher special-needs-teacher",
        "学前教育": "early-years-teacher",
        "职业培训": "training-instructor",
        "考试培训": "exam-prep-teacher",
        "教育管理": "education-management",
        "课程研发": "instructional-designer",
    },
    "设计": {
        "视觉 / 平面设计": "graphic-designer",
        "视觉 / 交互设计": "ux-designer",
        "工业 / 产品设计": "industrial-designer jewelry-designer footwear-designer",
        "服装 / 纺织设计": "textile-apparel-designer",
        "美术 / 3D / 动画": "visual-3d-artist",
        "游戏美术": "game-artist",
    },
    "房地产 / 建筑": {
        "房地产开发": "real-estate-development",
        "房地产销售 / 招商": "property-sales",
        "物业管理": "property-facilities-manager",
        "建筑 / 规划设计": "architectural-designer urban-landscape-designer bim-engineer",
        "建筑工程管理": "construction-project-manager construction-safety-officer",
        "建筑机电": "mep-building-services-engineer",
        "土木 / 测绘工程": "structural-civil-engineer surveying-engineering",
        "工程造价 / 招投标": "quantity-surveyor",
        "施工 / 装修": "construction-trades",
    },
    "直播": {
        "主播 / 直播支持": "live-streaming-operations",
    },
    "影视 / 传媒": {
        "影视策划 / 制作": "director film-producer screenwriter production-crew talent-management",
        "剪辑 / 后期": "video-editor audio-production",
        "新闻采编 / 内容编辑": "editor journalist",
        "出版 / 发行": "publishing-distribution",
    },
    "市场 / 公关 / 广告": {
        "市场营销 / 品牌": "marketing-specialist brand-planner",
        "广告创意": "ad-creative",
        "推广 / 投放": "ad-placement-specialist",
        "市场调研": "market-research-analyst",
        "公关 / 媒介": "public-relations-specialist pr-manager media-planner",
        "会展 / 活动": "event-planner marketing-pr-events-generalist",
    },
    "物流 / 仓储 / 司机": {
        "物流 / 运输": "logistics-management freight-forwarding",
        "仓储 / 理货": "warehouse-operations logistics-trade",
        "配送": "delivery-operations",
        "司机": "transport-operations",
        "客运 / 地勤": "transport-crew ground-operations",
    },
    "采购 / 贸易": {
        "采购": "procurement-supply",
        "供应链": "supply-chain-management",
    },
    "汽车": {
        "汽车研发 / 制造": "automotive-engineer automotive-design-engineer",
        "汽车销售": "auto-sales",
        "汽车服务": "automotive-service",
    },
    "医疗健康": {
        "医生 / 医技": "clinical-practitioner allied-health aesthetic-practitioner",
        "护士 / 护理": "nursing-care",
        "医院管理": "hospital-management",
        "生物 / 制药": "pharma-research pharma-quality-reg lab-science",
        "医学事务": "medical-affairs",
        "临床试验": "clinical-operations clinical-data-analyst",
        "医疗器械": "medical-device",
        "药剂 / 药店": "pharmacy-retail",
        "公共卫生": "public-health",
        "心理咨询": "counseling-psychology",
    },
    "金融": {
        "银行": "banking-operations settlement-operations",
        "证券 / 基金 / 期货": "capital-markets-operations industry-research-analyst quantitative-researcher",
        "投融资": "investment-manager investment-financing ma-analyst",
        "保险": "insurance-underwriter insurance-operations insurance-assessor actuarial-analyst",
        "财富管理": "financial-advisor",
        "风控 / 信贷": "credit-analysis risk-management-analyst",
        "金融数据分析": "financial-data-analyst",
    },
    "项目管理": {
        "项目管理": "project-manager",
    },
    "咨询 / 翻译 / 法律": {
        "咨询 / 顾问": "management-consultant",
        "翻译": "translator",
        "律师 / 知识产权": "legal-counsel",
    },
    "能源 / 环保 / 农业": {
        "能源 / 地质": "energy-environment-engineer",
        "能源交易": "energy-trader",
        "环保 / 可持续发展": "esg-sustainability",
        "农 / 林 / 牧 / 渔": "agri-forestry-fishery",
    },
    "高级管理": {
        "企业经营管理": "executive-management",
    },
    "其他": {
        "公共服务 / 公益": "public-service public-service-social-work",
        "科研与其他职能": "other-specialist",
        "管理培训生": "management-trainee",
    },
}

# Where the original catalogue supplies a narrower occupational group, use that group.
SOURCE_PATHS = {
    "客服": ("客服 / 运营", "客服"),
    "线下运营": ("客服 / 运营", "线下运营"),
    "销售行政及商务": ("销售", "销售支持"),
    "贸易": ("采购 / 贸易", "进出口贸易"),
    "会计": ("财务 / 审计 / 税务", "会计"),
    "高级财务管理": ("财务 / 审计 / 税务", "财务管理"),
    "行政/后勤": ("人力 / 行政 / 法务", "行政 / 后勤"),
    "合规": ("人力 / 行政 / 法务", "法务 / 合规"),
    "建筑/室内设计": ("设计", "建筑 / 室内设计"),
    "平面设计": ("设计", "视觉 / 平面设计"),
    "游戏设计": ("设计", "游戏美术"),
    "后端开发": ("互联网 / AI", "后端开发"),
    "运维/技术支持": ("互联网 / AI", "运维 / 技术支持"),
    "技术项目管理": ("互联网 / AI", "技术项目与实施"),
    "半导体/芯片": ("电子 / 电气 / 通信", "半导体 / 芯片"),
    "硬件开发": ("电子 / 电气 / 通信", "电子 / 硬件开发"),
    "通信技术开发与应用": ("电子 / 电气 / 通信", "通信"),
    "普工": ("技工 / 普工", "普工 / 操作工"),
    "技工": ("技工 / 普工", "维修 / 安装"),
    "运输设备操作": ("技工 / 普工", "运输设备操作"),
    "机械加工": ("技工 / 普工", "机械加工"),
    "装卸搬运": ("物流 / 仓储 / 司机", "仓储 / 理货"),
    "印刷包装": ("生产制造", "包装 / 印刷"),
    "汽车研发设计": ("汽车", "汽车研发 / 制造"),
    "汽车制造": ("汽车", "汽车研发 / 制造"),
    "新能源汽车": ("汽车", "新能源汽车"),
    "汽车销售": ("汽车", "汽车销售"),
    "房地产销售与中介": ("房地产 / 建筑", "房地产销售 / 招商"),
    "建筑/装修工人": ("房地产 / 建筑", "施工 / 装修"),
    "前厅": ("餐饮", "前厅"),
    "后厨": ("餐饮", "后厨"),
    "餐饮管理": ("餐饮", "餐饮管理"),
    "美容美发": ("零售 / 生活服务", "美容 / 美发"),
    "家政服务": ("零售 / 生活服务", "家政 / 保洁"),
    "保健理疗": ("零售 / 生活服务", "理疗 / 保健"),
    "婚庆": ("零售 / 生活服务", "婚庆服务"),
    "宠物服务": ("零售 / 生活服务", "宠物服务"),
    "酒店": ("酒店 / 旅游", "酒店服务"),
    "教育咨询": ("教育培训", "教育咨询"),
    "临床试验": ("医疗健康", "临床试验"),
    "护理/护士": ("医疗健康", "护士 / 护理"),
    "银行": ("金融", "银行"),
    "化工": ("生产制造", "化工 / 材料"),
    "环保": ("能源 / 环保 / 农业", "环保 / 可持续发展"),
    "能源": ("能源 / 环保 / 农业", "能源 / 地质"),
    "科研": ("其他", "科研与其他职能"),
}

OVERRIDES = [
    (r"^电子工程师$|^电路工程师|^电子(技术研发|工程设计|元器件|维修)|^pcb|^smt|^硬件测试|^无人机组装", ("电子 / 电气 / 通信", "电子 / 硬件开发")),
    (r"^法务总监|^法务经理", ("人力 / 行政 / 法务", "法务 / 合规")),
    (r"^财务bp$|^财务业务伙伴", ("财务 / 审计 / 税务", "财务分析")),
    (r"^汽车(标定|试验|质量|安全性能)|^汽车nvh", ("汽车", "车辆测试 / 质量")),
    (r"^车联网|^汽车电子", ("汽车", "汽车电子 / 车联网")),
    (r"^大学(教师|教授)", ("教育培训", "高校教学")),
    (r"^(舞蹈|乐器|钢琴|吉他|古筝|声乐|书法|美术培训).*(老师|教师|教练)", ("教育培训", "艺术 / 特长教育")),
    (r"^美容导师|^美容师|^美甲|^发型", ("零售 / 生活服务", "美容 / 美发")),
    (r"^月嫂|^保姆|^催乳|^家政|^钟点工", ("零售 / 生活服务", "家政 / 保洁")),
    (r"^医药化学分析|^药物质量研究", ("医疗健康", "生物 / 制药")),
    (r"^医疗技术人员", ("医疗健康", "医生 / 医技")),
    (r"^疾病控制|^公共卫生", ("医疗健康", "公共卫生")),
    (r"^管培生|^储备干部|^实习生$|^兼职$", ("其他", "实习 / 管培")),
    (r"^婚恋咨询师$", ("零售 / 生活服务", "婚恋服务")),
    (r"^银行卡/电子银行|^互联网金融$", ("金融", "银行")),
    (r"^保险(项目策划|产品开发|企划|产品开发/项目策划)$", ("金融", "保险")),
    (r"^需求分析工程师$|^需求工程师$|^网站策划$|产品规划$", ("产品", "需求分析 / 产品策划")),
    (r"^产品(专员|助理)", ("产品", "产品专员 / 助理")),
    (r"^产品(总监|vp)|^首席产品官|^高级产品总监", ("产品", "产品管理")),
    (r"^(ai|数据|金融|硬件|电商|软件|移动)产品经理$|^产品(经理|主管)", ("产品", "产品经理")),
    (r"^其他$", ("其他", "其他岗位")),
    (r"^数据分析师$|^数据分析经理", ("互联网 / AI", "数据")),
    (r"^前端开发|^web前端|^html5$|^javascript$", ("互联网 / AI", "前端 / 移动开发")),
    (r"^服装.*设计|^鞋.*设计|^纺织.*设计", ("设计", "服装 / 纺织设计")),
    (r"^(会计|会计师|会计助理|总账会计|成本会计|结算会计|建筑/工程会计)$", ("财务 / 审计 / 税务", "会计")),
    (r"^出纳|^财务(助理|专员|主管|经理|总监|bp)|^cfo$|首席财务官", ("财务 / 审计 / 税务", "财务管理")),
    (r"^新媒体运营$|^内容运营$|^传媒内容运营$|^视频运营$|^微信运营$", ("客服 / 运营", "内容运营")),
    (r"^软件测试$|^自动化测试$|^测试开发$", ("互联网 / AI", "测试")),
    (r"^网络工程师$|^网络运维$|^网络管理员$", ("互联网 / AI", "运维 / 技术支持")),
    (r"^制片人$|^导演$|^编剧$", ("影视 / 传媒", "影视策划 / 制作")),
    (r"^摄影(师|助理)?$|^摄影.摄像|^摄像(师|助理)?$", ("影视 / 传媒", "摄影 / 摄像")),
    (r"^手机维修$|^家电维修$", ("零售 / 生活服务", "维修服务")),
    (r"^房产销售$|^房地产销售|^房地产中介", ("房地产 / 建筑", "房地产销售 / 招商")),
    (r"^地勤$|^机场地勤", ("物流 / 仓储 / 司机", "客运 / 地勤")),
    (r"^学徒|^其他普工|^普工", ("技工 / 普工", "普工 / 操作工")),
    (r"^包装设计$", ("设计", "视觉 / 平面设计")),
    (r"^酒店|^客房|^前台接待$", ("酒店 / 旅游", "酒店服务")),
    (r"^快递|^配送员$|^外卖(员|送餐员)$|^送餐员$", ("物流 / 仓储 / 司机", "配送")),
    (r"^it项目|^软件项目经理$", ("互联网 / AI", "技术项目与实施")),
    (r"^异地驾驶|^货运司机|^网约车司机", ("物流 / 仓储 / 司机", "司机")),
]


def key(name):
    return re.sub(r"\s+", "", unicodedata.normalize("NFKC", name).casefold())


def build():
    catalogs = json.loads(CATALOG_PATH.read_text(encoding="utf-8"))["catalogs"]
    name_map = json.loads(NAME_MAP_PATH.read_text(encoding="utf-8"))
    name_map = {key(name): value for name, value in name_map.items()}
    role_paths = {}
    hierarchy = {family: {direction: [] for direction in directions} for family, directions in PATHS.items()}
    for family, directions in PATHS.items():
        for direction, ids in directions.items():
            for role_id in ids.split():
                if role_id in role_paths:
                    raise ValueError(f"Duplicate capability ID assignment: {role_id}")
                role_paths[role_id] = (family, direction)

    source_groups = defaultdict(list)
    for catalog in catalogs:
        for group in catalog["groups"]:
            for name in group["roles"]:
                source_groups[name].append(group["name"])

    additional_roles = {"能源交易员": "energy-trader"}
    for name in additional_roles:
        source_groups.setdefault(name, [])

    missing = []
    for name, sources in source_groups.items():
        role_id = additional_roles.get(name) or name_map.get(key(name), {}).get("roleId")
        path = next((path for pattern, path in OVERRIDES if re.search(pattern, key(name))), None)
        path = path or next((SOURCE_PATHS[group] for group in sources if group in SOURCE_PATHS), None)
        path = path or role_paths.get(role_id)
        if not path:
            missing.append((name, role_id, sources))
            continue
        family, direction = path
        hierarchy[family].setdefault(direction, []).append(name)

    if missing:
        raise ValueError(f"Unclassified roles: {missing}")
    families = [
        {"name": family, "directions": [
            {"name": direction, "roles": names}
            for direction, names in directions.items() if names
        ]}
        for family, directions in hierarchy.items() if any(directions.values())
    ]
    assigned = [name for family in families for direction in family["directions"] for name in direction["roles"]]
    if len(assigned) != len(set(assigned)) or set(assigned) != set(source_groups):
        raise ValueError("The picker must contain every original role exactly once.")
    return {"families": families}


if __name__ == "__main__":
    taxonomy = build()
    OUTPUT_PATH.write_text(json.dumps(taxonomy, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"{len(taxonomy['families'])} families, "
          f"{sum(len(family['directions']) for family in taxonomy['families'])} directions, "
          f"{sum(len(d['roles']) for f in taxonomy['families'] for d in f['directions'])} roles")
