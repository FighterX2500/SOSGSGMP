"""Vendors the pinned Region rework into the compat mod (a dev tool; never run by the build).

Usage, from anywhere:

    python compat/region-rework/tools/vendor.py <PrPleGooQoL checkout>

Needs SOS_GAME_DIR (the Songs of Syx folder: info/SongsOfSyx-sources and base/data.zip). The checkout is PrPleGoo's
PrPleGooQoL repository (https://github.com/PrPleGoo/PrPleGooQoL); its HEAD must be PINNED below. The tool reads the
commit's objects, never the working tree, so the checkout's line-ending settings don't matter.

It rewrites, under compat/region-rework/:

- vendor/java/: Region rework's own code (prplegoo.*, and its new class in a game package), with Lombok's field
  @Getter/@Setter written out as methods and line ends made LF. The persistence package (prplegoo.regions.persistence)
  is left out: it needs Jackson, and the compat replaces it (src/main/java/prplegoo/regions/persistence).
- rr-patches/java/<game path>.patch: Region rework's change to each game class it replaces, as a unified diff from the
  vanilla file to its copy, both normalised (normalise() below; the build's Normaliser does the same). A file is a copy
  of a game class when its package line and name match one in the game source, wherever Region rework keeps it.
- vendor/data/: data files Region rework adds, and its "_JSON_ADD" fragments (added to vanilla's by the game), as-is.
- rr-patches/data/<assets path>.patch: data files that are changed copies of a vanilla file, as a diff from vanilla to
  the copy (line ends made LF). Copies equal to vanilla are left out; the game reads vanilla's.
- vendor/LICENSE-RegionRework, vendor/NOTICE and vendor/MANIFEST.txt (what happened to every file).

Game source and game data are never written out: game files only as patches. Running it again on the same commit
changes nothing. To move to a new Region rework release: check it out, set PINNED and VERSION, run the tool, rebuild
(gradlew.bat -p compat/region-rework build) and resolve what the build reports.
"""

import difflib
import os
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile

PINNED = "4f4451ec622e4feaa622fdd6d59c263ca54a7d7c"
VERSION = "0.71.44.18"
REPO = "https://github.com/PrPleGoo/PrPleGooQoL"
JAVA_ROOT = "regions/src/main/java/"
DATA_ROOT = "regions/src/main/resources/mod-files/"
REPLACED_PACKAGE = "prplegoo/regions/persistence/"

OUT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def fail(message):
    sys.exit("vendor.py: " + message)


