"""Run with nix develop -c python3 tests/scroll.py on a populated release History screen.
Use the same device, refresh rate, queue conditions and starting position for each run.
Set ANDROID_SERIAL when more than one device is attached.
"""

import re
import subprocess
import xml.etree.ElementTree as ET


def adb(*args):
    return subprocess.check_output(["adb", *args], text=True, timeout=30)


def history():
    if not re.search(r"mCurrentFocus=.*dev\.aster/", adb("shell", "dumpsys window")):
        raise SystemExit("Open Aster first")
    xml = adb("exec-out", "uiautomator", "dump", "/dev/tty")
    nodes = ET.fromstring(xml[xml.index("<?xml") : xml.index("</hierarchy>") + 12])
    rows = [n for n in nodes.iter("node") if n.get("package") == "dev.aster"]
    if not any(n.get("text") == "History" for n in rows) or not any(
        n.get("content-desc") == "Options" for n in rows
    ):
        raise SystemExit("Open a populated History list")
    area = next(n for n in rows if n.get("scrollable") == "true")
    return list(map(int, re.findall(r"\d+", area.get("bounds"))))


left, top, right, bottom = history()
x = (left + right) // 2
a, b = top + (bottom - top) // 5, top + (bottom - top) * 7 // 10
down = f"input swipe {x} {b} {x} {a} 300; sleep 0.5; "
up = f"input swipe {x} {a} {x} {b} 300; sleep 0.5; "
adb("shell", down + up + "sleep 1")
history()
adb("shell", "dumpsys gfxinfo dev.aster reset")
report = adb(
    "shell", "set -e; " + (down * 3 + up * 3) * 2 + "dumpsys gfxinfo dev.aster"
)
history()
for line in report.splitlines():
    if line.startswith(
        (
            "Total frames rendered:",
            "Janky frames:",
            "50th percentile:",
            "90th percentile:",
            "95th percentile:",
            "99th percentile:",
        )
    ):
        print(line)
