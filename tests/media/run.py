"""Run with python3 tests/media/run.py worktree after applying both fixes (JDK 17+).

Tests Java control flow with fake Telegram collaborators. No network or account
is used. Pass --emit DIR to compile the generated fixture for Android separately.
"""
import argparse
from pathlib import Path
import subprocess
import tempfile

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("worktree", type=Path)
parser.add_argument("--emit", type=Path)
args = parser.parse_args()
root = args.worktree / "TMessagesProj/src/main/java/org/telegram/messenger"
controller = (root / "MessagesController.java").read_text()
media = (root / "MediaController.java").read_text()
start = controller.index("boolean createDeleteTask) {", controller.index("void markMessageAsRead2("))
guard = controller[controller.index("{", start) + 1:controller.index("if (mid == 0 || ttl < 0)", start)]
guard = guard.replace("desu.inugram.helpers.security.SelfDestructHelper", "SelfDestructHelper")
start = media.index("private File cachedVideo(")
methods = media[start:media.index("public void start()", start)]
if media.count("cachedVideo(message, document)") != 2:
    raise SystemExit("Expected both MediaLoader save paths to use cachedVideo")
template = Path(__file__).with_name("Regression.java.in").read_text()
source = template.replace("/* RECEIPT */", guard).replace("/* VIDEO */", methods)
if args.emit:
    args.emit.mkdir(parents=True, exist_ok=True)
    (args.emit / "Regression.java").write_text(source)
else:
    with tempfile.TemporaryDirectory() as tmp:
        path = Path(tmp) / "Regression.java"
        path.write_text(source)
        subprocess.run(["java", str(path), tmp], check=True)
