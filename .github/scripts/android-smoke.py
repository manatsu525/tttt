"""Test the installed APK through its normal Android UI."""

import re
import subprocess
import time
import xml.etree.ElementTree as ET

PACKAGE = "com.lanxiangqi.app"
ROOT = "/sdcard/window.xml"


def adb(*args, check=True):
    return subprocess.run(["adb", *args], text=True, capture_output=True, check=check)


def find_node(*, label=None, resource=None):
    deadline = time.monotonic() + 18
    while time.monotonic() < deadline:
        if adb("shell", "uiautomator", "dump", ROOT, check=False).returncode == 0:
            xml = adb("shell", "cat", ROOT).stdout
            for node in ET.fromstring(xml).iter("node"):
                if label is not None and node.get("text") == label:
                    return node
                if resource is not None and node.get("resource-id") == f"{PACKAGE}:id/{resource}":
                    return node
        time.sleep(0.3)
    raise AssertionError(f"Missing UI element {label or resource}")


def bounds(node):
    return tuple(map(int, re.findall(r"\d+", node.attrib["bounds"])))


def tap(label):
    x1, y1, x2, y2 = bounds(find_node(label=label))
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))


def move_center_soldier():
    left, top, right, bottom = bounds(find_node(resource="boardView"))
    cell = min((right - left) / 9.65, (bottom - top) / 10.65)
    x, y = (left + right) / 2, (top + bottom) / 2
    for offset in (1.5, 0.5):
        adb("shell", "input", "tap", str(round(x)), str(round(y + offset * cell)))


print(adb("install", "app/build/outputs/apk/debug/Xiangqi.apk").stdout.strip(), flush=True)
try:
    adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
    tap("开始单人对弈")
    tap("执红 · 先手")
    find_node(label="轮到你落子")
    move_center_soldier()
    find_node(label="2 步")
    tap("悔棋")
    find_node(label="0 步")
    tap("音效开")
    find_node(label="音效关")
    adb("shell", "run-as", PACKAGE, "ls", "shared_prefs/appearance.xml")
    move_center_soldier()
    find_node(label="2 步")
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    find_node(label="退出当前对局？")
    tap("退出")

    tap("开始单人对弈")
    tap("执黑 · 后手")
    find_node(label="1 步")
    find_node(label="轮到你落子")
    find_node(label="音效关")
finally:
    adb("shell", "rm", "-f", ROOT)
    print(adb("uninstall", PACKAGE).stdout.strip(), flush=True)

assert PACKAGE not in adb("shell", "pm", "list", "packages", PACKAGE).stdout
assert adb("shell", "run-as", PACKAGE, "ls", check=False).returncode != 0
for directory in ("data", "media", "obb"):
    adb("shell", "test", "!", "-e", f"/sdcard/Android/{directory}/{PACKAGE}")
print("Solo play, undo, exit confirmation, audio setting, and uninstall passed.", flush=True)
