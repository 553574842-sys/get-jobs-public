"""Build the template library's WebP pages from the Get Jobs PDF previews."""

import argparse
from base64 import b64decode
from hashlib import sha256
from io import BytesIO
import json
from pathlib import Path
from urllib.request import Request, urlopen

from PIL import Image


def render_page(api, template, sample):
    payload = {
        "title": template["name"],
        "content": sample,
        "layout": {"template": template["id"], "fontSize": 10.5, "lineHeight": 1.65},
    }
    request = Request(
        api.rstrip("/") + "/api/resumes/preview",
        data=json.dumps(payload, ensure_ascii=False).encode("utf-8"),
        headers={"Content-Type": "application/json"},
    )
    with urlopen(request, timeout=75) as response:
        preview = json.load(response)
    if preview["totalPages"] != 1 or len(preview["images"]) != 1:
        raise ValueError(f"{template['name']} needs a one-page sample")
    prefix, encoded = preview["images"][0].split(",", 1)
    if prefix != "data:image/png;base64":
        raise ValueError(f"{template['name']} returned an unsupported preview image")
    return b64decode(encoded, validate=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api", default="http://127.0.0.1:19527", help="Local Get Jobs backend URL")
    parser.add_argument("--png-dir", type=Path, help="Use existing renderer outputs named <template-id>.png")
    parser.add_argument("--templates", nargs="+", help="Update only these template IDs, preserving existing previews")
    args = parser.parse_args()
    front = Path(__file__).resolve().parents[1]
    resume = front / "app" / "resume"
    templates = front.parent / "src" / "main" / "resources" / "resume-templates.json"
    catalog = json.loads(templates.read_text(encoding="utf-8"))
    if args.templates:
        unknown = set(args.templates) - {template["id"] for template in catalog}
        if unknown:
            parser.error(f"Unknown template IDs: {sorted(unknown)}")
        catalog = [template for template in catalog if template["id"] in args.templates]
    sample = "\n".join(json.loads((resume / "resume-template-sample.json").read_text(encoding="utf-8")))
    assets = front / "public" / "resume-template-previews"
    assets.mkdir(parents=True, exist_ok=True)
    manifest = resume / "resume-template-previews.json"
    files = json.loads(manifest.read_text(encoding="utf-8")) if args.templates and manifest.exists() else {}
    for template in catalog:
        template_id = template["id"]
        image = ((args.png_dir / f"{template_id}.png").read_bytes() if args.png_dir
                 else render_page(args.api, template, sample))
        encoded = BytesIO()
        with Image.open(BytesIO(image)) as page:
            page.convert("RGB").resize((992, 1403), Image.Resampling.LANCZOS).save(
                encoded, format="WEBP", lossless=True, method=4
            )
        contents = encoded.getvalue()
        filename = f"{template_id}-{sha256(contents).hexdigest()[:12]}.webp"
        (assets / filename).write_bytes(contents)
        files[template_id] = filename
    pending = manifest.with_suffix(".tmp")
    pending.write_text(json.dumps(files, indent=2) + "\n", encoding="utf-8")
    pending.replace(manifest)
    print(f"Generated {len(catalog)} PDF sample previews; catalog contains {len(files)} images.")


if __name__ == "__main__":
    main()
