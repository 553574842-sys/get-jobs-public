import csv
import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import company_directory as directory
import research


class DirectoryTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        export = Path(temp.name)
        locations = patch.multiple(directory, SOURCE=export, INDEX=export / "test.sqlite3")
        locations.start()
        self.addCleanup(locations.stop)
        self.reference_data = directory.references()
        fixture_ids = ("10165711", "07386350")
        fixture = {**self.reference_data, "companies": {
            number: self.reference_data["companies"][number] for number in fixture_ids
        }}
        references = patch.object(directory, "references", return_value=fixture)
        references.start()
        self.addCleanup(references.stop)
        headings = [
            "CompanyNumber", "CompanyName", "城市", "城市中文", "IncorporationDate",
            "SizeBand", "业务标签", "岗位标签", *[f"SICCode.SicText_{n}" for n in range(1, 5)],
        ]
        for name in directory.INPUT_FILES:
            with (export / name).open("w", encoding="utf-8", newline="") as stream:
                writer = csv.writer(stream)
                writer.writerow(headings)
                if name == "uk_small.csv":
                    writer.writerows([
                        ["00000001", "TEST ACCOUNTING LTD", "LONDON", "伦敦", "01/01/2020",
                         "small", "会计与审计", "财务/会计", "69201 - Accounting", "", "", ""],
                        ["00000002", "TEST BANK PLC", "LONDON", "伦敦", "2025-09-30",
                         "small", "银行业务", "财务/会计", "64191 - Banks", "", "", ""],
                        ["00000003", "NEW ACCOUNTING LTD", "LONDON", "伦敦", "2025-10-01",
                         "small", "会计与审计", "财务/会计", "69201 - Accounting", "", "", ""],
                        ["00000004", "TEST RETAIL LTD", "LONDON", "伦敦", "2020-01-01",
                         "small", "零售", "零售;财务/会计", "47110 - Retail", "", "", ""],
                        ["00000005", "TEST ACCOUNTING TWO LTD", "BRISTOL", "布里斯托", "2020-01-01",
                         "small", "会计与审计", "财务/会计", "69201 - Accounting", "", "", ""],
                        ["07386350", "DEEPMIND TECHNOLOGIES LIMITED", "LONDON", "伦敦", "2020-01-01",
                         "full_group", "研发", "科研;数据/BI", "72190 - Research", "", "", ""],
                    ])
        self.filters = {
            "country": "英国", "city": "伦敦", "role": "会计", "start": "2024-09", "end": "2025-09",
        }

    def test_city_date_and_score(self):
        expected = ["00000001", "00000002"]
        for city in ("伦敦", "london"):
            result = directory.query_candidates({**self.filters, "city": city})
            self.assertEqual([c["companyId"] for c in result["companies"]], expected)
            self.assertEqual(result["total"], 2)
            self.assertGreater(result["companies"][0]["score"], result["companies"][1]["score"])
            first, second = [company["matchReason"] for company in result["companies"]]
            self.assertIn("会计与审计", first["detail"])
            self.assertIn("原始凭证", first["duty"])
            self.assertIn("资金流水", second["duty"])
            self.assertIn("当地团队与分工待核", first["note"])
        with_jd = directory.query_candidates({**self.filters, "jd": "负责会计与审计"}, "00000001")
        reason = with_jd["companies"][0]["matchReason"]
        self.assertEqual(reason["kind"], "registry")
        self.assertEqual(reason["duty"], "负责会计与审计")
        with self.assertRaises(LookupError):
            directory.selected_reference(self.filters, "00000005")

    def test_unfiled_accounts_load_into_existing_and_portable_index(self):
        self.assertEqual(directory.query_candidates(self.filters)["total"], 2)
        extra = directory.SOURCE / directory.UNFILED_ACCOUNTS_FILE
        headings, *_ = (directory.SOURCE / "uk_small.csv").read_text(encoding="utf-8").splitlines()
        with extra.open("w", encoding="utf-8", newline="") as stream:
            stream.write(headings + "\n")
            csv.writer(stream).writerow([
                "00000006", "UNFILED ACCOUNTING LTD", "LONDON", "伦敦", "2026-01-01",
                "no_accounts", "会计与审计", "财务/会计", "69201 - Accounting", "", "", "",
            ])
        filters = {**self.filters, "end": "2026-11"}
        candidate, _, _ = directory.selected_reference(filters, "00000006")
        self.assertEqual(candidate["reportingBand"], "no_accounts")
        self.assertEqual(candidate["sizeTier"], "unknown")
        self.assertFalse(candidate["startup"]["isStartup"])
        self.assertEqual(directory.query_candidates(self.filters, "00000006")["total"], 0)
        self.assertEqual(directory.query_candidates({**filters, "startup_only": True}, "00000006")["total"], 0)
        with patch.multiple(directory, INDEX_READ_ONLY=True, SOURCE=directory.SOURCE / "no-csv"):
            self.assertEqual(directory.query_candidates(filters, "00000006")["total"], 1)

    def test_generates_a_reference_using_only_selected_company_data(self):
        draft = """
        {"project":"示例：会计月结：独立模拟练习示例","items":[
            {"title":"凭证核对","action":"复核原始凭证并登记差异","deliverable":"差异表。","metric":"30 笔凭证"},
            {"title":"科目归类","action":"按科目整理账表","deliverable":"账表","metric":"4/5 个科目归类通过，正确率 80%"},
            {"title":"底稿归档","action":"补齐月结附件并归档底稿","deliverable":"底稿","metric":"3/3 份底稿附件齐全，完整率 100%"}
        ]}
        """
        with patch.object(research, "run_codex", return_value=draft) as model, \
                patch.object(research, "sign_handoff", side_effect=lambda payload: payload):
            result = research.build_reference_handoff(self.filters, "00000001")
        self.assertEqual(result["refType"], "daily")
        self.assertEqual(result["project"], "会计月结")
        self.assertEqual(result["companyContext"]["companies"], ["TEST ACCOUNTING LTD"])
        self.assertIn("会计与审计", model.call_args.args[0])
        self.assertIn("输出差异表。（示例数据：30 笔凭证", result["items"][0]["action"])
        with patch.object(research, "run_codex", return_value=draft.replace("80%", "80").replace("100%", "100")):
            with self.assertRaisesRegex(ValueError, "至少两条"):
                research.build_reference_handoff(self.filters, "00000001")

    def test_verified_company_missing_from_csv_is_selectable_by_size_and_role(self):
        filters = {**self.filters, "role": "数据分析师", "company_size": "large"}
        companies = directory.query_candidates(filters)["companies"]
        tiktok = next(company for company in companies if company["companyId"] == "10165711")
        self.assertEqual(tiktok["nameZh"], "TikTok 英国")
        self.assertEqual(tiktok["sizeTier"], "large")
        self.assertEqual(tiktok["tags"], ["数据/BI"])
        self.assertFalse(tiktok["sourcedMatch"])
        self.assertIsNone(directory.selected_reference(filters, "10165711")[2])
        self.assertFalse(directory.query_candidates({**filters, "city": "布里斯托"})["companies"])
        self.assertNotIn("10165711", [company["companyId"] for company in
                         directory.query_candidates({**filters, "fortune_only": "true"})["companies"]])

    def test_recognition_filters_independently_of_size_and_applies_to_selection(self):
        data = self.reference_data
        public = {"03997679", "03846791", "03852652"}
        industry = "10933652"
        numbers = public | {industry, "05094083"}
        filters = {**self.filters, "role": "市场营销", "company_size": "medium", "end": "2026-08"}
        with patch.object(directory, "references", return_value={**data, "companies": {
            number: data["companies"][number] for number in numbers
        }}):
            def matches(**options):
                return {candidate["companyId"]: candidate
                        for candidate in directory.query_candidates({**filters, **options})["companies"]}

            self.assertEqual(set(matches()), public | {industry})
            self.assertEqual(set(matches(company_recognition="public")), public)
            self.assertEqual(set(matches(company_recognition="industry")), {industry})
            self.assertEqual(set(matches(role="数据分析师", company_recognition="industry", company_size="large")), {"05094083"})
            self.assertFalse(matches(company_recognition="unknown"))
            self.assertIn("00000001", matches(role="会计", company_size="any", company_recognition="unknown"))
            candidate, _, _ = directory.selected_reference({**filters, "company_recognition": "industry"}, industry)
            self.assertEqual(candidate["recognition"]["level"], "industry")
            self.assertTrue(candidate["recognition"]["source"].startswith("https://"))
            with self.assertRaises(LookupError):
                directory.selected_reference({**filters, "company_recognition": "public"}, industry)

    def test_event_planning_requires_local_evidence_and_keeps_operations_broad(self):
        data = self.reference_data
        event, generic, elsewhere = "09509474", "03997679", "10933652"
        source = "https://example.com/london-event"
        records = {key: dict(data["companies"][key]) for key in (event, generic, elsewhere)}
        records[event]["activityPlanning"] = [
            {"city": "伦敦", "summary": "面向本地受众策划演出", "source": source}
        ]
        records[elsewhere]["activityPlanning"] = [
            {"city": "布里斯托", "summary": "策划异地活动", "source": source}
        ]
        filters = {**self.filters, "role": "活动运营", "company_size": "medium",
                   "company_recognition": "public", "end": "2026-08"}
        with patch.object(directory, "references", return_value={**data, "companies": records}):
            result = directory.query_candidates(filters)
            self.assertEqual([company["companyId"] for company in result["companies"]], [event])
            company, role, _ = directory.selected_reference(filters, event)
            self.assertEqual(role["id"], "event-planner")
            self.assertEqual(company["activityPlanning"]["source"], source)
            self.assertEqual(company["tags"], ["活动策划"])
            self.assertEqual(company["matchReason"]["kind"], "activity")
            self.assertEqual(company["matchReason"]["source"], source)
            self.assertEqual(directory.query_candidates({**filters, "company_recognition": "industry"})["total"], 0)
            with self.assertRaises(LookupError):
                directory.selected_reference(filters, generic)
            operations = directory.query_candidates({**filters, "role": "用户运营"})
            self.assertIn(generic, {company["companyId"] for company in operations["companies"]})

    def test_startup_filter_is_independent_of_employee_size(self):
        data = self.reference_data
        number = "10165711"
        example = {**data["companies"][number], "sizeTier": "unknown", "startup": True,
                   "startupStage": "A 轮", "startupSource": "https://example.com/funding"}
        filters = {**self.filters, "role": "数据分析师", "startup_only": True}
        self.assertEqual(directory.query_candidates(filters)["total"], 0)
        with patch.object(directory, "references", return_value={**data, "companies": {number: example}}):
            candidate, _, _ = directory.selected_reference(filters, number)
            self.assertEqual(candidate["startup"], {"isStartup": True, "stage": "A 轮",
                                                    "source": "https://example.com/funding"})
            self.assertEqual(candidate["sizeTier"], "unknown")
            self.assertFalse(directory.query_candidates({**filters, "company_size": "small"})["companies"])

    def test_verified_llp_is_selectable_for_accounting_without_sic_or_accounts_band(self):
        number = "OC300001"
        data = self.reference_data
        record = data["companies"][number]
        with patch.object(directory, "references", return_value={**data, "companies": {
            number: {**record, "registry": {**record["registry"], "reportingBand": "", "sic": ""}},
        }}):
            company, _, project = directory.selected_reference({**self.filters, "company_size": "large"}, number)
        self.assertEqual(company["nameZh"], "安永英国")
        self.assertEqual(company["tags"], ["财务/会计"])
        self.assertEqual(company["sizeTier"], "large")
        self.assertIsNone(project)

    def test_local_operations_and_fortune_year_use_verified_evidence(self):
        number = "01624297"
        data = self.reference_data
        filters = {**self.filters, "role": "AI 产品经理", "company_size": "large", "fortune_only": "true"}
        with patch.object(directory, "references", return_value={**data, "companies": {
            number: data["companies"][number],
        }}):
            company, _, _ = directory.selected_reference(filters, number)
            self.assertEqual(company["registrationCity"], "雷丁")
            self.assertEqual(company["localOperation"]["cityZh"], "伦敦")
            self.assertEqual([entry["year"] for entry in company["fortune500"]], [2025])
            self.assertFalse(directory.query_candidates({**filters, "end": "2024-12"})["companies"])
            self.assertFalse(directory.query_candidates({**filters, "city": "布里斯托"})["companies"])

    def test_energy_industry_accepts_operating_evidence_and_legacy_labels(self):
        number = "11738816"
        fixture = {**self.reference_data, "companies": {number: self.reference_data["companies"][number]}}
        filters = {**self.filters, "role": "能源交易员", "company_size": "large", "fortune_only": "true", "end": "2026-11"}
        with patch.object(directory, "references", return_value=fixture):
            for group, subtype in (("energy", ""), ("energy", "oil-gas"), ("能源／化工／环保", "石油／石化")):
                result = directory.query_candidates({**filters, "industry": group, "subindustry": subtype}, number)
                self.assertEqual(result["total"], 1)
            self.assertEqual(directory.query_candidates({**filters, "industry": "education"}, number)["total"], 0)
        role = directory.role_context("能源交易员", "复核成交单、头寸和敞口限额。")
        self.assertEqual(role["id"], "energy-trader")
        self.assertEqual(len(role["matchedDirections"]), 3)

    def test_source_is_kept_only_for_a_matching_jd(self):
        filters = {**self.filters, "role": "AI 产品经理"}
        combo = {**filters, "jd": "岗位职责：整理候选算法评分规则。\n设置算法优化的验收门槛。"}
        company, _, project = directory.selected_reference(combo, "07386350")
        self.assertEqual(project["name"], "AlphaEvolve")
        self.assertIn("AlphaEvolve", company["matchReason"]["detail"])
        self.assertEqual(company["matchReason"]["duty"], "整理候选算法评分规则。")
        self.assertIn("业务可关联", company["matchReason"]["dutyLabel"])
        unrelated = {**filters, "jd": "负责 RAG 召回与重排评测。\n制定文档权限和引用验收。"}
        company, _, project = directory.selected_reference(unrelated, "07386350")
        self.assertTrue(company["sourcedMatch"])
        self.assertIsNone(project)
        self.assertIn("完整覆盖待核", company["matchReason"]["note"])

    def test_company_business_selects_a_distinct_role_duty_and_the_relevant_jd_line(self):
        data = self.reference_data
        ids = ("00741598", "01624297")
        filters = {**self.filters, "role": "AI 产品经理"}
        prototype = "访谈企业客户、整理试点需求并定义原型验收标准。"
        model = "设计语言模型输出的评测集并定义版本回归阈值。"
        unrelated = "搭建 RAG 知识库，负责召回与重排评测。"
        facts = {number: data["companies"][number] for number in ids}
        with patch.object(directory, "references", return_value={**data, "companies": facts}):
            default = [directory.query_candidates(filters, number)["companies"][0]["matchReason"] for number in ids]
            self.assertTrue(all(reason["kind"] == "local" for reason in default))
            self.assertIn("伦敦创新工作室", default[0]["detail"])
            self.assertIn("原型验收", default[0]["duty"])
            self.assertIn("伦敦 AI Hub", default[1]["detail"])
            self.assertIn("版本差异", default[1]["duty"])
            with_jd = {**filters, "jd": "\n".join((model, prototype))}
            reasons = [directory.query_candidates(with_jd, number)["companies"][0]["matchReason"] for number in ids]
            self.assertEqual([reason["duty"] for reason in reasons], [prototype, model])
            self.assertTrue(all("业务可关联" in reason["dutyLabel"] for reason in reasons))
            rag = directory.query_candidates({**filters, "jd": unrelated}, ids[1])["companies"][0]["matchReason"]
            self.assertEqual(rag["duty"], unrelated)
            self.assertIn("不足以对应", rag["note"])

    def test_jd_shortlist_admits_local_evidence_without_a_matching_tag(self):
        data = self.reference_data
        food, studio = "00052457", "00259661"
        facts = {number: dict(data["companies"][number]) for number in (food, studio)}
        facts[studio]["registry"] = {**facts[studio]["registry"], "roleTags": ["科研"]}
        duty = "Edit video, audio and imagery for web and social media."
        filters = {**self.filters, "role": "传媒内容运营", "jd": duty}
        with patch.object(directory, "references", return_value={**data, "companies": facts}):
            result = directory.query_candidates(filters)
            self.assertEqual(result["scope"], "local-duty")
            self.assertEqual(result["total"], 1)
            winner = result["companies"][0]
            self.assertEqual(winner["companyId"], studio)
            self.assertEqual(winner["matchReason"]["duty"], duty)
            self.assertEqual(winner["matchReason"]["dutySignals"][0]["business"], "影视节目制作")

    def test_jd_event_ranking_prefers_conference_evidence_and_names_the_scope_gap(self):
        data = self.reference_data
        venue, conference = "00057186", "02120366"
        facts = {number: data["companies"][number] for number in (venue, conference)}
        duty = "Manage all logistics for policy events and coordinate on-site delivery."
        filters = {**self.filters, "role": "活动策划", "jd": duty, "end": "2026-08"}
        with patch.object(directory, "references", return_value={**data, "companies": facts}):
            result = directory.query_candidates(filters)
            self.assertEqual(result["scope"], "local-duty")
            self.assertEqual([company["companyId"] for company in result["companies"]], [conference, venue])
            for company in result["companies"]:
                self.assertEqual(company["matchReason"]["duty"], duty)
                self.assertIn("政策活动场景仍待核", company["matchReason"]["note"])

    def test_revision_keeps_other_items_and_deduplicates_metric_label(self):
        def item(title, action, deliverable, metric, ids):
            return dict(title=title, action=action, deliverable=deliverable, metric=metric, requirementIds=ids)

        filters = {**self.filters, "jd": "核对原始凭证。\n按科目核算账表。"}
        draft = [
            item("凭证核对", "复核原始凭证并登记差异", "差异台账", "示例：40 笔中发现 3 笔异常", ["J1"]),
            item("科目归类", "按科目整理账表", "账表", "4/5 个科目归类通过，正确率 80%", ["J2"]),
            item("底稿归档", "补齐月结附件并归档底稿", "底稿", "3/3 份底稿附件齐全，完整率 100%", ["J2"]),
        ]
        model = lambda items: json.dumps({"project": "会计练习", "items": items}, ensure_ascii=False)
        with patch.object(research, "handoff_key", return_value=b"x" * 32), \
                patch.object(research, "run_codex") as generate:
            generate.return_value = model(draft)
            first = research.build_reference_handoff(filters, "00000001")
            original = research.verify_reference(first)
            second = research.sign_handoff({**original, "companyId": "00000002"})
            conflicts = research.review_batch([second, first])
            self.assertEqual([x["itemIndex"] for x in conflicts], [0, 1, 2])
            generate.return_value = model([item("凭证抽检", "抽取分层样本检查收付款附件", "抽检清单",
                                               "复核 28 份凭证，确认附件字段完整", ["J1"])])
            revised = research.build_reference_handoff(filters, "00000001", revision={
                "envelope": first, "indices": [0], "avoid": [conflicts[0]["avoid"]],
            })
            new = research.verify_reference(revised)
            self.assertEqual(new["items"][1:], original["items"][1:])
            self.assertIn("示例数据：40 笔", original["items"][0]["action"])
            self.assertEqual(new["items"][0]["title"], "凭证抽检")
            generate.return_value = model([item("凭证抽检", "核对凭证", "凭证", "28 笔", ["J2"])])
            with self.assertRaisesRegex(ValueError, "必备 JD"):
                research.build_reference_handoff(filters, "00000001", revision={"envelope": first, "indices": [0]})

    def test_links_public_project_by_registration_number(self):
        filters = {**self.filters, "role": "AI 产品经理"}
        _, _, project = directory.selected_reference(filters, "07386350")
        self.assertEqual(project["name"], "AlphaEvolve")
        self.assertFalse(directory.query_candidates({**filters,"end": "2025-04"})["companies"])


if __name__ == "__main__":
    unittest.main()