def normalise(text):
    """LF line ends; leading tabs expanded to 4-column stops; trailing blanks stripped; one final newline."""
    lines = []
    for line in text.replace("\r\n", "\n").split("\n"):
        stripped = line.rstrip(" \t\f\v\r")
        if not stripped:
            lines.append("")
            continue
        width = 0
        i = 0
        while i < len(stripped) and stripped[i] in " \t":
            width = (width // 4 + 1) * 4 if stripped[i] == "\t" else width + 1
            i += 1
        lines.append(" " * width + stripped[i:])
    out = "\n".join(lines)
    return out if out.endswith("\n") else out + "\n"


def lf(text):
    out = text.replace("\r\n", "\n")
    return out if out.endswith("\n") or not out else out + "\n"


def unified(old, new, path):
    """A git-apply-able unified diff (3 lines of context) from old to new, both ending in a newline."""
    body = list(difflib.unified_diff(old.splitlines(True), new.splitlines(True), "a/" + path, "b/" + path, n=3))
    if not body:
        return ""
    body[0] = "--- a/%s\n" % path
    body[1] = "+++ b/%s\n" % path
    return "".join(body)


# ---------------------------------------------------------------- Lombok

FIELD = re.compile(r"^(\s*)((?:(?:public|protected|private|static|final|transient|volatile)\s+)*)(\S+?)\s+([^\s=;]+)\s*(=.*)?;\s*$")


def lombok(text, path):
    """Writes Region rework's field @Getter/@Setter out as plain methods right after the field, as Lombok would make
    them (public; get/is/set + the capitalised name; static for a static field). Fails on any other Lombok use."""
    lines = text.split("\n")
    out = []
    pending = []
    for number, line in enumerate(lines, 1):
        stripped = line.strip()
        if stripped in ("import lombok.Getter;", "import lombok.Setter;"):
            continue
        if stripped in ("@Getter", "@Setter"):
            pending.append(stripped)
            continue
        if "lombok" in line or (pending and stripped.startswith("@")):
            fail("%s:%d: Lombok use the tool can't write out: %s" % (path, number, stripped))
        if not pending:
            out.append(line)
            continue
        match = FIELD.match(line)
        if not match:
            fail("%s:%d: %s on something that isn't a one-line field: %s" % (path, number, pending, stripped))
        indent, modifiers, ftype, name = match.group(1), match.group(2), match.group(3), match.group(4)
        static = "static " if "static" in modifiers.split() else ""
        owner = "" if static else "this."
        cap = name[0].upper() + name[1:]
        out.append(line)
        if "@Getter" in pending:
            prefix = "is" if ftype == "boolean" else "get"
            out.append("%spublic %s%s %s%s() { return %s%s; }" % (indent, static, ftype, prefix, cap, owner, name))
        if "@Setter" in pending:
            if "final" in modifiers.split():
                fail("%s:%d: @Setter on a final field" % (path, number))
            target = name if static else "this." + name
            out.append("%spublic %svoid set%s(%s %s) { %s = %s; }" % (indent, static, cap, ftype, name, target, name))
        pending = []
    if pending:
        fail("%s: %s at the end of the file" % (path, pending))
    return "\n".join(out)


# ---------------------------------------------------------------- the checkout

def git(checkout, *args):
    result = subprocess.run(["git", "-C", checkout] + list(args), capture_output=True)
    if result.returncode != 0:
        fail("git %s: %s" % (" ".join(args), result.stderr.decode("utf-8", "replace")))
    return result.stdout


def blob(checkout, path):
    return git(checkout, "cat-file", "blob", PINNED + ":" + path)


def check_applies(base, patch_text, path, expected):
    """Applies the patch to base with git apply, as the build does, and checks the result is expected."""
    with tempfile.TemporaryDirectory() as tmp:
        target = os.path.join(tmp, "src", *path.split("/"))
        os.makedirs(os.path.dirname(target))
        with open(target, "w", encoding="utf-8", newline="\n") as f:
            f.write(base)
        patch_file = os.path.join(tmp, "p.patch")
        with open(patch_file, "w", encoding="utf-8", newline="\n") as f:
            f.write(patch_text)
        env = dict(os.environ, GIT_CEILING_DIRECTORIES=tmp)
        result = subprocess.run(["git", "-c", "core.autocrlf=false", "apply", "--whitespace=nowarn", patch_file],
                                cwd=os.path.join(tmp, "src"), env=env, capture_output=True)
        if result.returncode != 0:
            fail("%s: the patch doesn't apply: %s" % (path, result.stderr.decode("utf-8", "replace")))
        with open(target, encoding="utf-8", newline="") as f:
            if f.read() != expected:
                fail("%s: the patch doesn't rebuild Region rework's file" % path)


def write(path, text):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write(text)


def main():
    if len(sys.argv) != 2:
        fail("usage: vendor.py <PrPleGooQoL checkout>")
    checkout = sys.argv[1]
    head = git(checkout, "rev-parse", "HEAD").decode().strip()
    if head != PINNED:
        fail("the checkout is at %s, not the pinned %s (Region rework %s)" % (head, PINNED, VERSION))
    game = os.environ.get("SOS_GAME_DIR") or fail("set SOS_GAME_DIR to the Songs of Syx folder")
    sources = os.path.join(game, "info", "SongsOfSyx-sources")
    data = zipfile.ZipFile(os.path.join(game, "base", "data.zip"))
    vanilla_data = set(data.namelist())

    for d in ("vendor/java", "vendor/data", "rr-patches"):
        shutil.rmtree(os.path.join(OUT, d), ignore_errors=True)

    manifest = []
    files = git(checkout, "ls-tree", "-r", "--name-only", PINNED, "--", "regions/src/main").decode().split("\n")
    for repo_path in sorted(f for f in files if f):
        raw = blob(checkout, repo_path)
        if repo_path.startswith(JAVA_ROOT):
            path = repo_path[len(JAVA_ROOT):]
            text = raw.decode("utf-8")
            if path.startswith(REPLACED_PACKAGE):
                manifest.append(("replaced", path))
                continue
            if "com.fasterxml" in text:
                fail("%s uses Jackson outside %s" % (path, REPLACED_PACKAGE))
            text = lombok(lf(text), path)
            # A class's place is its package line, not its folder: Region rework keeps its copy of the game's
            # view/world/ui/panels/UIAdminPanel.java in world/region/updating.
            package = re.search(r"^\s*package\s+([\w.]+)\s*;", text, re.M)
            if not package:
                fail("%s has no package line" % path)
            game_path = package.group(1).replace(".", "/") + "/" + path.rsplit("/", 1)[-1]
            vanilla = os.path.join(sources, *game_path.split("/"))
            if os.path.isfile(vanilla):
                path = game_path
                with open(vanilla, encoding="utf-8") as f:
                    base = normalise(f.read())
                theirs = normalise(text)
                patch = unified(base, theirs, path)
                if not patch:
                    fail("%s is a copy of the game's file with no change" % path)
                check_applies(base, patch, path, theirs)
                write(os.path.join(OUT, "rr-patches", "java", path + ".patch"), patch)
                manifest.append(("java-patch", path))
            else:
                write(os.path.join(OUT, "vendor", "java", path), text)
                manifest.append(("java", path))
        elif repo_path.startswith(DATA_ROOT):
            path = repo_path[len(DATA_ROOT):]
            name = path.rsplit("/", 1)[-1]
            if name == ".gitkeep" or path == "_Info.txt":
                manifest.append(("not-used", path))
                continue
            if not path.startswith("assets/"):
                fail("data file outside assets/: " + path)
            vanilla = "data/" + path
            if vanilla not in vanilla_data:
                os.makedirs(os.path.dirname(os.path.join(OUT, "vendor", "data", path)), exist_ok=True)
                with open(os.path.join(OUT, "vendor", "data", path), "wb") as f:
                    f.write(raw)
                manifest.append(("data", path))
                continue
            theirs = lf(raw.decode("utf-8"))
            base = lf(data.read(vanilla).decode("utf-8"))
            if theirs == base:
                manifest.append(("data-same", path))
            elif theirs.lstrip("﻿").startswith("_JSON_ADD: true"):
                os.makedirs(os.path.dirname(os.path.join(OUT, "vendor", "data", path)), exist_ok=True)
                with open(os.path.join(OUT, "vendor", "data", path), "wb") as f:
                    f.write(raw)
                manifest.append(("data-add", path))
            else:
                patch = unified(base, theirs, path)
                check_applies(base, patch, path, theirs)
                write(os.path.join(OUT, "rr-patches", "data", path + ".patch"), patch)
                manifest.append(("data-patch", path))
        else:
            manifest.append(("not-used", repo_path))

    write(os.path.join(OUT, "vendor", "LICENSE-RegionRework"), lf(blob(checkout, "LICENSE").decode("utf-8")))
    write(os.path.join(OUT, "vendor", "NOTICE"), NOTICE % {"version": VERSION, "repo": REPO, "commit": PINNED})
    lines = ["# Written by tools/vendor.py: what happened to each file of Region rework %s (%s)." % (VERSION, PINNED),
             "# java: vendor/java; java-patch: rr-patches/java; replaced: by the compat's own code (no Jackson);",
             "# data: vendor/data; data-add: vendor/data (a _JSON_ADD fragment); data-patch: rr-patches/data;",
             "# data-same: equal to vanilla's, left out; not-used: not part of the mod's files.",
             "commit " + PINNED, "version " + VERSION]
    lines += ["%s %s" % (kind, path) for kind, path in manifest]
    write(os.path.join(OUT, "vendor", "MANIFEST.txt"), "\n".join(lines) + "\n")
    counts = {}
    for kind, _ in manifest:
        counts[kind] = counts.get(kind, 0) + 1
    print("vendor.py: Region rework %s vendored: %s" % (VERSION, ", ".join("%s %d" % kv for kv in sorted(counts.items()))))


NOTICE = """SOS GSG MP: Region rework carries a pinned copy of Region rework %(version)s by PrPleGoo,
from %(repo)s, folder regions, commit %(commit)s,
under the MIT License (LICENSE-RegionRework, the repository's licence).

What the copy holds and how it differs from the original:
- vendor/java: Region rework's own code, with Lombok's @Getter/@Setter written out as methods. Its persistence package
  (prplegoo.regions.persistence) is replaced by the compat's own code, which saves the same data without Jackson.
- rr-patches/java: its changes to the game classes it replaces, as patches against the game's own source; the build
  merges them with SOSDET's and SOS GSG MP's changes. The game's code itself is not part of this repository.
- vendor/data and rr-patches/data: its data files, and its changes to the game's data files as patches.

Region rework's copies of game classes are Songs of Syx code, under the game's own modding terms.
"""

if __name__ == "__main__":
    main()
