"""SOSGSGMP two-PC test (game-over-network.md section 6): the mod plays a whole game by itself on this PC (host) and
on a second PC (joiner), through the menu, the map, the factions, the load, the landing party and N steps of play.

    set SOSGSGMP_REMOTE=user@address        the second PC (ssh with the key below; its game in C:\\SOSTest\\game)
    set SOSGSGMP_HOST_ADDRESS=26.x.x.x       this PC's address as the second PC reaches it
    python tools\\twopc.py --steps 3600 --tag T1

Each PC gets its own data folder (both mods on, its own settings), as SOSDET's rig makes them; the games run with
SOSGSGMP_AUTOPILOT set, write their milestones to sosgsgmp\\autopilot\\events.jsonl and quit at the last step. The runner
prints both PCs' events as they come and says whether both reached the end with the same hashes. Test tooling only:
nothing here is part of the mod.
"""
import argparse
import atexit
import base64
import json
import os
import pathlib
import re
import shutil
import subprocess
import sys
import time

ROOT = pathlib.Path(__file__).resolve().parent.parent
INST = ROOT / "build" / "twopc" / "inst"
RUNS = ROOT / "build" / "twopc" / "runs"
REAL = pathlib.Path(os.environ["APPDATA"]) / "songsofsyx"
GAME = pathlib.Path(os.environ["SOS_GAME_DIR"])
MODS = ("SOSDET", "SOSGSGMP")  # as installed (gradlew installMod in each repository)
# MOD_DIRS: a mod's folder when --mods-from names a branch build instead of the installed one, so a test of a branch
# never overwrites the mods the player has installed
MOD_DIRS = {}
REMOTE = os.environ.get("SOSGSGMP_REMOTE", "")
HOST_ADDRESS = os.environ.get("SOSGSGMP_HOST_ADDRESS", "")
KEY = os.environ.get("SOSGSGMP_REMOTE_KEY", str(pathlib.Path.home() / ".ssh" / "sosdet_laptop"))
SSH = ["ssh", "-i", KEY, "-o", "BatchMode=yes", "-o", "ConnectTimeout=20", "-o", "LogLevel=ERROR"]
REMOTE_ROOT = r"C:\SOSTest"
REMOTE_K = int(os.environ.get("SOSGSGMP_REMOTE_K", "2"))  # the remote data folder C:\SOSTest\inst\2 (its cache stays between runs)
EVENTS = pathlib.PurePath("sosgsgmp") / "autopilot" / "events.jsonl"
CAMPAIGNS = ("sosgsgmp/campaigns", "sosgsgmp-campaigns")  # the records; sosgsgmp-campaigns: older versions (SOS-155)
STEAM_APP_ID = "1162750"  # Songs of Syx; Steam reads it from SteamAppId when the game is not started by Steam


def log(msg):
    print("[twopc %s] %s" % (time.strftime("%H:%M:%S"), msg), flush=True)


def fail(msg):
    log("FAIL: " + msg)
    sys.exit(1)


def remote_ps(script):
    """Runs a PowerShell script on the second PC; returns its output (encoded, so nothing in it needs quoting)."""
    wrapped = "$ProgressPreference='SilentlyContinue'; $ErrorActionPreference='Stop'; try { %s } catch { $_ | Out-String; exit 1 }; exit 0" % script
    enc = base64.b64encode(wrapped.encode("utf-16-le")).decode()
    r = subprocess.run(SSH + [REMOTE, "powershell -NoProfile -NonInteractive -EncodedCommand " + enc], capture_output=True, text=True)
    if r.returncode != 0:
        fail("on the second PC: %s" % (r.stderr or r.stdout).strip()[-500:])
    return r.stdout.replace("\r", "")


def window_twentieths(size):
    """The game's window setting: twentieths of the monitor (LSettings WINDOW_WIDTH and WIDOW_HEIGHT, 0 to 20), not
    pixels. The game raises a window under 1280x768 to that, and scales one over 2500x1080 pixels down."""
    import ctypes
    user32 = ctypes.windll.user32
    user32.SetProcessDPIAware()
    mw, mh = user32.GetSystemMetrics(0), user32.GetSystemMetrics(1)
    return (max(1, min(20, round(size[0] * 20 / mw))), max(1, min(20, round(size[1] * 20 / mh))))


def data_folder(appdata, size):
    """A data folder like the user's: profile, cache, both mods on, a window of `size`."""
    shutil.rmtree(appdata, ignore_errors=True)
    if appdata.exists():
        fail("%s is still there: a game, or its error dialog, still holds files in it" % appdata)
    data = appdata / "songsofsyx"
    (data / "settings").mkdir(parents=True)
    (data / "saves" / "saves").mkdir(parents=True)
    shutil.copytree(REAL / "saves" / "profile", data / "saves" / "profile")
    # each instance makes its own player key: two PCs with the same key can't be in one lobby (the profile holds only
    # an older version's lobby settings; the new sosgsgmp\lobby.properties isn't copied, SOS-155)
    (data / "saves" / "profile" / "SOSGSGMP-lobby.properties").unlink(missing_ok=True)
    if (REAL / "cache").is_dir():
        shutil.copytree(REAL / "cache", data / "cache")
    for m in MODS:
        src = MOD_DIRS.get(m, REAL / "mods" / m)
        if not src.is_dir():
            fail("mod %s isn't in %s (gradlew installMod, or gradlew assemble for --mods-from)" % (m, src))
        shutil.copytree(src, data / "mods" / m)
    # a PC whose game never ran its launcher has none: SOSGSGMP_LAUNCHER_SETTINGS names one to start from instead
    settings = os.environ.get("SOSGSGMP_LAUNCHER_SETTINGS") or str(REAL / "settings" / "LauncherSettings.txt")
    s = pathlib.Path(settings).read_bytes().decode("utf-8")
    tw, th = window_twentieths(size)
    for key, value in (("SCREEN_MODE", "2"), ("WINDOW_WIDTH", str(tw)), ("WIDOW_HEIGHT", str(th)),
                       ("WIN_AUTO_ICONIFY", "0")):
        s, n = re.subn(r"(?m)^" + key + r": [^,\r\n]*,", key + ": " + value + ",", s)
        if n != 1:
            fail("LauncherSettings.txt has no single %s line" % key)
    s, n = re.subn(r"MODS: \[[^\]]*\]", "MODS: [\r\n" + "".join('\t"%s",\r\n' % m for m in MODS) + "]", s)
    if n != 1:
        fail("LauncherSettings.txt has no MODS list")
    (data / "settings" / "LauncherSettings.txt").write_bytes(s.encode("utf-8"))
    return data


def add_mod(data, mod):
    """One more mod in a data folder, enabled after ours (SOS-159)."""
    if not (mod / "_Info.txt").is_file():
        fail("%s has no _Info.txt: not a mod folder" % mod)
    shutil.copytree(mod, data / "mods" / mod.name)
    p = data / "settings" / "LauncherSettings.txt"
    s, n = re.subn(r"(MODS: \[[^\]]*)\]", lambda m: m.group(1) + '\t"%s",\r\n]' % mod.name, p.read_bytes().decode("utf-8"))
    if n != 1:
        fail("LauncherSettings.txt has no MODS list")
    p.write_bytes(s.encode("utf-8"))


def send_remote(appdata):
    """The prepared data folder to the second PC, keeping its cache there if it has one."""
    rdir = "%s\\inst\\%d" % (REMOTE_ROOT, REMOTE_K)
    cached = remote_ps("$d = '%s\\songsofsyx'; New-Item -ItemType Directory -Force $d | Out-Null;"
                       " Get-ChildItem $d -Exclude cache | Remove-Item -Recurse -Force; Test-Path $d\\cache\\*" % rdir).strip() == "True"
    tar = [r"C:\Windows\System32\tar.exe", "-cf", "-", "-C", str(appdata)] + (["--exclude", "songsofsyx/cache"] if cached else []) + ["songsofsyx"]
    pack = subprocess.Popen(tar, stdout=subprocess.PIPE)
    unpack = subprocess.run(SSH + [REMOTE, 'tar -xf - -C "%s"' % rdir], stdin=pack.stdout, capture_output=True, text=True)
    pack.stdout.close()
    if pack.wait() != 0 or unpack.returncode != 0:
        fail("sending the data folder: %s" % unpack.stderr.strip())
    return rdir


def refresh_mods(data, rdir):
    """A resume keeps both data folders, but plays the mods as installed now, on both PCs."""
    for m in MODS:
        shutil.rmtree(data / "mods" / m, ignore_errors=True)
        shutil.copytree(MOD_DIRS.get(m, REAL / "mods" / m), data / "mods" / m)
    remote_ps("Remove-Item -Recurse -Force -ErrorAction SilentlyContinue %s"
              % ", ".join("'%s\\songsofsyx\\mods\\%s'" % (rdir, m) for m in MODS))
    tar = [r"C:\Windows\System32\tar.exe", "-cf", "-", "-C", str(data.parent)] + ["songsofsyx/mods/" + m for m in MODS]
    pack = subprocess.Popen(tar, stdout=subprocess.PIPE)
    unpack = subprocess.run(SSH + [REMOTE, 'tar -xf - -C "%s"' % rdir], stdin=pack.stdout, capture_output=True, text=True)
    pack.stdout.close()
    if pack.wait() != 0 or unpack.returncode != 0:
        fail("sending the mods: %s" % unpack.stderr.strip())


# SOSGSGMP_STEAM_NET for both games: "p2p" with --steam-p2p (the old P2P packets), else empty (Steam's messages, SOS-105)
STEAM_NET = [""]
# SOSGSGMP_NETEM per game, from --netem (SOS-175): "host", "join" (the joiner, here or remote) and "local"
NETEM = {"host": "", "join": "", "local": ""}
# --netem presets; "on" is the conditions with nothing added, for outages and cuts alone (netoutage, netcut). Outages
# are the autopilot's netoutage command, at most 60 s (owner, 2026-11-08).
NETEM_PRESETS = {
    "on": "delay=0",
    "150ms": "delay=150,jitter=10",
    "300ms": "delay=300,jitter=80",
    "loss2": "delay=60,jitter=10,loss=2",
    "loss10": "delay=60,jitter=20,loss=10",
    "steambad": "steamlag=150,steamloss=5,steamreorder=2",
}


