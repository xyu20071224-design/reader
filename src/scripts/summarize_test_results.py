"""Report actual Gradle test results, including skips and missing XML, on all runners."""
from pathlib import Path
import sys
import xml.etree.ElementTree as ET


def summarize(directory):
    totals = dict.fromkeys(("tests", "failures", "errors", "skipped"), 0)
    for path in sorted(directory.glob("TEST-*.xml")):
        suite = ET.parse(path).getroot()
        for field in totals:
            totals[field] += int(suite.get(field, "0"))
        for case in suite.iter("testcase"):
            for detail in case:
                if detail.tag in {"failure", "error", "skipped"}:
                    print(detail.tag, case.get("classname"), case.get("name"), detail.get("type", ""))
    print(directory.as_posix(), " ".join(f"{k}={v}" for k, v in totals.items()))
    return totals["tests"] > 0 and not (totals["failures"] or totals["errors"])


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    reports = [summarize(Path(arg)) for arg in sys.argv[1:]]
    if not reports or not all(reports):
        sys.exit("Missing or failing Gradle test results")
