import argparse
import base64
from contextlib import closing
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import re
import sqlite3
import sys
from tempfile import TemporaryDirectory
from urllib.parse import parse_qs, urlsplit
import webbrowser

ROOT = Path(__file__).resolve().parent
# 内嵌 Python 的 ._pth 会隔离脚本目录。
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))
import company_directory
import research

FILTER_FIELDS = (
    "role", "country", "city", "start", "end", "company_size", "company_recognition",
    "fortune_only", "startup_only", "industry", "subindustry", "jd",
)
IMAGE_FORMATS = {
    "data:image/png;base64": (".png", b"\x89PNG\r\n\x1a\n"),
    "data:image/jpeg;base64": (".jpg", b"\xff\xd8\xff"),
    "data:image/webp;base64": (".webp", b"RIFF"),
}
SAVED_SCHEMA = """
CREATE TABLE IF NOT EXISTS saved_reference (
    id INTEGER PRIMARY KEY,
    signature TEXT NOT NULL,
    envelope TEXT NOT NULL,
    jd TEXT NOT NULL,
    saved_at TEXT NOT NULL,
    UNIQUE(signature, jd)
)
"""


def candidate_filters(data):
    filters = {field: str(data.get(field, "")).strip() for field in FILTER_FIELDS}
    month = r"[1-9][0-9]{3}-(?:0[1-9]|1[0-2])"
    if not all(re.fullmatch(month, filters[key]) for key in ("start", "end")) or filters["start"] > filters["end"]:
        raise ValueError("请提供有效的起止年月（YYYY-MM）。")
    if not all(0 < len(filters[key]) <= 120 for key in ("role", "country", "city")) or len(filters["jd"]) > 12000:
        raise ValueError("请检查岗位、国家／地区、城市与 JD 长度。")
    if filters["company_size"] not in ("any", "large", "medium", "small", "unknown"):
        filters["company_size"] = "any"
    if filters["company_recognition"] not in company_directory.RECOGNITION_LEVELS | {"any", "unknown"}:
        filters["company_recognition"] = "any"
    company_directory.industry_filter(filters["industry"], filters["subindustry"])
    return filters


def write_jd_image(attachment, folder):
    if not attachment:
        return None
    try:
        header, encoded = attachment.split(",", 1)
        suffix, signature = IMAGE_FORMATS[header]
        image = base64.b64decode(encoded, validate=True)
        if len(image) > 5 * 1024 * 1024 or not image.startswith(signature) or (suffix == ".webp" and image[8:12] != b"WEBP"):
            raise ValueError
    except (AttributeError, ValueError, KeyError) as error:
        raise ValueError("请提供不超过 5 MB 的 PNG、JPEG 或 WebP 截图。") from error
    path = Path(folder) / ("jd" + suffix)
    path.write_bytes(image)
    return path


def saved_reference_row(row):
    reference_id, envelope, jd, saved_at = row
    return {"id": reference_id, "envelope": json.loads(envelope), "jd": jd, "savedAt": saved_at}


def list_saved_references():
    path = ROOT / "saved-references.sqlite3"
    if not path.exists():
        return []
    with closing(sqlite3.connect(path)) as database:
        database.execute(SAVED_SCHEMA)
        rows = database.execute("SELECT id, envelope, jd, saved_at FROM saved_reference ORDER BY id DESC")
        return [saved_reference_row(row) for row in rows]


def save_reference(data):
    envelope = data["envelope"]
    jd = data.get("jd", "")
    if not isinstance(jd, str) or len(jd) > 12_000:
        raise ValueError("岗位 JD 最多 12,000 字。")
    research.verify_reference(envelope)
    signed = {"payload": envelope["payload"], "signature": envelope["signature"]}
    with closing(sqlite3.connect(ROOT / "saved-references.sqlite3")) as database, database:
        database.execute(SAVED_SCHEMA)
        database.execute(
            "INSERT INTO saved_reference (signature, envelope, jd, saved_at) VALUES (?, ?, ?, ?) "
            "ON CONFLICT(signature, jd) DO NOTHING",
            (signed["signature"], json.dumps(signed), jd, datetime.now(timezone.utc).isoformat()),
        )
        row = database.execute("SELECT id, envelope, jd, saved_at FROM saved_reference WHERE signature=? AND jd=?",
                               (signed["signature"], jd)).fetchone()
    return saved_reference_row(row)


