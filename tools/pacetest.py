"""SOSGSGMP co-op pacing test (test tooling only): tools/twopc.py --here --coop with a scripted host, then a summary.

    python tools\pacetest.py run --here --coop --from-save SAVE --steps 999999 --tag pace1 [twopc args...]
    python tools\pacetest.py summary build\twopc\runs\pace1 build\twopc\inst

run is twopc.py as is, plus the host's speed script below and an endat for both games.

The script (seconds after the host's Go): speed drops from 25x to 1x and 5x, and 250x, each as the host's own press
(the autopilot's `speed`). The summary reads both games' session logs and events: for each press, how long each PC
held in the 10 s after it; every freeze line; every campaign save with its freeze frame; and the lowest frame rate
around the 250x press.
"""
import json
import os
import pathlib
import re
import sys
import time

TOOLS = str(pathlib.Path(__file__).resolve().parent)

# (seconds after Go, command for the host)
SCRIPT = [
    (15, "speed 25"), (35, "speed 1"), (45, "speed 25"), (65, "speed 5"), (75, "speed 25"), (95, "speed 1"),
    (105, "speed 25"), (125, "speed 5"), (135, "speed 25"), (155, "speed 1"), (165, "speed 25"),
    (185, "speed 250"), (215, "speed 25"), (240, "speed 5"), (250, "speed 25"),
]
END_AFTER = int(os.environ.get("PACE_END_AFTER", "290"))  # seconds after Go: both games end at a step past the host's


def run(argv):
    sys.path.insert(0, TOOLS)
    import twopc  # noqa: E402
    state = {"go": None, "sent": 0, "ended": False}
    orig = twopc.coop_actions

    def coop_actions(texts, data, sent, rejoin=False):
        orig(texts, data, sent, rejoin)
        host = twopc.events(texts.get("host", ""))
        if state["go"] is None:
            gos = [e for e in host if e["event"] == "go"]
            if not gos:
                return
            state["go"] = time.time()
            twopc.log("pacetest: the host's Go seen; the script starts")
        el = time.time() - state["go"]
        while state["sent"] < len(SCRIPT) and SCRIPT[state["sent"]][0] <= el:
            cmd = SCRIPT[state["sent"]][1]
            with open(data["host"] / twopc.EVENTS.parent / "command.txt", "a", encoding="utf-8") as f:
                f.write(cmd + "\n")
            twopc.log("pacetest: %.0f s after Go, the host: %s" % (el, cmd))
            state["sent"] += 1
        if not state["ended"] and el >= END_AFTER:
            steps = [e["step"] for e in host if e["event"] == "hash"]
            end = (max(steps) if steps else 0) + 6000
            for who in ("host", "join"):
                with open(data[who] / twopc.EVENTS.parent / "command.txt", "a", encoding="utf-8") as f:
                    f.write("endat %d\n" % end)
            twopc.log("pacetest: both games end at step %d" % end)
            state["ended"] = True

    twopc.coop_actions = coop_actions
    sys.argv = [twopc.__file__] + argv
    twopc.main()


LINE = re.compile(r"^(\d\d):(\d\d):(\d\d)\.(\d\d\d) (.*)$")
HASH = re.compile(r"step (\d+) hash \w+ \| speed agreed ([\d.]+), game ([\d.]+).*?\| ([\d.]+) fps.*\| held ([\d.]+) s, longest ([\d.]+) s")


def parse_log(path):
    """(seconds of day, text) per line, and the hash lines as (t, step, agreed, fps, held)."""
    lines, hashes = [], []
    for raw in path.read_text(encoding="utf-8", errors="replace").splitlines():
        m = LINE.match(raw)
        if not m:
            continue
        t = int(m.group(1)) * 3600 + int(m.group(2)) * 60 + int(m.group(3)) + int(m.group(4)) / 1000
        text = m.group(5)
        lines.append((t, text))
        h = HASH.search(text)
        if h:
            hashes.append((t, int(h.group(1)), float(h.group(2)), float(h.group(4)), float(h.group(5))))
    return lines, hashes


def held_at(hashes, t):
    """The held total of the last hash line at or before t (0 before the first)."""
    v = 0.0
    for h in hashes:
        if h[0] > t:
            break
        v = h[4]
    return v


def summary(run_dir, inst):
    run_dir, inst = pathlib.Path(run_dir), pathlib.Path(inst)
    logs = {}
    for who, k in (("host", "1"), ("join", "2")):
        found = sorted((inst / k / "songsofsyx" / "sosgsgmp" / "logs").rglob("*-%s-*.log" % ("host" if who == "host" else "join")),
                       key=lambda p: p.stat().st_mtime)
        if not found:
            print("%s: no session log under %s" % (who, inst / k))
            continue
        logs[who] = parse_log(found[-1])
        print("%s log: %s" % (who, found[-1]))
    evs = [json.loads(l) for l in (run_dir / "host-events.jsonl").read_text(encoding="utf-8").splitlines() if l.strip()]
    cmds = [e for e in evs if e["event"] == "cmd" and e["action"].startswith("speed ")]
    print("\nPRESSES (held in the 10 s after each press, from the hash lines' held totals)")
    prev = None
    for e in cmds:
        lt = time.localtime(e["t"] / 1000)
        t = lt.tm_hour * 3600 + lt.tm_min * 60 + lt.tm_sec + (e["t"] % 1000) / 1000
        row = "  %s %-10s" % (time.strftime("%H:%M:%S", lt), e["action"])
        for who in ("host", "join"):
            if who in logs:
                h = logs[who][1]
                row += "  %s held +%.2f s" % (who, held_at(h, t + 10) - held_at(h, t - 0.5))
                fps = [x[3] for x in h if t <= x[0] <= t + 30]
                if e["action"] == "speed 250" and fps:
                    row += " (fps min %.1f over 30 s)" % min(fps)
        print(row + ("   [drop from %s]" % prev if prev and float(e["action"].split()[1]) < float(prev) else ""))
        prev = e["action"].split()[1]
    for who in ("host", "join"):
        if who not in logs:
            continue
        lines, hashes = logs[who]
        print("\n%s: held total %.1f s at the last hash line (step %d)" % (who, hashes[-1][4] if hashes else 0,
                                                                        hashes[-1][1] if hashes else -1))
        for t, text in lines:
            if text.startswith(("freeze:", "speed:", "hold over")) or re.match(r"save \d+ ", text):
                print("  %s %s" % (time.strftime("%H:%M:%S", time.gmtime(t)) + ".%03d" % int(t % 1 * 1000), text[:230]))
        speeds = [(x[0], x[2], x[3]) for x in hashes]
        if speeds:
            print("  agreed speeds seen: %s" % sorted(set(s[1] for s in speeds)))


if __name__ == "__main__":
    if len(sys.argv) >= 2 and sys.argv[1] == "run":
        run(sys.argv[2:])
    elif len(sys.argv) == 4 and sys.argv[1] == "summary":
        summary(sys.argv[2], sys.argv[3])
    else:
        print(__doc__)
        sys.exit(2)
