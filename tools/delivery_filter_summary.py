"""Count filter events in the latest local Get Jobs server session."""
from collections import Counter
from pathlib import Path
import re

counts = Counter()
log = Path(__file__).resolve().parents[1] / "web-backend.log"
with log.open(encoding="utf-8", errors="replace") as stream:
    for raw in stream:
        line = re.sub(r"\x1b\[[0-9;]*m", "", raw).strip()
        if "Picked up JAVA_TOOL_OPTIONS" in line:
            counts.clear()
        match = re.search(r"筛选 (boss|51job) \| [^|]+ \| (.+)", line)
        if match:
            counts[match.groups()] += 1
        elif "统一条件跳过 | " in line:
            counts["统一条件", line.rsplit(" | ", 1)[-1]] += 1
for (site, reason), n in counts.most_common():
    print(site, reason, n, "次")
