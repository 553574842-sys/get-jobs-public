import argparse
from pathlib import Path
from shutil import copy2, copyfileobj, copytree, ignore_patterns
import sqlite3
from zipfile import ZipFile


ROOT = Path(__file__).resolve().parents[1]
DESKTOP = ROOT / "desktop"
RESEARCH_FILES = (
    "panel.py", "research.py", "company_directory.py", "reference_material.json",
    "capability_library.json", "industry_catalog.json",
)
TEMPLATE_CATALOGS = {"boss_option", "job51_option", "liepin_option", "zhilian_option"}


def clean_template(source, destination):
    with sqlite3.connect(source.resolve().as_uri() + "?mode=ro", uri=True) as db:
        tables = {name for (name,) in db.execute("SELECT name FROM sqlite_master WHERE type = 'table'")}
        for table in sorted(tables - TEMPLATE_CATALOGS - {"sqlite_sequence"}):
            identifier = '"' + table.replace('"', '""') + '"'
            if db.execute(f"SELECT EXISTS (SELECT 1 FROM {identifier})").fetchone()[0]:
                raise ValueError(f"Database template contains rows in {table}")
        if "sqlite_sequence" in tables:
            sequenced = {name for (name,) in db.execute("SELECT name FROM sqlite_sequence")}
            if sequenced - TEMPLATE_CATALOGS:
                raise ValueError("Database template contains user table sequences")
        db.execute("VACUUM INTO ?", (str(destination),))


def clean_web_jar(source, destination):
    # The Node web server serves its own UI. Omit embedded static duplicates and README illustrations.
    prefixes = ("BOOT-INF/classes/dist/", "BOOT-INF/classes/images/")
    with ZipFile(source) as original, ZipFile(destination, "w") as clean:
        for entry in original.infolist():
            if entry.filename.startswith(prefixes) or entry.filename == "BOOT-INF/classes/img.png":
                continue
            with original.open(entry) as content, clean.open(entry, "w") as output:
                copyfileobj(content, output)


def stage(jar, target, *, clean=False):
    assets = ROOT / "front" / "out"
    driver = ROOT / "build" / "patchright-driver" / "package"
    files = {
        "resources/backend/getjobs.jar": jar,
        "resources/backend/getjobs.db.template": DESKTOP / "getjobs.db.template",
        "DEPLOY-web.md": DESKTOP / "DEPLOY-web.md",
        "LICENSE": ROOT / "LICENSE",
        **{f"desktop/{name}": DESKTOP / name for name in ("web.cjs", "isolated-web.cjs", "runtime.cjs", "workspace.cjs", "web-control.cjs", "research.cjs", "codex.cjs", "public-access.cjs")},
        **{f"resources/research/{name}": DESKTOP / "research" / name for name in RESEARCH_FILES},
    }
    for required in (*files.values(), assets / "index.html", driver / "cli.js"):
        if not required.is_file():
            raise FileNotFoundError(required)

    target.mkdir(parents=True)
    for name, source in files.items():
        destination = target / name
        destination.parent.mkdir(parents=True, exist_ok=True)
        if clean and name == "resources/backend/getjobs.jar":
            clean_web_jar(source, destination)
        elif clean and name == "resources/backend/getjobs.db.template":
            clean_template(source, destination)
        else:
            copy2(source, destination)
    copytree(assets, target / "resources/ui", ignore=ignore_patterns("web-preview", "*.map") if clean else None)
    copytree(driver, target / "resources/backend/patchright-driver/package")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Stage Get Jobs using the built static UI and JAR")
    parser.add_argument("--jar", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True, help="A new release directory")
    parser.add_argument("--clean", action="store_true", help="Stage an initialized bundle for a separate web instance")
    args = parser.parse_args()
    stage(args.jar, args.output, clean=args.clean)
