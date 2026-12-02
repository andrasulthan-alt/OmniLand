#!/usr/bin/env python3
"""Merges the device test results of several Android versions into one table.

    python3 scripts/device-test-summary.py <dir> [--informational LABEL ...]

<dir> holds one folder per run, named like the artifacts (device-test-api33, ...),
each with the results.txt and device.txt written by device-test.sh. Prints a
Markdown table (check x Android version, PASS/FAIL/SKIP) and exits 1 when any check
failed or a run left no results. Runs named with --informational (e.g. api35-16k)
are shown but don't change the exit code.
"""

import os
import re
import sys

LINE = re.compile(r"^(PASS|FAIL|SKIP)\s+(\S+)\s+(.*?)(?:\s+--\s+(.*))?$")


def sort_key(check_id):
    # "1a" < "1b" < "2a" < "10a"; non-numeric ids last.
    m = re.match(r"(\d+)(.*)", check_id)
    return (int(m.group(1)), m.group(2)) if m else (10**6, check_id)


def run_key(name):
    m = re.search(r"api(\d+)", name)
    return (int(m.group(1)) if m else 0, name)


def main():
    args = sys.argv[1:]
    informational = set()
    while "--informational" in args:
        i = args.index("--informational")
        informational.update(args[i + 1 : i + 2])
        del args[i : i + 2]
    root = args[0] if args else "."
    runs = sorted(
        (d for d in os.listdir(root) if os.path.isdir(os.path.join(root, d))),
        key=run_key,
    )
    names = {}
    table = {}
    devices = {}
    bad = False
    for run in runs:
        label = run.replace("device-test-", "")
        results = os.path.join(root, run, "results.txt")
        device = os.path.join(root, run, "device.txt")
        if os.path.exists(device):
            with open(device, encoding="utf-8", errors="replace") as f:
                devices[label] = f.readline().strip()
        if not os.path.exists(results):
            table.setdefault("(run)", {})[label] = "no results"
            names["(run)"] = "device test ran"
            bad = bad or label not in informational
            continue
        with open(results, encoding="utf-8", errors="replace") as f:
            for line in f:
                m = LINE.match(line.rstrip("\n"))
                if not m:
                    continue
                status, cid, name, detail = m.groups()
                names.setdefault(cid, name)
                table.setdefault(cid, {})[label] = status
                if status == "FAIL" and label not in informational:
                    bad = True
    labels = [r.replace("device-test-", "") for r in runs]
    if not labels:
        print("No device test results found.")
        return 1

    out = ["## OmniLand device test", ""]
    out.append("| Check | " + " | ".join(labels) + " |")
    out.append("|---|" + "---|" * len(labels))
    for cid in sorted(table, key=sort_key):
        cells = []
        for label in labels:
            v = table[cid].get(label, "-")
            cells.append({"PASS": "PASS", "FAIL": "**FAIL**", "SKIP": "skipped"}.get(v, v))
        out.append(f"| {cid} {names[cid]} | " + " | ".join(cells) + " |")
    out.append("")
    for label in labels:
        n_pass = sum(1 for c in table.values() if c.get(label) == "PASS")
        n_fail = sum(1 for c in table.values() if c.get(label) == "FAIL")
        n_skip = sum(1 for c in table.values() if c.get(label) == "SKIP")
        dev = devices.get(label, "")
        note = " (informational)" if label in informational else ""
        skipped = f", {n_skip} skipped" if n_skip else ""
        out.append(f"- **{label}**{note}: {n_pass} passed, {n_fail} failed{skipped}. {dev}")
    out.append("")
    out.append("Evidence (screenshots, dumps, logcat) is in each device-test-api* artifact.")
    print("\n".join(out))
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