class Panel(BaseHTTPRequestHandler):
    def send(self, status, data, kind):
        self.send_response(status)
        self.send_header("Content-Type", kind + "; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data.encode("utf-8"))

    def send_json(self, status, data):
        self.send(status, json.dumps(data, ensure_ascii=False), "application/json")

    def do_GET(self):
        parts = urlsplit(self.path)
        if parts.path == "/":
            page = ROOT / "panel.html"
            if page.exists():
                self.send(200, page.read_text(encoding="utf-8-sig"), "text/html")
            else:
                self.send_json(404, {"error": "请从 Get Jobs 打开岗位研究页面。"})
            return
        if parts.path == "/research/saved-references":
            try:
                self.send_json(200, {"references": list_saved_references()})
            except (OSError, ValueError, sqlite3.Error):
                self.send_json(500, {"error": "无法读取本机保存的参考。"})
            return
        if parts.path == "/research/industries":
            options = [{"id": group["id"], "label": group["label"], "children": [
                {"id": child["id"], "label": child["label"]} for child in group["children"]
            ]} for group in company_directory.industry_catalog()]
            self.send_json(200, {"industries": options})
            return
        if parts.path != "/research/candidates":
            self.send_json(404, {"error": "接口不存在。"})
            return
        params = {field: values[0] for field, values in parse_qs(parts.query).items()}
        self.send_candidates(params)

    def send_candidates(self, params):
        try:
            filters = candidate_filters(params)
        except ValueError as error:
            self.send_json(400, {"error": str(error)})
            return
        try:
            result = company_directory.query_candidates(filters)
        except (OSError, ValueError, sqlite3.Error) as error:
            self.send_json(500, {"error": f"新版企业名录读取失败：{error}"})
            return
        self.send_json(200, result)

    def do_POST(self):
        origin = f"http://127.0.0.1:{self.server.server_port}"
        route = urlsplit(self.path).path
        limits = {
            "/research/company-reference": 7_100_000, "/research/jd-image": 7_100_000,
            "/research/candidates": 100_000, "/research/saved-references": 100_000,
            "/research/reference-review": 520_000,
        }
        if route not in limits:
            self.send_json(404, {"error": "接口不存在。"})
            return
        if self.headers.get("Origin") != origin:
            self.send_json(403, {"error": "请从本机岗位研究页面提交。"})
            return
        try:
            size = int(self.headers.get("Content-Length", "0"))
            if not 0 < size <= limits[route]:
                raise ValueError("提交的内容过长或为空。")
            data = json.loads(self.rfile.read(size))
            if not isinstance(data, dict):
                raise ValueError("提交内容无效。")
        except (TypeError, ValueError) as error:
            self.send_json(400, {"error": str(error) or "提交内容无效。"})
            return
        if route == "/research/candidates":
            self.send_candidates(data)
            return
        if route == "/research/reference-review":
            try:
                self.send_json(200, {"conflicts": research.review_batch(data.get("references"))})
            except (ValueError, KeyError, TypeError, AttributeError) as error:
                self.send_json(400, {"error": str(error) or "无法复核生成结果。"})
            return
        if route == "/research/jd-image":
            with TemporaryDirectory() as folder:
                try:
                    image = write_jd_image(data.get("jd_image"), folder)
                    if not image:
                        raise ValueError("请先粘贴岗位 JD 截图。")
                except ValueError as error:
                    self.send_json(400, {"error": str(error)})
                    return
                try:
                    text = research.read_jd_image(image)
                except (OSError, ValueError) as error:
                    self.send_json(502, {"error": str(error)})
                    return
            self.send_json(200, {"text": text, "requirements": company_directory.extract_jd_requirements(text)})
            return
        if route == "/research/saved-references":
            try:
                saved = save_reference(data)
            except (KeyError, TypeError, AttributeError, ValueError) as error:
                self.send_json(400, {"error": str(error) or "请选择生成成功的参考。"})
            except (OSError, sqlite3.Error):
                self.send_json(500, {"error": "无法保存参考，请重试。"})
            else:
                self.send_json(200, saved)
            return
        try:
            company_id = data["company"].strip()
            if not 0 < len(company_id) <= 120:
                raise ValueError("请选择企业。")
            filters = candidate_filters(data)
            attachment = data.get("jd_image", "")
        except (ValueError, TypeError, AttributeError, KeyError) as error:
            self.send_json(400, {"error": str(error) or "请检查岗位、地区和所选企业。"})
            return
        with TemporaryDirectory() as folder:
            try:
                image = write_jd_image(attachment, folder)
            except ValueError as error:
                self.send_json(400, {"error": str(error)})
                return
            self.send_company_reference(filters, company_id, image, data.get("revision"))

    def send_company_reference(self, filters, company_id, image, revision):
        streaming = self.headers.get("Accept") == "application/x-ndjson"

        def event(data):
            self.wfile.write((json.dumps(data, ensure_ascii=False) + "\n").encode("utf-8"))
            self.wfile.flush()

        def progress(stage, **details):
            event({"type": "stage", "stage": stage, **details})

        try:
            if streaming:
                self.send_response(200)
                self.send_header("Content-Type", "application/x-ndjson; charset=utf-8")
                self.send_header("Cache-Control", "no-store, no-transform")
                self.send_header("X-Accel-Buffering", "no")
                self.end_headers()
            try:
                result = research.build_reference_handoff(
                    filters, company_id, image, revision, progress=progress if streaming else None,
                )
                status = 200
            except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
                return
            except LookupError as error:
                status, result = 404, {"error": str(error)}
            except (OSError, ValueError, KeyError, TypeError, sqlite3.Error) as error:
                status, result = 502, {"error": str(error) or "生成参考失败，请重试。"}
            if streaming:
                event({"type": "result", "envelope": result} if status == 200 else {"type": "error", **result})
            else:
                self.send_json(status, result)
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            pass


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="启动 Get Jobs 岗位研究与简历面板")
    parser.add_argument("--port", type=int, default=8765, help="本地端口（默认 8765）")
    parser.add_argument("--open", action="store_true", help="启动后打开浏览器")
    args = parser.parse_args()
    with ThreadingHTTPServer(("127.0.0.1", args.port), Panel) as server:
        origin = f"http://127.0.0.1:{server.server_port}"
        print(origin, flush=True)
        if args.open:
            webbrowser.open(origin)
        server.serve_forever()
