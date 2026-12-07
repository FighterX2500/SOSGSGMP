"""Writes one of the compat's own patches (a dev tool; never run by the build).

Usage, after a build stopped on a conflict (or to change a merged file):

    python compat/region-rework/tools/compat_patch.py <game path> <resolved file>

<game path> is the file's path in the game source, e.g. world/region/pop/RDEdicts.java. The build left the merge
before any compat patch, conflict markers included, in build/rr-merge/premerge/<game path>: copy it, resolve it (keep
both sides' intent), and pass the copy as <resolved file>. The tool writes compat-patches/<game path>.patch, the diff
from that merge to the resolved file, which the build applies after the merge. An empty diff removes the patch.

For Region rework's own code (a path under vendor/java, e.g. prplegoo/regions/api/region/rd/RDDeficits.java) the base
is the vendored file itself: copy it, change it, and pass the copy; the build applies the patch to the vendored file.
"""

import difflib
import os
import sys

OUT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def main():
    if len(sys.argv) != 3:
        sys.exit("usage: compat_patch.py <game path> <resolved file>")
    path, resolved = sys.argv[1].replace("\\", "/"), sys.argv[2]
    premerge = os.path.join(OUT, "vendor", "java", *path.split("/"))
    if not os.path.isfile(premerge):
        premerge = os.path.join(OUT, "build", "rr-merge", "premerge", *path.split("/"))
    if not os.path.isfile(premerge):
        sys.exit("compat_patch.py: no merge at %s and no vendored file; run the build first" % premerge)
    with open(premerge, encoding="utf-8", newline="") as f:
        old = f.read()
    with open(resolved, encoding="utf-8", newline="") as f:
        new = f.read().replace("\r\n", "\n")
    target = os.path.join(OUT, "compat-patches", *path.split("/")) + ".patch"
    # One line of context: the patch applies to the build's own merge output, and carries little of the engine's text.
    body = list(difflib.unified_diff(old.splitlines(True), new.splitlines(True), n=1))
    if not body:
        if os.path.exists(target):
            os.remove(target)
        print("compat_patch.py: no change; %s removed" % target)
        return
    body[0] = "--- a/%s\n" % path
    body[1] = "+++ b/%s\n" % path
    os.makedirs(os.path.dirname(target), exist_ok=True)
    with open(target, "w", encoding="utf-8", newline="\n") as f:
        f.write("".join(body))
    print("compat_patch.py: wrote " + target)


if __name__ == "__main__":
    main()
