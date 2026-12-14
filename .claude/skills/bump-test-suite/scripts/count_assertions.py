#!/usr/bin/env python3
"""Count official JSON-Schema-Test-Suite assertions the way OfficialTestSuiteRunner runs them.

Usage: count_assertions.py [SUITE_TESTS_DIR]   (default: ../JSON-Schema-Test-Suite/validation/tests)

The suite keeps one set of test cases for every dialect (#117); a case applies to a dialect when its `compatibility`
allows it. Keep SKIPPED, OPTIONAL and the tag rule in sync with src/test/kotlin/org/ktson/OfficialTestSuiteRunner.kt.
"""
import json
import os
import sys

DIALECTS = {"draft2019-09": 2019, "draft2020-12": 2020}
SKIPPED = {"vocabulary.json", "infinite-loop-detection.json", "infinite-loop-detection-legacy.json"}
OPTIONAL = {"optional/bignum.json", "optional/ecmascript-regex.json"}
FORMAT_TAGS = {"format-assertion", "format-annotation"}


def compatible(compatibility, release: int) -> bool:
    """The matching algorithm of the suite's validation/README.md."""
    if compatibility is None:
        return True
    result = True
    for constraint in (c.strip() for c in compatibility.split(",")):
        if constraint.startswith("<="):
            version = int(constraint[2:])
            result = release <= version
        elif constraint.startswith("="):
            version = int(constraint[1:])
            result = release == version
        else:
            version = int(constraint)
            result = release >= version
        if release <= version:
            break
    return result


def runs(rel: str, case: dict) -> bool:
    file_runs = ("/" not in rel and rel not in SKIPPED) or rel in OPTIONAL
    return file_runs and all(tag in FORMAT_TAGS for tag in case.get("tags", []))


def main() -> None:
    base = sys.argv[1] if len(sys.argv) > 1 else "../JSON-Schema-Test-Suite/validation/tests"
    total = run = 0
    for dialect, release in DIALECTS.items():
        d_total = d_run = 0
        for dirpath, _, files in os.walk(base):
            for name in files:
                if not name.endswith(".json"):
                    continue
                path = os.path.join(dirpath, name)
                rel = os.path.relpath(path, base).replace(os.sep, "/")
                with open(path, encoding="utf-8") as f:
                    cases = json.load(f)["tests"]
                for case in cases:
                    if not compatible(case.get("compatibility"), release):
                        continue
                    d_total += len(case["tests"])
                    if runs(rel, case):
                        d_run += len(case["tests"])
        print(f"{dialect}: total={d_total} run={d_run} excluded={d_total - d_run}")
        total += d_total
        run += d_run
    print(f"ALL: total={total} run={run} excluded={total - run}")


if __name__ == "__main__":
    main()