def start_remote(rdir, autopilot):
    """The game on the second PC, in its logged-on session (a game started over ssh would have no screen)."""
    script = ("@echo off\r\nset APPDATA=%s\r\nset SOSGSGMP_AUTOPILOT=%s\r\nset SteamAppId=%s\r\nset SOSGSGMP_STEAM_NET=%s\r\n"
              "set SOSGSGMP_NETEM=%s\r\ncd /d %s\\game\r\njre\\bin\\java.exe -cp SongsOfSyx.jar init.Main\r\n"
              % (rdir, autopilot, STEAM_APP_ID, STEAM_NET[0], NETEM["join"], REMOTE_ROOT))
    path = rdir + "\\start.cmd"
    remote_ps("[IO.File]::WriteAllText('%s', '%s')" % (path, script.replace("'", "''")))
    remote_ps("Register-ScheduledTask -TaskName 'SOSGSGMP-twopc' -Action (New-ScheduledTaskAction -Execute '%s')"
              " -Principal (New-ScheduledTaskPrincipal -UserId $env:USERNAME -LogonType Interactive) -Force | Out-Null;"
              " Start-ScheduledTask -TaskName 'SOSGSGMP-twopc'" % path)


def start_here(data, autopilot, netem=""):
    """A joiner's game on this PC, in its own data folder."""
    env = dict(os.environ, APPDATA=str(data.parent), SteamAppId=STEAM_APP_ID, SOSGSGMP_AUTOPILOT=autopilot,
               SOSGSGMP_STEAM_NET=STEAM_NET[0], SOSGSGMP_NETEM=netem)
    subprocess.Popen([str(GAME / "jre" / "bin" / "java.exe"), "-cp", str(GAME / "SongsOfSyx.jar"), "init.Main"], cwd=str(GAME),
                     env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


def remote_text(path):
    # read sharing writes, so the game's appends never find the file locked (laptop T7 crashed on that)
    out = remote_ps("if (Test-Path '%s') { $s = [IO.File]::Open('%s', 'Open', 'Read', 'ReadWrite');"
                    " try { (New-Object IO.StreamReader($s)).ReadToEnd() } finally { $s.Close() } }" % (path, path))
    # a line the game is still appending has no end yet: leave it for the next read
    return out[:out.rfind("\n") + 1]


def relaunched(launcher):
    """The game's own process: init.Main starts the game in a new Java process with its memory settings and exits."""
    for _ in range(60):
        out = subprocess.run(["powershell", "-NoProfile", "-Command",
                              "(Get-CimInstance Win32_Process -Filter \"ParentProcessId=%d AND Name='java.exe'\").ProcessId" % launcher.pid],
                             capture_output=True, text=True).stdout.split()
        if out:
            return int(out[0])
        if launcher.poll() is not None and launcher.returncode != 0:
            fail("the host's launcher failed (exit %d)" % launcher.returncode)
        time.sleep(1)
    fail("the host's game didn't start")


def game_running_here():
    """A game of this runner's (in its data folders) or the player's own (the real data folder's mods, or none) runs
    here. Other tools' games, each in data folders of its own (SOSDET's rig, another worktree's runner), don't count."""
    out = subprocess.run(["powershell", "-NoProfile", "-Command",
                          "(Get-CimInstance Win32_Process -Filter \"Name='java.exe'\" | Where-Object { $_.ExecutablePath -like '%s\\*' }).CommandLine"
                          % str(GAME).replace("/", "\\")], capture_output=True, text=True).stdout.splitlines()
    for cmd in (c.lower() for c in out if c.strip()):
        if "util.error.errormessage" in cmd:
            continue
        if str(INST).lower() in cmd or str(REAL).lower() in cmd or "\\mods\\" not in cmd:
            return True
    return False


def stop_own_games():
    """At the runner's end: every game of this runner's data folders still running, and an error window one of them
    opened, is stopped, so nothing is left on the screen. Other tools' and the player's games are never touched."""
    subprocess.run(["powershell", "-NoProfile", "-Command",
                    "Get-CimInstance Win32_Process -Filter \"Name='java.exe' OR Name='javaw.exe'\" | Where-Object { $_.CommandLine -like '*%s*' }"
                    " | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }"
                    % str(INST).replace("/", "\\")], capture_output=True, text=True)


def running(pid):
    out = subprocess.run(["tasklist", "/FI", "PID eq %d" % pid, "/NH"], capture_output=True, text=True, errors="replace").stdout
    return str(pid) in out


def session_logs(home):
    """This PC's playtest logs in a data folder's sosgsgmp folder `home`: the lobby-only ones in logs, and each
    session's in its campaign's folder (logs/<campaign id>, layout 2); not the joining PCs' logs a host keeps a level
    deeper. Sorted by name, so by time."""
    logs = home / "logs"
    return sorted(list(logs.glob("*.log")) + list(logs.glob("*/*.log")), key=lambda p: p.name)


def events(text):
    out = []
    for line in text.splitlines():
        line = line.strip()
        if line:
            out.append(json.loads(line))
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--steps", type=int, default=3600, help="play this many steps after Go, then both games quit")
    ap.add_argument("--seed", type=int, default=12345)
    ap.add_argument("--speed", type=float, default=0, help="the host sets this game speed after Go (0: the start's 1x)")
    ap.add_argument("--port", type=int, default=47510)
    ap.add_argument("--corrupt", type=int, default=-1, help="the joiner breaks its world at this step (a test desync)")
    ap.add_argument("--on-desync", choices=("resync", "exit"), default="resync", help="the host's choice at a desync")
    ap.add_argument("--net", choices=("ip", "steam"), default="ip",
                    help="steam: a Steam lobby; both PCs need Steam running, logged on to two accounts that are friends")
    ap.add_argument("--save", type=int, default=-1, help="the host saves the campaign at this step; both PCs must save it")
    ap.add_argument("--resume", action="store_true",
                    help="keep both data folders and host their newest campaign save instead of a new game")
    ap.add_argument("--battles", choices=("ask", "auto"), default="ask",
                    help="auto: both PCs fight every battle prompt, press Start, fight on and accept the result (SOS-83);"
                         " an outside player's actions go to command.txt beside each PC's autopilot events")
    ap.add_argument("--tag", default="twopc")
    ap.add_argument("--living", action="store_true", help="the host's lobby builds a living world (SOS-187)")
    ap.add_argument("--coop", action="store_true",
                    help="the host's lobby is co-op (spec 5 Co-op): only the host picks and lands, every PC loads the"
                         " host's landing as a resync at step 0, and every player plays that one city; during play each"
                         " PC does a few city and world actions (recruit, a new army) through command.txt. With --resume:"
                         " the newest campaign save is co-op, and resumes as co-op from the host's save")
    ap.add_argument("--ux-check", action="store_true",
                    help="with --coop: the joiner's window minimises for 60 s from host step 1800 and comes back (the"
                         " host's pace must hold), then the host pauses, sets the immigration auto admit limit, and"
                         " unpauses: the input shows the new value at once and both PCs have it after the pause")
    ap.add_argument("--from-save", default="", metavar="SAVE",
                    help="with --coop: the host's lobby is co-op from this game save (a copy goes into the host's data"
                         " folder's saves; the file itself is only read): every PC loads it, nobody lands (spec 5 Co-op)")
    ap.add_argument("--titles", choices=["NONE", "HOST", "UNIQUE"], default="NONE",
                    help="the host's lobby's titles setting (spec 5 Titles); every PC reports each human's titles at the load")
    ap.add_argument("--mods-from", default="", metavar="SOSDET_DIR",
                    help="both mods from their builds: SOSDET_DIR\build\mod\SOSDET and this repository's build\mod\SOSGSGMP"
                         " (gradlew assemble in each), not the installed ones")
    ap.add_argument("--here", action="store_true",
                    help="no second PC: the joiner runs on this PC too (data folder inst\\2, over loopback)")
    ap.add_argument("--local-joiner", action="store_true",
                    help="a second joiner on this PC (data folder inst\\3, over loopback): three PCs (SOS-65)")
    ap.add_argument("--no-joiner", action="store_true", help="with --resume: the second PC's joiner isn't started")
    ap.add_argument("--players", type=int, default=0, help="the host starts with this many players (default: every PC started)")
    ap.add_argument("--start-after", type=int, default=0, help="the host keeps the lobby open this many seconds first")
    ap.add_argument("--crash", default="", help="'remote:STEP' or 'local:STEP': that joiner's game stops dead at STEP (SOS-65)")
    ap.add_argument("--on-gone", choices=("continue", "freeze", "return"), default="continue",
                    help="the host's choice when a player left: continue without them, freeze them (SOS-194), or return"
                         " to the last save")
    ap.add_argument("--rejoin", type=int, default=-1, metavar="SECONDS",
                    help="with --freeze local:STEP: this many seconds after the local game left frozen, it starts again"
                         " and asks to come back; the host accepts and every game restarts with it (SOS-195). With"
                         " --resume --local-joiner --players 2 after such a freeze, or with --on-missing freeze: the local"
                         " game asks this many seconds after the resumed game's Go. With --crash and --on-gone continue:"
                         " this many seconds after the host removed the game that crashed, that game starts again and joins"
                         " as a new player; the host accepts, it settles, and every game restarts with it")
    ap.add_argument("--on-missing", choices=("remove", "freeze"), default="remove",
                    help="with --resume or --campaign: the host's answer when it starts without a campaign's player:"
                         " remove them, or freeze them")
    ap.add_argument("--freeze", default="",
                    help="'remote:STEP' or 'local:STEP': that joiner chooses Leave and freeze in the escape menu at STEP;"
                         " every PC saves the campaign, it leaves, the host freezes it and the others play on (SOS-194)")
    ap.add_argument("--manual-deals", action="store_true",
                    help="players answer deals themselves: the host doesn't accept each on its own")
    ap.add_argument("--deal", type=int, default=-1,
                    help="the joiner proposes trade and 100 denari to the host at this step, and the host accepts (SOS-72)")
    ap.add_argument("--deal-cancel", type=int, default=-1,
                    help="with --deal: from this step the joiner cancels every treaty with the host at once (SOS-76)")
    ap.add_argument("--war", type=int, default=-1,
                    help="the joiner's step to declare war on the host (SOS-74); the Diplomacy tab doesn't offer it yet")
    ap.add_argument("--tariff", type=int, default=-1,
                    help="the joiner's step to set a 50%% tariff on the host (SOS-77); needs --deal first")
    ap.add_argument("--quit", type=int, default=-1,
                    help="the joiner chooses Exit in the escape menu at this step: both PCs save the campaign, then end (SOS-79)")
    ap.add_argument("--rename", type=int, default=-1,
                    help="the joiner renames its faction and ruler and changes its banner at this step; every PC must see it (SOS-78)")
    ap.add_argument("--expect-renamed", action="store_true",
                    help="every PC must end seeing the joiner's renamed faction and banner (with --resume after a --rename run)")
    ap.add_argument("--host-capital", default="", help="X:Y: the host places its capital at that world tile (SOS-75)")
    ap.add_argument("--join-capital", default="", help="X:Y: the joiner places its capital at that world tile (SOS-75)")
    ap.add_argument("--view", default="", help="STEP:CLOSE: the joiner asks to view the host's city at STEP and closes the"
                    " view at CLOSE (-1: never); both PCs must end the view at one step, with no view desync (SOS-82)")
    ap.add_argument("--host-view", default="", help="STEP:CLOSE: the host asks to view the joiner's city (option A: every"
                    " PC holds while the host's view opens) (SOS-82)")
    ap.add_argument("--view-answer", choices=("allow", "refuse", "none"), default="allow",
                    help="how the owner answers a view request; none: no answer, refused after 30 s (SOS-82)")
    ap.add_argument("--steam-p2p", action="store_true",
                    help="with --net steam: both games use the old P2P packets (SOSGSGMP_STEAM_NET=p2p, SOS-105)")
    ap.add_argument("--gui-preview", type=int, default=-1,
                    help="both PCs hold each setup screen for a screenshot, the joiner settling near the host (SOS-120); the host opens each siege window in turn from this step, 6 s each (SOS-92), then the faction list, a player's Goods tab and the Export depot (SOS-134 to SOS-136), then both depots with the other player's row over the buyer's price (SOS-148), then that row's hover in each depot (SOS-153), then the player's Goods tab with the Buy and then the Sell figure's hover for those goods (SOS-230); on every PC, the host's desync window (--corrupt), Exit's question (--quit) and the window a session ends with stay 3 s each, with a shot")
    ap.add_argument("--window", default="", metavar="WxH",
                    help="every game on this PC gets a window of this size (a new game's data folders), for screenshots at"
                         " one size; default: the host 1920x1080 with --gui-preview, else 1280x720, the others 1024x640")
    ap.add_argument("--joiner-mod", default="",
                    help="a mod folder the joiner also enables, after ours (SOS-159): with --expect-refused, the lobby refuses it")
    ap.add_argument("--extra-mod", default="",
                    help="a mod folder every PC also enables, after ours (SOS-159): allowed, with the unsupported mods' warning")
    ap.add_argument("--expect-refused", default="",
                    help="the joiner must be refused with a reason containing this text; then the host is stopped (SOS-159)")
    ap.add_argument("--same-files", action="store_true",
                    help="every PC sends the same empty game files (samefiles=1), so --joiner-mod gets past the lobby and"
                         " both PCs must end the session on the city reports' other sizes, with no crash file (SOS-159)")
    ap.add_argument("--netem", action="append", default=[], metavar="WHO=SPEC",
                    help="test network conditions for one game (SOS-175): WHO is host, join or local; SPEC a preset (%s)"
                         " or SOSGSGMP_NETEM's key=value pairs joined by ';' (delay, jitter, loss, seed, steamlag, steamloss,"
                         " steamreorder). Repeatable" % ", ".join(NETEM_PRESETS))
    ap.add_argument("--hot-join", type=int, default=-1, metavar="SECONDS",
                    help="a third game on this PC asks to join the running game this many seconds after the host's Go;"
                         " the host accepts, it settles, and every game restarts with it (SOS-190). With --freeze local:STEP"
                         " and --rejoin: this many seconds after the local game left frozen, and the local game comes back"
                         " --rejoin seconds after the late game's Go (SOS-204)")
    ap.add_argument("--campaign", default="", metavar="ID:NUMBER",
                    help="with --here: the host, the joiner and (3 players) the local game resume a copy of this real"
                         " campaign's save NUMBER, each as its player (its record and save from this PC's data folder or"
                         " the host's reports of the joining players' files)")
    ap.add_argument("--copies", type=int, default=0, metavar="N",
                    help="with --campaign: the host's data folder also gets N copies of its record, each newer and numbered"
                         " above it, so its save is the oldest of N+1; the host opens Load Saved Lobby, scrolls the list to"
                         " its end, picks the oldest and hosts it, with a shot of the list before and after (SOS-228)")
    ap.add_argument("--late-capital", default="", metavar="X:Y",
                    help="with --hot-join: the late game picks this world tile when the carving rule takes it (SOS-216)")
    ap.add_argument("--coop-rejoin", type=int, default=-1, metavar="STEP",
                    help="with --coop and --quit or --crash remote:STEP: once the joiner's game has left or died, and the"
                         " host's game, playing on alone, is at this step, the joiner starts again and joins the running"
                         " game (spec 5 Co-op); the host accepts, every PC loads the host's game at one step, and both play"
                         " on with equal hashes. With --hot-join too, the late game joins the running co-op game as a new"
                         " player")
    ap.add_argument("--join-answer", choices=("accept", "refuse"), default="accept",
                    help="with --hot-join: the host's answer to the late game")
    ap.add_argument("--timeout", type=int, default=1800, help="seconds before the runner gives up")
    args = ap.parse_args()
    atexit.register(stop_own_games)  # pass or fail, none of this run's games or their error windows stay up
    if args.mods_from:
        MOD_DIRS["SOSDET"] = pathlib.Path(args.mods_from) / "build" / "mod" / "SOSDET"
        MOD_DIRS["SOSGSGMP"] = ROOT / "build" / "mod" / "SOSGSGMP"
    if (args.joiner_mod or args.extra_mod or args.expect_refused or args.same_files) and (not args.here or args.resume):
        fail("--joiner-mod, --extra-mod, --expect-refused and --same-files are for a new game with --here")
    width, _, height = args.window.partition("x")
    if args.window and not (width.isdigit() and height.isdigit()):
        fail("--window is WxH, such as 1280x720: '%s'" % args.window)
    window = (int(width), int(height)) if args.window else None
    STEAM_NET[0] = "p2p" if args.steam_p2p else ""
    for item in args.netem:
        who, _, spec = item.partition("=")
        if who not in NETEM or not spec:
            fail("--netem is WHO=SPEC with WHO host, join or local: '%s'" % item)
        NETEM[who] = NETEM_PRESETS.get(spec, spec.replace(";", ","))
    if not args.here and (not REMOTE or not HOST_ADDRESS):
        fail("set SOSGSGMP_REMOTE and SOSGSGMP_HOST_ADDRESS")
    freeze_who, _, freeze_at = args.freeze.partition(":")
    if args.freeze and (freeze_who not in ("remote", "local") or not freeze_at.isdigit()
                        or freeze_who == "local" and not args.local_joiner or freeze_who == "remote" and args.no_joiner):
        fail("--freeze needs 'remote:STEP' (with a joiner) or 'local:STEP' (with --local-joiner)")
    crash_who, _, crash_at = args.crash.partition(":")
    if args.crash and (crash_who not in ("remote", "local") or not crash_at.isdigit()
                       or crash_who == "local" and not args.local_joiner or crash_who == "remote" and args.no_joiner):
        fail("--crash is remote:STEP or local:STEP, for a joiner that is started")
    if args.rejoin >= 0 and freeze_who != "local" and not (args.resume and args.local_joiner) and not args.crash:
        fail("--rejoin needs --freeze local:STEP, --resume --local-joiner after such a run, or --crash: the game comes back")
    if args.rejoin >= 0 and args.crash and (args.on_gone != "continue" or args.resume or args.freeze):
        fail("--rejoin with --crash is for --on-gone continue, without --resume or --freeze")
    if args.on_missing == "freeze" and not (args.resume or args.campaign):
        fail("--on-missing freeze is for --resume or --campaign: a new game has nobody missing")
    if args.no_joiner and not args.resume:
        fail("--no-joiner is for --resume")
    if args.coop and (args.living or args.campaign or args.local_joiner):
        fail("--coop is for a two-player game: not with --living, --campaign or --local-joiner")
    if args.coop_rejoin >= 0 and (not args.coop or args.resume or not (args.quit >= 0 or crash_who == "remote")):
        fail("--coop-rejoin is for --coop with --quit STEP or --crash remote:STEP, without --resume")
    if args.from_save and (not args.coop or args.resume or not pathlib.Path(args.from_save).is_file()):
        fail("--from-save is a game save file, with --coop and without --resume")
    if args.hot_join >= 0 and args.resume:
        fail("--hot-join is for a new game or --campaign, not --resume")
    seeds = campaign_files(args.campaign) if args.campaign else []
    if args.campaign:
        if not args.here or args.resume:
            fail("--campaign is for --here, without --resume")
        if len(seeds) not in (2, 3):
            fail("--campaign: %d players; this runner plays 2 or 3" % len(seeds))
        args.local_joiner = len(seeds) == 3
    if args.copies and not args.campaign:
        fail("--copies is for --campaign")
    # the late game (--hot-join) is a player of its own, in data folder 4
    who_all = (["host"] + ([] if args.no_joiner else ["join"]) + (["local"] if args.local_joiner else [])
               + (["late"] if args.hot_join >= 0 else []))
    players = args.players or len(who_all) - (1 if args.hot_join >= 0 else 0)
    run = RUNS / args.tag
    shutil.rmtree(run, ignore_errors=True)
    run.mkdir(parents=True)

    if game_running_here() or not args.here and "java" in remote_ps("Get-CimInstance Win32_Process -Filter \"Name='java.exe'\" | Where-Object { $_.ExecutablePath -like '%s\game\*' -and $_.CommandLine -notlike '*util.error.ErrorMessage*' } | Select-Object -ExpandProperty Name" % REMOTE_ROOT):
        fail("a game still runs on this PC or the second one; close it first")
    if args.resume:
        # the campaign saves, records and player keys of the last run stay; only its events go
        local = INST / "1" / "songsofsyx"
        local3 = INST / "3" / "songsofsyx"
        rdir = "%s\\inst\\%d" % (REMOTE_ROOT, REMOTE_K)
        if not any((local / c).is_dir() for c in CAMPAIGNS):
            fail("no campaign records in %s: run with --save first" % local)
        (local / EVENTS).unlink(missing_ok=True)
        (local3 / EVENTS).unlink(missing_ok=True)
        for m in MODS:  # the host plays the mods as installed now too, or the joiners' builds differ from its (SOS-148)
            shutil.rmtree(local / "mods" / m, ignore_errors=True)
            shutil.copytree(MOD_DIRS.get(m, REAL / "mods" / m), local / "mods" / m)
        if args.local_joiner:
            for m in MODS:
                shutil.rmtree(local3 / "mods" / m, ignore_errors=True)
                shutil.copytree(MOD_DIRS.get(m, REAL / "mods" / m), local3 / "mods" / m)
        local2 = INST / str(REMOTE_K) / "songsofsyx"
        if args.here:
            (local2 / EVENTS).unlink(missing_ok=True)
            for m in MODS:
                shutil.rmtree(local2 / "mods" / m, ignore_errors=True)
                shutil.copytree(MOD_DIRS.get(m, REAL / "mods" / m), local2 / "mods" / m)
        else:
            remote_ps("Remove-Item -Force -ErrorAction SilentlyContinue '%s\\songsofsyx\\%s'" % (rdir, str(EVENTS)))
            refresh_mods(local, rdir)
        log("resuming in the last run's data folders")
    else:
        local = data_folder(INST / "1", window or ((1920, 1080) if args.gui_preview >= 0 else (1280, 720)))  # screenshots at full size
        local3 = data_folder(INST / "3", window or (1024, 640)) if args.local_joiner else INST / "3" / "songsofsyx"
        remote_data = data_folder(INST / str(REMOTE_K), (window or (1024, 640)) if args.here else (1600, 900))
        local2 = remote_data
        for data, seed in zip((local, local2, local3), seeds):
            seed_campaign(data, seed)
        if args.copies:
            copy_records(local, seeds[0], args.copies)
            log("the host's data folder: %d more records of the campaign save, each newer" % args.copies)
        if seeds:
            log("campaign %s: each game resumes it as its player" % args.campaign)
        if args.joiner_mod:
            add_mod(local2, pathlib.Path(args.joiner_mod))
        if args.extra_mod:
            add_mod(local, pathlib.Path(args.extra_mod))
            add_mod(local2, pathlib.Path(args.extra_mod))
        if args.from_save:
            # a copy: the save itself is never moved or changed
            shutil.copy2(args.from_save, local / "saves" / "saves" / pathlib.Path(args.from_save).name)
            log("co-op from the save %s, copied into the host's data folder" % pathlib.Path(args.from_save).name)
        log("data folders ready; sending the joiner's to the second PC")
        rdir = None if args.here else send_remote(remote_data.parent)
    local4 = data_folder(INST / "4", window or (1024, 640)) if args.hot_join >= 0 else INST / "4" / "songsofsyx"
    for v in (args.view, args.host_view):
        if v and (len(v.split(":")) != 2 or not v.split(":")[0].isdigit()):
            fail("--view and --host-view are STEP:CLOSE")
    common = "port=%d,steps=%d,net=%s,viewanswer=%s,battles=%s" % (args.port, args.steps, args.net, args.view_answer, args.battles)
    local_preview = ",guipreview=%d" % args.gui_preview if args.gui_preview >= 0 else ""  # the local game's shots too (SOS-196)
    if args.manual_deals:
        common += ",manualdeals=1"
    if args.same_files:
        common += ",samefiles=1"
    if args.join_answer != "accept":
        common += ",joinanswer=" + args.join_answer
    host_view = ",view=" + args.host_view if args.host_view else ""
    join_view = ",view=" + args.view if args.view else ""
    host_capital = ",capital=" + args.host_capital if args.host_capital else ""
    host_capital += ",living=1" if args.living else ""
    host_capital += ",coop=1" if args.coop else ""
    host_capital += ",fromsave=" + pathlib.Path(args.from_save).name if args.from_save else ""
    host_capital += ",titles=" + args.titles if args.titles != "NONE" else ""
    host_capital += ",guipreview=%d" % args.gui_preview if args.gui_preview >= 0 else ""
    join_capital = ",capital=" + args.join_capital if args.join_capital else ""
    join_capital += ",guipreview=%d" % args.gui_preview if args.gui_preview >= 0 else ""  # the setup's shots, SOS-120
    # Steam finds the App ID here when the game isn't started by Steam
    host_env = dict(os.environ, APPDATA=str(local.parent), SteamAppId=STEAM_APP_ID, SOSGSGMP_STEAM_NET=STEAM_NET[0],
                    SOSGSGMP_NETEM=NETEM["host"],
                    SOSGSGMP_AUTOPILOT="role=host,name=Host,players=%d,seed=%d,speed=%g,ondesync=%s,save=%d,resume=%s,ongone=%s,startafter=%d,%s"
                    % (players, args.seed, args.speed, args.on_desync, args.save, "oldest" if args.copies else 1 if args.resume or seeds else 0, args.on_gone, args.start_after,
                       common + host_capital + host_view
                       + (",onmissing=freeze" if args.on_missing == "freeze" else "")))
    java = GAME / "jre" / "bin" / "java.exe"
    host = subprocess.Popen([str(java), "-cp", str(GAME / "SongsOfSyx.jar"), "init.Main"], cwd=str(GAME), env=host_env,
                            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    game_pid = relaunched(host)
    log("host started here (pid %d)" % game_pid)
    joiner = "role=join,name=Joiner,address=%s,corrupt=%d,crash=%s,deal=%d,dealcancel=%d,war=%d,tariff=%d,quit=%d,rename=%d,freeze=%s,%s" % (
        "127.0.0.1" if args.here else HOST_ADDRESS, args.corrupt, crash_at if crash_who == "remote" else "-1", args.deal,
        args.deal_cancel, args.war, args.tariff, args.quit, args.rename, freeze_at if freeze_who == "remote" else "-1",
        common + join_capital + join_view)
    if not args.no_joiner and args.here:
        time.sleep(15)  # the host's lobby is open before the joiner here starts looking for it
        start_here(local2, joiner, NETEM["join"])
        log("joiner started on this PC (--here)")
    elif not args.no_joiner:
        start_remote(rdir, joiner)
        log("joiner started on the second PC")
    late = "role=join,name=Late,address=127.0.0.1,crash=-1,%s%s%s" % (
        common, ",guipreview=%d" % args.gui_preview if args.gui_preview >= 0 else "",
        ",capital=" + args.late_capital if args.late_capital else "")
    late_started = False
    if args.local_joiner and not (args.resume and args.rejoin >= 0):  # a frozen local game comes back later instead
        time.sleep(20)  # the host's lobby is open before the second game here starts looking for it
        start_here(local3, "role=join,name=Local,address=127.0.0.1,crash=%s,freeze=%s,%s%s"
                   % (crash_at if crash_who == "local" else "-1", freeze_at if freeze_who == "local" else "-1", common,
                      local_preview),
                   NETEM["local"])
        log("the second joiner started on this PC")

    # SOS-204: the local game leaves frozen, the late game joins after that, then the local game comes back
    chain = args.freeze and args.hot_join >= 0 and args.rejoin >= 0
    seen = {w: 0 for w in who_all}
    chose_lost = False
    coop_sent = set()
    ux_state = {}
    rejoin_started = False
    coop_rejoined = False
    done = {}
    deadline = time.time() + args.timeout
    while time.time() < deadline:
        texts = {"host": (local / EVENTS).read_text(encoding="utf-8") if (local / EVENTS).exists() else ""}
        if "join" in who_all:
            texts["join"] = (((local2 / EVENTS).read_text(encoding="utf-8") if (local2 / EVENTS).exists() else "")
                             if args.here else remote_text(rdir + "\\songsofsyx\\" + str(EVENTS)))
        if "local" in who_all:
            texts["local"] = (local3 / EVENTS).read_text(encoding="utf-8") if (local3 / EVENTS).exists() else ""
        if "late" in who_all:
            texts["late"] = (local4 / EVENTS).read_text(encoding="utf-8") if (local4 / EVENTS).exists() else ""
        for who, text in texts.items():
            evs = events(text)
            for e in evs[seen[who]:]:
                log("%s %s" % (who, json.dumps(e)))
                if e["event"] in ("done", "closed", "desyncexit", "quitexit", "crash", "mismatch", "frozeexit") or (
                        args.coop and e["event"] == "quit"):
                    if not (who == "local" and rejoin_started and e["event"] == "frozeexit"):
                        done[who] = e
            seen[who] = len(evs)
            (run / ("%s-events.jsonl" % who)).write_text(text, encoding="utf-8")
        if args.rejoin >= 0 and args.crash and not rejoin_started:
            # the game that crashed joins again once the host removed it: the same data folder, so the same player key
            removed = [e for e in events(texts["host"]) if e["event"] == "retired"]
            if removed and time.time() * 1000 - removed[0]["t"] >= args.rejoin * 1000:
                gone_who = "join" if crash_who == "remote" else "local"
                if gone_who == "local":
                    start_here(local3, "role=join,name=Local,address=127.0.0.1,crash=-1,%s%s" % (common, local_preview),
                               NETEM["local"])
                elif args.here:
                    start_here(local2, joiner.replace(",crash=%s," % crash_at, ",crash=-1,", 1), NETEM["join"])
                else:
                    start_remote(rdir, joiner.replace(",crash=%s," % crash_at, ",crash=-1,", 1))
                rejoin_started = True
                done.pop(gone_who, None)  # its crash was not its end
                log("the %s game started again: it joins the running game as a new player" % gone_who)
        elif args.rejoin >= 0 and not rejoin_started:
            left = ([e for e in events(texts["host"]) if e["event"] == "go"] if args.resume
                    else [e for e in events(texts["late"]) if e["event"] == "go"] if chain  # once the newcomer plays
                    else [e for e in events(texts["local"]) if e["event"] == "frozeexit"])
            if left and time.time() * 1000 - left[0]["t"] >= args.rejoin * 1000:
                # the game clears its screenshots when it starts: keep those of the game that left (SOS-196)
                if (local3 / "screenshots").is_dir():
                    shutil.copytree(local3 / "screenshots", run / "local-shots-before-rejoin", dirs_exist_ok=True)
                start_here(local3, "role=join,name=Local,address=127.0.0.1,crash=-1,%s%s" % (common, local_preview),
                           NETEM["local"])
                rejoin_started = True
                done.pop("local", None)  # its frozeexit was not its end
                log("the local game started again: it asks to come back (SOS-195)")
        if args.crash and not chose_lost and any(e["event"] == "go" for e in events(texts["host"])):
            # a crash breaks the connection, so it shows as lost, which the host waits out: it chooses at once instead
            with open(local / EVENTS.parent / "command.txt", "a", encoding="utf-8") as f:
                f.write("chooselost" + chr(10))
            chose_lost = True
        if args.hot_join >= 0 and not late_started:
            gos = ([e for e in events(texts["local"]) if e["event"] == "frozeexit"] if chain  # after the freeze (SOS-204)
                   else [e for e in events(texts["host"]) if e["event"] == "go"])
            if gos and time.time() * 1000 - gos[0]["t"] >= args.hot_join * 1000:
                start_here(local4, late, NETEM["local"])
                late_started = True
                log("the late game started on this PC: it asks to join the running game (SOS-190)")
        if args.coop_rejoin >= 0 and not coop_rejoined:
            # the joiner's game left (its Quit) or died (--crash); once the host, playing on, is at the step, it comes back
            gone = [e for e in events(texts["join"]) if e["event"] in ("quit", "crash", "closed")]
            steps = [e["step"] for e in events(texts["host"]) if e["event"] == "hash"]
            if gone and steps and max(steps) >= args.coop_rejoin:
                if args.here:
                    start_here(local2, joiner.replace(",crash=%s," % crash_at, ",crash=-1,", 1)
                               .replace(",quit=%d," % args.quit, ",quit=-1,", 1), NETEM["join"])
                else:
                    start_remote(rdir, joiner.replace(",crash=%s," % crash_at, ",crash=-1,", 1)
                                 .replace(",quit=%d," % args.quit, ",quit=-1,", 1))
                coop_rejoined = True
                done.pop("join", None)  # its leaving was not its end
                log("the joiner's game started again at host step %d: it joins the running co-op game" % max(steps))
        if args.coop:
            coop_actions(texts, {"host": local, "join": local2, "late": local4}, coop_sent,
                         rejoin=args.coop_rejoin >= 0 or args.hot_join >= 0)
        if args.ux_check:
            ux_actions(texts, {"host": local, "join": local2}, ux_state)
        if len(done) == len(who_all) or args.expect_refused and "join" in done:
            break
        if "host" not in done and not running(game_pid):
            # its last event may have landed after this round's read: once more before failing
            last = events((local / EVENTS).read_text(encoding="utf-8")) if (local / EVENTS).exists() else []
            if not any(e["event"] in ("done", "closed", "desyncexit", "quitexit", "mismatch") for e in last):
                fail("the host's game ended without finishing; see %s" % (local / "logs"))
            continue
        time.sleep(5)
    else:
        fail("timed out after %d s" % args.timeout)

    evs = {w: events((run / ("%s-events.jsonl" % w)).read_text(encoding="utf-8")) for w in who_all}
    if args.expect_refused or args.same_files:
        sys.exit(0 if files_verdict(args, done, game_pid, (local, local2)) else 1)
    if args.coop_rejoin >= 0 or args.coop and args.hot_join >= 0:
        sys.exit(0 if coop_rejoin_verdict(args, evs, done) else 1)
    if args.crash and args.rejoin >= 0:
        sys.exit(0 if crash_rejoin_verdict(evs, done, "join" if crash_who == "remote" else "local") else 1)
    if args.crash:
        sys.exit(0 if gone_verdict(args, evs, done, local, crash_who, int(crash_at)) else 1)
    if args.rejoin >= 0:
        sys.exit(0 if rejoin_verdict(evs, done, args.resume, args.on_missing == "freeze") else 1)
    if args.freeze:
        sys.exit(0 if freeze_verdict(evs, done, local, freeze_who) else 1)
    if args.hot_join >= 0 and args.join_answer == "refuse":
        sys.exit(0 if refused_join_verdict(evs, done) else 1)
    if args.hot_join >= 0:
        sys.exit(0 if hot_join_verdict(evs, done) else 1)
    if args.no_joiner or args.local_joiner or (args.resume and players < len(who_all)):
        sys.exit(0 if resume_without_verdict(evs, done, who_all, args.no_joiner, args.on_missing == "freeze") else 1)
    after = -1
    desync_ok = True
    if args.corrupt >= 0:
        # a forced desync: both PCs hold at the same step naming the joiner (PC 1), then the host's choice on both
        holds = {w: [e for e in evs[w] if e["event"] == "desynchold"] for w in evs}
        desync_ok = all(holds.values()) and holds["host"][0]["holdStep"] == holds["join"][0]["holdStep"]             and holds["host"][0]["pc"] == 1
        if desync_ok:
            after = holds["host"][0]["holdStep"]  # the corrupted world is only repaired from the resync on
            log("desync held on both PCs at step %d (desync at %d, PC %d)" % (after, holds["host"][0]["desyncStep"],
                                                                            holds["host"][0]["pc"]))
        want = "resynced" if args.on_desync == "resync" else "desyncexit"
        desync_ok = desync_ok and all(any(e["event"] == want for e in evs[w]) for w in evs)
    hashes = {w: {e["step"]: e["hash"] for e in evs[w] if e["event"] == "hash" and e["step"] > after} for w in evs}
    common_steps = sorted(set(hashes["host"]) & set(hashes["join"]))
    differ = [s for s in common_steps if hashes["host"][s] != hashes["join"][s]]
    if args.corrupt >= 0 and args.on_desync == "exit":
        # Save and exit (SOS-68): both PCs load the host's resync at the hold step, save the campaign with the same
        # world, and end
        ok = desync_ok and len(done) == 2 and all(done[w]["event"] == "desyncexit" and done[w]["outcome"] == ""
                                                  and done[w]["resynced"] == after for w in done)
    elif args.quit >= 0:
        # SOS-79: the joiner's Exit made both PCs save the campaign, naming the joiner, and end; an empty outcome
        # says every PC saved the same world
        ok = len(done) == 2 and all(done[w]["event"] == "quitexit" and done[w]["outcome"] == ""
                                    and done[w]["quitter"] == done["join"].get("me") for w in done) and not differ and common_steps
    else:
        ok = desync_ok and all(done[w]["event"] == "done" and done[w].get("desync", -1) < 0 for w in done)             and not differ and common_steps
    if args.deal >= 0:
        # SOS-72: the joiner's deal reached the host, who accepted it; both PCs see the answer and the trade treaty
        answers = {w: [e for e in evs[w] if e["event"] == "dealanswered"] for w in evs}
        for w in evs:
            log("%s: deal answers %s" % (w, [(e["id"], e["outcome"], e["stance"]) for e in answers[w]]))
        ok = ok and all(a and a[0]["outcome"] == "ACCEPTED" and a[0]["stance"] == "TRADE" for a in answers.values())
    if args.rename >= 0 or args.expect_renamed:
        # SOS-78: every PC's last report of every player's name, ruler and banner is the same, and shows the joiner's change
        last = {w: [e for e in evs[w] if e["event"] == "identity"][-1:] for w in evs}
        for w in evs:
            log("%s: identities %s" % (w, last[w][0]["slots"] if last[w] else "none"))
        same = all(last.values()) and all(last[w][0]["slots"] == last["host"][0]["slots"] for w in evs)
        renamed = same and any(v.startswith("Joiner Renamed|Joiner Ruler|") for v in last["host"][0]["slots"].values())
        log("identities the same on every PC: %s; the joiner's change seen: %s" % (same, renamed))
        ok = ok and same and renamed
    if args.deal_cancel >= 0:
        # SOS-76: the joiner's cancel applied at once, with no answer; the world hashes say the host's world agrees
        cancelled = [e for w in evs for e in evs[w] if e["event"] == "dealcancelled"]
        log("cancel: %s" % [(e["stance"], e["step"]) for e in cancelled])
        ok = ok and len(cancelled) == 1 and cancelled[0]["stance"] == "NEUTRAL"
    if args.tariff >= 0:
        # SOS-77: the joiner's tariff on the host applied at once and every PC saw it; the world hashes say they agree
        seen = {w: [e for e in evs[w] if e["event"] == "tariffseen"] for w in evs}
        log("tariff seen: %s" % {w: [(e["setter"], e["step"], e["revenue"]) for e in seen[w]] for w in seen})
        ok = ok and all(len(s) == 1 for s in seen.values())
    for w in evs:
        for e in [e for e in evs[w] if e["event"] == "capitalrefused"]:
            log("%s: capital %d,%d refused: %s" % (w, e["x"], e["y"], e["reason"]))
    # SOS-75: every PC's own city has roads (a new game; a resume loads the cities as saved)
    for w in evs:
        for e in [e for e in evs[w] if e["event"] == "roads"][:1]:
            log("%s: own city %d entry points active" % (w, e["active"]))
            ok = ok and e["active"] > 0
    if args.view or args.host_view:
        ok = ok and view_verdict(args, evs)
    if args.copies:
        # SOS-228: the host scrolled Load Saved Lobby to its end and resumed the oldest of every save, the seeded one
        picked = [e for e in evs["host"] if e["event"] == "resume"]
        shots = [e["what"] for e in evs["host"] if e["event"] == "guishot"]
        want = int(args.campaign.partition(":")[2])
        log("host resumed: %s of %s saves; shots %s" % (picked[0]["number"] if picked else None,
                                                         picked[0]["saves"] if picked else None, shots))
        ok = (ok and picked and picked[0]["number"] == want and picked[0]["saves"] == args.copies + 1
              and "resumetop" in shots and "resumeoldest" in shots)
    if args.coop:
        ok = ok and coop_verdict(evs, bool(args.from_save) or args.resume)
    if args.ux_check:
        ok = ok and ux_verdict(evs, ux_state)
    if args.save >= 0:
        saved = {w: [e for e in evs[w] if e["event"] == "save" and e["status"].startswith("Campaign saved")] for w in evs}
        log("campaign saved on: %s" % ", ".join(w for w in saved if saved[w]))
        ok = ok and all(saved.values())
    log("RESULT: %s: %d common hash steps, %d differ%s" % ("PASS" if ok else "FAIL", len(common_steps), len(differ),
                                                          (", first at step %d" % differ[0]) if differ else ""))
    sys.exit(0 if ok else 1)


# Co-op's city and world actions (spec 5 Co-op): at a host's hash step, who does what through command.txt. Each is a
# command the engine applies at one step on every PC, whichever PC gave it; "pop" reads the shared city's people.
COOP_ACTIONS = (
    (1200, "join", "recruit 5"), (1200, "host", "pop"), (1200, "join", "pop"),
    (3000, "host", "army"), (3000, "join", "recruit 3"),
    (6000, "join", "army"), (6000, "host", "recruit 2"),
    (9000, "host", "pop"), (9000, "join", "pop"),
)


# A co-op run where players leave and join (--coop-rejoin, --hot-join): who does what at a host hash step, before the
# joiner leaves (its --quit or --crash comes later) and while it is gone; then, at host steps past each PC's own join
# (its late coopready), what the PC that came back and the host do.
COOP_REJOIN_ACTIONS = (
    (600, "join", "recruit 5"), (600, "host", "pop"), (600, "join", "pop"),
    (1800, "host", "army"), (1800, "join", "recruit 3"),
    (4200, "host", "recruit 2"),
)
COOP_AFTER_JOIN = (
    (1200, "join", "army"), (1200, "host", "recruit 2"), (1200, "late", "recruit 4"),
    (2400, "host", "pop"), (2400, "join", "pop"), (2400, "late", "pop"),
    (3600, "join", "recruit 3"), (3600, "late", "army"),
)


def coop_actions(texts, data, sent, rejoin=False):
    """Writes each co-op action due by the host's last hash step to its PC's command.txt, once. With players who leave
    and join (`rejoin`), a PC that came back gets its actions only once it plays again, counted from its join."""
    steps = [e["step"] for e in events(texts.get("host", "")) if e["event"] == "hash"]
    at = max(steps) if steps else -1
    if rejoin:
        joined = {w: [e["step"] for e in events(texts.get(w, "")) if e["event"] == "coopready" and e.get("late")]
                  for w in ("join", "late")}
        gone = [e for e in events(texts.get("join", "")) if e["event"] in ("quit", "crash")]
        for i, (step, who, action) in enumerate(COOP_REJOIN_ACTIONS):
            if ("b", i) in sent or at < step or who == "join" and gone:
                continue
            with open(data[who] / EVENTS.parent / "command.txt", "a", encoding="utf-8") as f:
                f.write(action + chr(10))
            sent.add(("b", i))
            log("co-op: %s does '%s' (host at step %d)" % (who, action, at))
        for w in ("join", "late"):
            if not joined[w]:
                continue
            for i, (step, who, action) in enumerate(COOP_AFTER_JOIN):
                if who not in (w, "host") or (w, i) in sent or at < joined[w][-1] + step:
                    continue
                with open(data[who] / EVENTS.parent / "command.txt", "a", encoding="utf-8") as f:
                    f.write(action + chr(10))
                sent.add((w, i))
                log("co-op: %s does '%s' (host at step %d, %s joined at %d)" % (who, action, at, w, joined[w][-1]))
        return
    for i, (step, who, action) in enumerate(COOP_ACTIONS):
        if i in sent or at < step:
            continue
        with open(data[who] / EVENTS.parent / "command.txt", "a", encoding="utf-8") as f:
            f.write(action + chr(10))
        sent.add(i)
        log("co-op: %s does '%s' (host at step %d)" % (who, action, at))


# --ux-check (2026-11-29 live session): (seconds after the previous action, who, actions). The first waits for the
# host's hash step 1800; each later one for the seconds after the one before, wall time, so a pause doesn't stop them.
UX_ACTIONS = (
    (0, "join", ["iconify"]),
    (60, "join", ["restore"]),
    (20, "host", ["pause"]),
    (6, "host", ["admitautoget", "admitauto 1234", "admitautoget"]),
    (0, "join", ["admitautoget"]),
    (15, "host", ["admitautoget"]),  # still paused: the input shows 1234, the game still has its old value
    (0, "host", ["pause"]),
    (15, "host", ["admitautoget"]),
    (0, "join", ["admitautoget"]),
)
UX_START_STEP = 1800


def ux_actions(texts, data, state):
    """Writes the --ux-check actions to each PC's command.txt in turn, timed as UX_ACTIONS says."""
    i = state.get("next", 0)
    if i >= len(UX_ACTIONS):
        return
    now = time.time()
    if i == 0:
        steps = [e["step"] for e in events(texts.get("host", "")) if e["event"] == "hash"]
        if not steps or max(steps) < UX_START_STEP:
            return
    elif now - state["at"] < UX_ACTIONS[i][0]:
        return
    while True:
        _, who, actions = UX_ACTIONS[i]
        with open(data[who] / EVENTS.parent / "command.txt", "a", encoding="utf-8") as f:
            f.write("".join(a + chr(10) for a in actions))
        log("ux-check: %s does %s" % (who, actions))
        state.setdefault("times", []).append((who, actions, int(now * 1000)))
        i += 1
        state["next"], state["at"] = i, now
        if i >= len(UX_ACTIONS) or UX_ACTIONS[i][0] > 0:
            return


def ux_verdict(evs, state):
    """The minimised joiner held nobody back: the host's steps a second while it was minimised stayed within 10% of
    its steps a second before; no PC split. The auto admit limit set in the pause showed at once, applied on both PCs
    after it, and both read the same value."""
    times = state.get("times", [])
    if len(times) < len(UX_ACTIONS):
        log("ux-check: only %d of %d actions given" % (len(times), len(UX_ACTIONS)))
        return False
    t_min, t_back = times[0][2], times[1][2]
    status = [e for e in evs["host"] if e["event"] == "status" and not e["paused"]]
    before = [e["stepsPerS"] for e in status if t_min - 40000 <= e["t"] < t_min]
    during = [e["stepsPerS"] for e in status if t_min + 10000 < e["t"] <= t_back]
    jstat = [e for e in evs["join"] if e["event"] == "status" and t_min + 10000 < e["t"] <= t_back]
    log("ux-check: host steps/s before the joiner minimised %s, while minimised %s; joiner while minimised %s" % (
        before, during, [(e["step"], e["other"], e["fps"], e["stepsPerS"], e["agreed"]) for e in jstat]))
    ok = bool(before) and bool(during) and min(during) >= 0.9 * (sum(before) / len(before))
    ok = ok and all(e["agreed"] >= 1.0 for e in status if t_min < e["t"] <= t_back)
    got = {w: [e["result"] for e in evs[w] if e["event"] == "cmd" and e["action"].startswith("admitauto")] for w in evs}
    log("ux-check: auto admit limit as each PC read it: %s" % got)
    host, join = got.get("host", []), got.get("join", [])
    if len(host) < 5 or len(join) < 2:
        return False
    old = host[0].split()[-1]
    ok = ok and host[1] == "admitauto 1234: shown 1234 actual %s" % old  # paused: shown at once, applied later
    ok = ok and host[3] == "shown 1234 actual %s" % old  # 15 s into the pause: still waiting, still shown
    ok = ok and host[4] == "shown 1234 actual 1234" and join[1] == "shown 1234 actual 1234"
    log("ux-check: %s" % ("PASS" if ok else "FAIL"))
    return ok


def coop_verdict(evs, from_save):
    """Spec 5 Co-op: the host sent its landing at step 0, both PCs loaded it before Go and started with people in the
    shared city, and every action ran on its PC; the hashes (checked by the caller) say both cities stayed one. From a
    save (or a co-op campaign's resume): nobody landed; the host's game went out the same way once its save was loaded,
    and both PCs started from it with the same people."""
    sent = [e for e in evs["host"] if e["event"] == "coopsent"]
    ready = {w: [e for e in evs[w] if e["event"] == "coopready"] for w in evs}
    log("co-op: landing sent %s; loaded %s" % (sent[:1], {w: r[:1] for w, r in ready.items()}))
    ok = bool(sent) and sent[0]["step"] == 0 and all(r and r[0]["step"] == 0 and r[0]["pop"] > 0
                                                     and r[0].get("fromSave", False) == from_save for r in ready.values())
    if from_save:
        loaded = {w: r[0]["pop"] for w, r in ready.items() if r}
        ok = ok and len(set(loaded.values())) == 1
        log("co-op from a save: the city's people as each PC loaded it: %s" % loaded)
    pops = {w: [(e["step"], e["result"]) for e in evs[w] if e["event"] == "cmd" and e["action"] == "pop"] for w in evs}
    cmds = {w: [(e["action"], e["step"], e["result"]) for e in evs[w] if e["event"] == "cmd"] for w in evs}
    for w in evs:
        log("co-op: %s's actions %s" % (w, cmds[w]))
    failed = [c for w in cmds for c in cmds[w] if c[2].startswith("failed") or c[2].startswith("refused")]
    if failed:
        log("co-op: actions that failed: %s" % failed)
    log("co-op: population as each PC read it: %s" % pops)
    held = [(w, e["desyncStep"]) for w in evs for e in evs[w] if e["event"] == "desynchold"]
    if held:
        log("co-op: desyncs, each resynced: %s" % held)
    return ok and not failed and not held


def coop_rejoin_verdict(args, evs, done):
    """Spec 5 Co-op, players leaving and joining the running game: the joiner left (--quit) or died (--crash) and the
    host played on, with nobody holding; the joiner's game came back, asked, was accepted, and loaded the host's game at
    one step every PC held at; a --hot-join late game joined as a new player the same way. After each join the host's
    and the newcomer's hashes are equal on every common step, and nobody desynced; every action ran."""
    ok = all(done.get(w, {}).get("event") == "done" for w in evs)
    log("ended: %s" % {w: done.get(w, {}).get("event") for w in evs})
    host = evs["host"]
    hashes = {e["step"]: e["hash"] for e in host if e["event"] == "hash"}
    joins = [e for e in host if e["event"] == "coopjoinat"]
    sent = [e for e in host if e["event"] == "coopjoinsent"]
    joined = [e for e in host if e["event"] == "coopjoined"]
    log("host: joins at %s; sent %s; over %s" % ([(e["name"], e["pc"], e["hold"]) for e in joins],
                                                 [(e["step"], e["bytes"]) for e in sent], [e["step"] for e in joined]))
    want = (1 if args.coop_rejoin >= 0 else 0) + (1 if args.hot_join >= 0 else 0)
    ok = ok and len(joins) == want and len(sent) == want and len(joined) == want
    lines = [(e["t"], e["text"]) for e in host if e["event"] == "chatline"]
    for who in [w for w in ("join", "late") if w in evs]:
        e = evs[who]
        if who == "join":
            left = [x for x in e if x["event"] in ("quit", "crash")]
            if not left:
                log("join: never left")
                ok = False
                continue
            told = [t for t, text in lines if t >= left[0]["t"] and ("left the game" in text or "dropped" in text)]
            log("join %s at step %d; the host's chat said so %.1f s later" % (
                left[0]["event"], left[0]["step"], (told[0] - left[0]["t"]) / 1000 if told else -1))
            ok = ok and bool(told)
            alone = [s for s in hashes if left[0]["step"] < s < (args.coop_rejoin if args.coop_rejoin >= 0 else 1 << 62)]
            log("the host played on alone: %d hash steps from %s to %s" % (len(alone), min(alone, default=None), max(alone, default=None)))
            ok = ok and len(alone) > 0
        lobbies = [x["t"] for x in e if x["event"] == "lobby"]
        ready = [x for x in e if x["event"] == "coopready" and x.get("late")]
        if not ready:
            log("%s: never joined the running game" % who)
            ok = False
            continue
        r = ready[-1]
        log("%s joined at step %d: %.1f s from its lobby, its loads %.1f s" % (
            who, r["step"], (r["t"] - lobbies[-1]) / 1000 if lobbies else -1, r["loadSeconds"]))
        mine = {x["step"]: x["hash"] for x in e if x["event"] == "hash" and x["step"] > r["step"]}
        common = sorted(set(mine) & set(hashes))
        differ = [s for s in common if mine[s] != hashes[s]]
        span = common[-1] - common[0] if common else 0
        log("after %s's join: %d common hash steps over %d steps, %d differ%s" % (
            who, len(common), span, len(differ), (", first at %d" % differ[0]) if differ else ""))
        ok = ok and len(common) >= 2 and not differ and span >= (5000 if who == "join" else 1200)
    held = [(w, x["desyncStep"]) for w in evs for x in evs[w] if x["event"] == "desynchold"]
    if held:
        log("desyncs: %s" % held)
    cmds = {w: [(x["action"], x["step"], x["result"]) for x in evs[w] if x["event"] == "cmd"] for w in evs}
    for w in evs:
        log("%s's actions %s" % (w, cmds[w]))
    failed = [c for w in cmds for c in cmds[w] if c[2].startswith("failed") or c[2].startswith("refused")]
    if failed:
        log("actions that failed: %s" % failed)
    joined_step = {w: [x["step"] for x in evs[w] if x["event"] == "coopready" and x.get("late")] for w in evs}
    before = [c for c in cmds.get("join", []) if not joined_step.get("join") or c[1] < joined_step["join"][-1]]
    after = [c for w in ("join", "late") for c in cmds.get(w, []) if joined_step.get(w) and c[1] >= joined_step[w][-1]]
    host_after = [c for c in cmds["host"] if any(joined_step.get(w) and c[1] >= joined_step[w][-1] for w in ("join", "late"))]
    log("actions: the joiner's before it left %d, the newcomers' after their join %d, the host's after %d" % (
        len(before), len(after), len(host_after)))
    ok = ok and not held and not failed and after and host_after and (before or args.coop_rejoin < 0)
    log("RESULT: %s" % ("PASS" if ok else "FAIL"))
    return bool(ok)


def view_verdict(args, evs):
    """SOS-82: each PC saw the same view states at the same steps; an allowed view opened, ran without a view desync and
    ended on both PCs at one thaw step; a refused one never began."""
    ok = True
    for w in evs:
        asks = [e for e in evs[w] if e["event"] == "viewask"]
        if asks:
            log("%s asked: %s" % (w, [(e["step"], e["owner"], e["refused"]) for e in asks]))
            ok = ok and all(e["refused"] == "" for e in asks)
        for e in [e for e in evs[w] if e["event"] in ("viewanswered", "viewclose", "viewcaughtup", "viewdesync")]:
            log("%s %s" % (w, json.dumps(e)))
    states = {w: [(e["viewer"], e["state"], e["freeze"], e["thaw"], e["why"]) for e in evs[w] if e["event"] == "viewstate"]
              for w in evs}
    for w in evs:
        log("%s view states: %s" % (w, states[w]))
    if any(e["event"] == "viewdesync" for w in evs for e in evs[w]):
        log("a view desync")
        ok = False
    if args.view_answer != "allow":
        return ok and not any(states.values())
    ended = {w: [s for s in states[w] if s[1] == 4] for w in evs}
    same = all(ended[w] and [s[2:] for s in ended[w]] == [s[2:] for s in ended["host"]] for w in evs)
    log("views ended on every PC at the same steps: %s" % same)
    return ok and same


def hashes_after(evs, w, before=None):
    return {e["step"]: e["hash"] for e in evs[w] if e["event"] == "hash" and (before is None or e["step"] < before)}


def compare(evs, a, b, before=None):
    """Hash steps both of `a` and `b` reached (before `before`), and those that differ."""
    ha, hb = hashes_after(evs, a, before), hashes_after(evs, b, before)
    common = sorted(set(ha) & set(hb))
    return common, [s for s in common if ha[s] != hb[s]]


def gone_verdict(args, evs, done, local, crash_who, crash_at):
    """A joiner's game stopped dead (SOS-65): every other PC held for it at one step, and the host's choice ran."""
    gone_who = "join" if crash_who == "remote" else "local"
    stay = [w for w in evs if w not in ("host", gone_who)]
    ok = done.get(gone_who, {}).get("event") == "crash"
    holds = {w: [e for e in evs[w] if e["event"] == "gone"] for w in ["host"] + stay}
    ok = ok and all(holds.values()) and len({h[0]["holdStep"] for h in holds.values()}) == 1
    if ok:
        log("every other PC held at step %d for %s" % (holds["host"][0]["holdStep"], holds["host"][0]["names"]))
    for w in stay + [gone_who]:
        common, differ = compare(evs, "host", w, before=crash_at if w == gone_who else None)
        log("host and %s: %d common hash steps, %d differ" % (w, len(common), len(differ)))
        ok = ok and common and not differ
    if args.on_gone == "return":
        want = {"host": "You chose to return"}
        want.update({w: "The host chose to return" for w in stay})
        for w, start in want.items():
            reason = done.get(w, {}).get("reason", "")
            log("%s closed: %s" % (w, reason))
            ok = ok and done.get(w, {}).get("event") == "closed" and reason.startswith(start)
    else:
        # Continue removes them, Freeze them freezes them (SOS-194): the event and the record's flag say which
        kind, flag = ("frozen", "frozen=true") if args.on_gone == "freeze" else ("retired", "removed=true")
        retired = [e for e in evs["host"] if e["event"] == kind]
        saved = [e for e in evs["host"] if e["event"] == "save" and e["status"].startswith("Campaign saved")
                 and retired and e["step"] >= retired[0]["step"]]
        log("host: %s %s; campaign saved after it: %s" % (kind, retired[:1], bool(saved)))
        ok = ok and retired and saved and all(done[w]["event"] == "done" for w in ["host"] + stay)
        for w in stay:
            ok = ok and any(e["event"] == kind for e in evs[w])
        record = newest_record(local)
        log("host's newest campaign record: %s" % (record.name if record else "none"))
        ok = ok and record is not None and flag in record.read_text(encoding="utf-8")
    log("RESULT: %s" % ("PASS" if ok else "FAIL"))
    return bool(ok)


def freeze_verdict(evs, done, local, freeze_who):
    """A joiner chose Leave and freeze (SOS-194): every PC saved, it left without a hold, the others play on frozen it."""
    gone_who = "join" if freeze_who == "remote" else "local"
    stay = [w for w in evs if w not in ("host", gone_who)]
    left = done.get(gone_who, {})
    log("%s: %s" % (gone_who, left))
    ok = left.get("event") == "frozeexit" and left.get("outcome") == ""
    frozen = {w: [e for e in evs[w] if e["event"] == "frozen"] for w in ["host"] + stay}
    log("frozen events: %s" % {w: f[:1] for w, f in frozen.items()})
    ok = ok and all(frozen.values()) and len({f[0]["slot"] for f in frozen.values()}) == 1
    # a hold for the player who left frozen (every game quits at the run's end, which the others see as players gone)
    name = {"join": "Joiner", "local": "Local"}[gone_who]
    holds = [w for w in ["host"] + stay if any(e["event"] == "gone" and name in e["names"] for e in evs[w])]
    log("PCs that held for a player gone: %s" % (holds or "none"))
    ok = ok and not holds
    for w in stay + [gone_who]:
        common, differ = compare(evs, "host", w)
        log("host and %s: %d common hash steps, %d differ" % (w, len(common), len(differ)))
        ok = ok and common and not differ
    ok = ok and all(done.get(w, {}).get("event") == "done" for w in ["host"] + stay)
    saved = [e for e in evs["host"] if e["event"] == "save" and e["status"].startswith("Campaign saved")
             and frozen["host"] and e["step"] >= frozen["host"][0]["step"]]
    record = newest_record(local)
    log("host: campaign saved after the freeze: %s; newest record: %s" % (bool(saved), record.name if record else "none"))
    ok = ok and saved and record is not None and "frozen=true" in record.read_text(encoding="utf-8")
    log("RESULT: %s" % ("PASS" if ok else "FAIL"))
    return bool(ok)


def rejoin_verdict(evs, done, resumed, froze_missing=False):
    """SOS-195: the local game left frozen, came back, the host accepted; every game restarted with it and played on
    with the same world hashes after the restart, the local game's city thawed. With froze_missing, the resume started
    without the local game and froze it: every game there from the start showed it frozen in the first world part,
    and the host removed nobody."""
    ok = all(done.get(w, {}).get("event") == "done" for w in evs)
    for w in evs:
        log("%s ended: %s" % (w, done.get(w, {}).get("event")))
    if froze_missing:
        frozen = {w: [e for e in evs[w] if e["event"] == "frozen"] for w in evs if w != "local"}
        removed = [e for e in evs["host"] if e["event"] == "retired"]
        log("frozen at the start: %s; removed: %s" % ({w: f[:1] for w, f in frozen.items()}, removed[:1]))
        ok = ok and all(f and f[0]["step"] <= 300 for f in frozen.values()) and len(
            {f[0]["slot"] for f in frozen.values() if f}) == 1 and not removed
    left = [e for e in evs["local"] if e["event"] == "frozeexit"]
    asked = [e for e in evs["host"] if e["event"] == "joinask"]
    rejoined = {w: [e for e in evs[w] if e["event"] == "rejoined"] for w in evs}
    gos = {w: [i for i, e in enumerate(evs[w]) if e["event"] == "go"] for w in evs}
    log("local left frozen: %s; host asked: %s; rejoined: %s; Go events: %s" % (
        left[:1], [e.get("name") for e in asked], {w: r[:1] for w, r in rejoined.items()}, {w: len(g) for w, g in gos.items()}))
    # after a resume the local game left frozen in an earlier run, and comes back to its first Go of this one
    ok = ok and (left or resumed) and asked and all(rejoined.values()) and all(
        len(g) >= (1 if resumed and w == "local" else 2) for w, g in gos.items())

    def after_restart(w):
        start = gos[w][-1] if gos[w] else len(evs[w])
        return {e["step"]: e["hash"] for e in evs[w][start:] if e["event"] == "hash"}

    h = after_restart("host")
    for w in [w for w in evs if w != "host"]:
        o = after_restart(w)
        common = sorted(set(h) & set(o))
        differ = [s for s in common if h[s] != o[s]]
        log("after the restart, host and %s: %d common hash steps, %d differ%s" % (
            w, len(common), len(differ), (", first at %d" % differ[0]) if differ else ""))
        ok = ok and common and not differ
    log("RESULT: %s" % ("PASS" if ok else "FAIL"))
    return bool(ok)


def crash_rejoin_verdict(evs, done, gone_who):
    """A joiner's game crashed, the host continued without it (it is removed), then the same game joined again as a
    new player: the host asked, it settled, every game restarted with it and played on with the same world hashes."""
    ok = all(done.get(w, {}).get("event") == "done" for w in evs)
    for w in evs:
        log("%s ended: %s" % (w, done.get(w, {}).get("event")))
    crashed = [i for i, e in enumerate(evs[gone_who]) if e["event"] == "crash"]
    removed = [i for i, e in enumerate(evs["host"]) if e["event"] == "retired"]
    asked = [e for e in evs["host"][removed[0]:] if e["event"] == "joinask"] if removed else []
    settled = [e for e in evs[gone_who][crashed[0]:] if e["event"] == "joinsettled"] if crashed else []
    gos = {w: [i for i, e in enumerate(evs[w]) if e["event"] == "go"] for w in evs}
    log("%s crashed: %s; host removed: %s, then asked: %s; %s settled at %s; Go events: %s" % (
        gone_who, bool(crashed), [evs["host"][i]["slot"] for i in removed[:1]], [e.get("name") for e in asked], gone_who,
        [(e.get("x"), e.get("y")) for e in settled], {w: len(g) for w, g in gos.items()}))
    ok = ok and crashed and removed and asked and settled and all(len(g) >= 2 for g in gos.values())

    def after_restart(w):
        start = gos[w][-1] if gos[w] else len(evs[w])
        return {e["step"]: e["hash"] for e in evs[w][start:] if e["event"] == "hash"}

    h = after_restart("host")
    for w in [w for w in evs if w != "host"]:
        o = after_restart(w)
        common = sorted(set(h) & set(o))
        differ = [s for s in common if h[s] != o[s]]
        log("after the restart, host and %s: %d common hash steps, %d differ%s" % (
            w, len(common), len(differ), (", first at %d" % differ[0]) if differ else ""))
        ok = ok and common and not differ
    log("RESULT: %s" % ("PASS" if ok else "FAIL"))
    return bool(ok)


def files_verdict(args, done, host_pid, datas):
    """SOS-159: the joiner refused with the reason expected; or, past the lobby, both PCs ended on the reports' other sizes."""
    if args.expect_refused:
        reason = done.get("join", {}).get("reason", "")
        ok = done.get("join", {}).get("event") == "closed" and args.expect_refused in reason
        log("joiner refused: %s" % reason)
        if running(host_pid):
            subprocess.run(["taskkill", "/PID", str(host_pid), "/F"], capture_output=True)  # the host's lobby waits for a second player
    else:
        texts = {w: done[w].get("text", "") for w in done if done[w]["event"] == "mismatch"}
        for w, t in texts.items():
            log("%s ended the session: %s" % (w, t))
        ok = len(texts) == 2 and all(" differ (" in t for t in texts.values())
    # no crash file in either data folder
    crashes = [str(p) for d in datas if (d / "logs").is_dir() for p in (d / "logs").glob("error*")]
    for c in crashes:
        log("crash file: %s" % c)
    ok = ok and not crashes
    log("PASS" if ok else "FAIL")
    return bool(ok)


def campaign_files(spec):
    """--campaign ID:NUMBER: for every player in slot order, (key, record file, save file) of save NUMBER: the host's
    from this PC's data folder, a joining player's from the host's reports of its files (SOS-63)."""
    cid, _, number = spec.partition(":")
    home = REAL / "sosgsgmp"
    record = home / "campaigns" / ("%s-%s.txt" % (cid, number))
    if not record.is_file():
        fail("--campaign: no record %s" % record)
    fields = dict(l.split("=", 1) for l in record.read_text(encoding="utf-8").splitlines() if "=" in l)
    out = []
    for i in range(int(fields["players"])):
        slot = int(fields["player.%d.slot" % i])
        if slot == int(fields["slot"]):
            rec, saves = record, home / "saves"
        else:
            sub = pathlib.Path("0" + cid if len(cid) < 16 else cid) / ("%d-%s" % (slot, fields["player.%d.name" % i]))
            saves = home / "reports" / sub
            rec = saves / record.name
            if not rec.is_file():  # data folders layout 2 (SOS-155): the records with the logs, the saves in reports
                rec = home / "logs" / sub / record.name
        if not rec.is_file():
            fail("--campaign: player %s has no record %s" % (fields["player.%d.name" % i], rec))
        save = saves / dict(l.split("=", 1) for l in rec.read_text(encoding="utf-8").splitlines() if "=" in l)["file"]
        if not save.is_file():
            fail("--campaign: no save %s" % save)
        out.append((int(fields["player.%d.key" % i], 16), rec, save, slot))
    return sorted(out, key=lambda s: s[3])


def seed_campaign(data, seed):
    """A data folder plays the campaign as one player: its record, its save and its player key."""
    key, rec, save, _ = seed
    home = data / "sosgsgmp"
    (home / "campaigns").mkdir(parents=True, exist_ok=True)
    (home / "saves").mkdir(parents=True, exist_ok=True)
    shutil.copy2(rec, home / "campaigns" / rec.name)
    shutil.copy2(save, home / "saves" / save.name)
    signed = key - (1 << 64) if key >= 1 << 63 else key
    (home / "lobby.properties").write_text("format=1\nplayerKey=%d\n" % signed, encoding="utf-8")


def copy_records(data, seed, copies):
    """SOS-228: `copies` more records of the seeded campaign save in a data folder, each newer and numbered above it,
    every one naming the same game save: the seeded save is the oldest in Load Saved Lobby."""
    _, rec, _, _ = seed
    lines = rec.read_text(encoding="utf-8").splitlines()
    fields = dict(l.split("=", 1) for l in lines if "=" in l)
    number, at = int(fields["number"]), int(fields["time"])
    for i in range(1, copies + 1):
        out = ["number=%d" % (number + i) if l.startswith("number=") else "time=%d" % (at + i * 60000)
               if l.startswith("time=") else l for l in lines]
        (data / "sosgsgmp" / "campaigns" / ("%s-%d.txt" % (fields["campaign"], number + i))).write_text(
            "\n".join(out) + "\n", encoding="utf-8")


def refused_join_verdict(evs, done):
    """SOS-190: the host refused the late game, which ended with the host's reason; the two players played on in one
    session (no restart) with the same world hashes."""
    late = done.get("late", {})
    log("late ended: %s (%s)" % (late.get("event"), late.get("reason")))
    playing = [w for w in evs if w != "late"]
    ok = all(done.get(w, {}).get("event") == "done" for w in playing) and late.get("event") == "closed"
    gos = {w: len([e for e in evs[w] if e["event"] == "go"]) for w in playing}
    log("Go events: %s; joinanswer: %s" % (gos, [e.get("accept") for e in evs["host"] if e["event"] == "joinanswer"]))
    ok = ok and all(g == 1 for g in gos.values())
    for w in playing[1:]:
        common, differ = compare(evs, "host", w)
        log("host and %s: %d common hash steps, %d differ" % (w, len(common), len(differ)))
        ok = ok and common and not differ
    log("RESULT: %s" % ("PASS" if ok else "FAIL"))
    return bool(ok)


def hot_join_verdict(evs, done):
    """SOS-190: the late game asked, the host accepted, the late game settled; every game restarted (a second Go on the
    host and the joiner) and played on with the same world hashes after the restart."""
    ok = all(done.get(w, {}).get("event") == "done" for w in evs)
    for w in evs:
        log("%s ended: %s" % (w, done.get(w, {}).get("event")))
    asked = [e for e in evs["host"] if e["event"] == "joinask"]
    settled = [e for e in evs["late"] if e["event"] == "joinsettled"]
    gos = {w: [i for i, e in enumerate(evs[w]) if e["event"] == "go"] for w in evs}
    log("host asked: %s; late settled at %s; Go events: %s" % (
        [e.get("name") for e in asked], [(e.get("x"), e.get("y")) for e in settled], {w: len(g) for w, g in gos.items()}))
    ok = ok and asked and settled and len(gos["late"]) >= 1 and all(len(gos[w]) >= 2 for w in evs if w != "late")

    def after_restart(w):
        start = gos[w][-1] if gos[w] else len(evs[w])
        return {e["step"]: e["hash"] for e in evs[w][start:] if e["event"] == "hash"}

    h = after_restart("host")
    for w in [w for w in evs if w != "host"]:
        o = after_restart(w)
        common = sorted(set(h) & set(o))
        differ = [s for s in common if h[s] != o[s]]
        log("after the restart, host and %s: %d common hash steps, %d differ%s" % (
            w, len(common), len(differ), (", first at %d" % differ[0]) if differ else ""))
        ok = ok and common and not differ
    log("RESULT: %s" % ("PASS" if ok else "FAIL"))
    return bool(ok)


def resume_without_verdict(evs, done, who_all, joiner_missing, froze_missing=False):
    """A resume without a player, or with one the host removed earlier: the host plays on; a removed joiner is refused.
    With froze_missing, the host started with the missing players frozen instead of removed."""
    ok = done.get("host", {}).get("event") == "done"
    for w in who_all[1:]:
        e = done.get(w, {})
        log("%s ended: %s%s" % (w, e.get("event"), " (%s)" % e.get("reason") if e.get("event") == "closed" else ""))
        if e.get("event") == "done":
            common, differ = compare(evs, "host", w)
            ok = ok and common and not differ
        else:
            ok = ok and e.get("event") == "closed" and "removed you" in e.get("reason", "")  # a removed player
    kind = "frozen" if froze_missing else "retired"
    retired = [e for e in evs["host"] if e["event"] == kind]
    log("host: %s at the start: %s" % ("frozen" if froze_missing else "removed", [e["slot"] for e in retired]))
    if joiner_missing:
        ok = ok and any(e["slot"] == 1 and e["step"] <= 300 for e in retired)  # the joiner's slot, in the first world part
    if froze_missing:
        ok = ok and not any(e["event"] == "retired" for e in evs["host"])  # frozen, not removed
    log("RESULT: %s" % ("PASS" if ok else "FAIL"))
    return bool(ok)


def newest_record(data):
    records = sorted((p for c in CAMPAIGNS if (data / c).is_dir() for p in (data / c).rglob("*") if p.is_file()),
                     key=lambda p: p.stat().st_mtime)
    return records[-1] if records else None


if __name__ == "__main__":
    main()
