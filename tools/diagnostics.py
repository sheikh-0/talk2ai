#!/usr/bin/env python3
"""Read Talk2AI diagnostics from an authorized ADB phone or an exported JSONL file."""
import argparse
import collections
import datetime as dt
import json
import os
from pathlib import Path
import subprocess
import sys


def pull(args):
    command = ["adb"]
    if args.serial:
        command += ["-s", args.serial]
    package = "com.talk2ai" + ("" if args.variant == "release" else "." + args.variant)
    result = subprocess.run(command + ["exec-out", "content", "read", "--uri",
                                      "content://" + package + ".diagnostics/events"],
                            capture_output=True, timeout=40, check=False)
    if result.returncode or result.stderr:
        raise ValueError("Check adb devices, select one with -s, and authorize debugging on the phone.")
    return result.stdout


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("file", nargs="?", type=Path, help="phone export or previous snapshot")
    parser.add_argument("-s", "--serial", help="ADB device if multiple are connected")
    parser.add_argument("--variant", choices=("debug", "staging", "release"), default="release")
    parser.add_argument("--tail", type=int, default=80, help="recent events to display, 0 for summary only")
    parser.add_argument("--output", type=Path, help="save a new private copy, never overwrite")
    args = parser.parse_args()
    raw = args.file.read_bytes() if args.file else pull(args)
    if not raw.strip():
        print("No recorded events. Check Diagnostics on the phone.")
        return
    try:
        rows = [json.loads(line) for line in raw.splitlines() if line.strip()]
        for row in rows:
            if not isinstance(row, dict) or not {"at", "build", "event", "process", "seq"} <= row.keys():
                raise ValueError
            row["local"] = dt.datetime.fromisoformat(row["at"].replace("Z", "+00:00")).astimezone()
    except (ValueError, TypeError, AttributeError) as error:
        raise ValueError("No valid Talk2AI log. Check that the selected app is 0.12 or later.") from error
    if args.output:
        with os.fdopen(os.open(args.output, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600), "wb") as target:
            target.write(raw)
    counts = collections.Counter(r["event"] for r in rows)
    print(f'{len(rows)} events from {rows[0]["local"]} to {rows[-1]["local"]} (computer time)')
    print(f'Builds {sorted(set(r["build"] for r in rows))}, sessions {counts["SESSION_START"]}, '
          f'marks {counts["MARK"]}, dropped {sum(r.get("dropped", 0) for r in rows)}')
    print("Wake matches", sum(e["event"] == "WAKE_RESULT" and e.get("accepted", False) for e in rows),
          "of", counts["WAKE_RESULT"], "decoder results")
    print("Navigation requests", counts["NAV_REQUEST"], "sent", counts["NAV_SENT"],
          "blocked", counts["NAV_BLOCKED"], "errors", counts["NAV_ERROR"])
    for row in rows[-args.tail:] if args.tail > 0 else []:
        skip = {"local", "at", "elapsedMs", "seq", "process", "session", "build", "event"}
        details = " ".join(f"{k}={v}" for k, v in row.items() if k not in skip)
        stamp = row["local"].strftime("%m-%d %H:%M:%S.%f")[:-3]
        print(stamp, row["process"], row.get("session", "-"), row["event"], details)


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, subprocess.SubprocessError) as problem:
        sys.exit(str(problem))
