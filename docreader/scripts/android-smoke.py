"""Verify normal APK install, document reading UI, settings persistence, and zero-residue uninstall."""

import re
import subprocess
import time
import xml.etree.ElementTree as ET

PACKAGE = "com.docreader.app"
ROOT = "/sdcard/window.xml"


def adb(*args, check=True):
    return subprocess.run(["adb", *args], text=True, capture_output=True, check=check)


def find_node(*, label=None, desc=None, resource=None, timeout=20):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if adb("shell", "uiautomator", "dump", ROOT, check=False).returncode == 0:
            xml = adb("shell", "cat", ROOT).stdout
            if xml.strip():
                for node in ET.fromstring(xml).iter("node"):
                    if label is not None and node.get("text") == label:
                        return node
                    if desc is not None and node.get("content-desc") == desc:
                        return node
                    if resource is not None and node.get("resource-id") == f"{PACKAGE}:id/{resource}":
                        return node
        time.sleep(0.4)
    raise AssertionError(f"Missing UI element {label or desc or resource}")


def bounds(node):
    return tuple(map(int, re.findall(r"\d+", node.attrib["bounds"])))


def tap(**kwargs):
    x1, y1, x2, y2 = bounds(find_node(**kwargs))
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))


print(adb("install", "docreader/app/build/outputs/apk/debug/DocReader.apk").stdout.strip(), flush=True)
try:
    adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.ui.MainActivity")
    find_node(label="打开本地文档")
    tap(label="查看使用指南")
    find_node(label="轻阅文档 · 使用指南.md")
    find_node(resource="webView")

    # Open reading settings and switch to sepia theme
    tap(desc="阅读设置")
    tap(label="护眼")
    tap(label="应用")

    # Verify private preferences were created inside sandbox only
    prefs = adb("shell", "run-as", PACKAGE, "ls", "shared_prefs").stdout
    assert "doc_reader_prefs.xml" in prefs, f"Unexpected shared_prefs: {prefs}"

    # Verify no external storage folders were created
    for directory in ("data", "media", "obb"):
        res = adb("shell", "test", "!", "-e", f"/sdcard/Android/{directory}/{PACKAGE}", check=False)
        assert res.returncode == 0, f"Unexpected external dir /sdcard/Android/{directory}/{PACKAGE}"
finally:
    adb("shell", "rm", "-f", ROOT)
    print(adb("uninstall", PACKAGE).stdout.strip(), flush=True)

assert PACKAGE not in adb("shell", "pm", "list", "packages", PACKAGE).stdout
assert adb("shell", "run-as", PACKAGE, "ls", check=False).returncode != 0
for directory in ("data", "media", "obb"):
    adb("shell", "test", "!", "-e", f"/sdcard/Android/{directory}/{PACKAGE}")
print("Install, built-in guide reading, settings, and zero-residue uninstall passed.", flush=True)
