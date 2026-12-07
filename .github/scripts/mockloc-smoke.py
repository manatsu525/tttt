"""End-to-end check for the mock-location app on a real emulator.

Verifies the normal user path plus ADB authorisation:
  1. install APK
  2. grant mock_location app-op with ADB (the "hidden flag" path)
  3. launch and auto-start injection through intent extras
  4. assert the system location service really holds our mocked fix
  5. assert the UI shows the running state
  6. stop and assert the foreground service is gone
  7. uninstall and assert nothing is left behind
"""

import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PACKAGE = "io.manatsu.mockmap"
APK = "dist/MockMap.apk"

# 湖北省妇幼保健院街道口院区（武汉市洪山区武珞路745号）
LAT = 30.530500
LON = 114.346824
UI_XML = "/sdcard/mockmap-ui.xml"


def adb(*args, check=True):
    return subprocess.run(["adb", *args], text=True, capture_output=True, check=check)


def shell(*args, check=True):
    return adb("shell", *args, check=check)


def wait_for(fn, timeout=30, interval=1.0):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        value = fn()
        if value:
            return value
        time.sleep(interval)
    raise AssertionError("timed out waiting for condition")


def ui_texts():
    shell("uiautomator", "dump", UI_XML)
    xml = shell("cat", UI_XML).stdout
    return [node.get("text") or "" for node in ET.fromstring(xml).iter("node")]


def running_ui():
    texts = ui_texts()
    return texts if any("模拟中" in text for text in texts) else None


print(adb("install", "-r", APK).stdout.strip(), flush=True)
shell("pm", "grant", PACKAGE, "android.permission.ACCESS_FINE_LOCATION")
shell("pm", "grant", PACKAGE, "android.permission.POST_NOTIFICATIONS", check=False)

# 必须在开发者选项的“选择模拟位置信息应用”里可见：检查权限声明
package_dump = shell("dumpsys", "package", PACKAGE).stdout
permission_lines = [
    line.strip() for line in package_dump.splitlines() if "ACCESS_MOCK_LOCATION" in line
]
for line in permission_lines[:2]:
    print("manifest:", line, flush=True)
assert permission_lines, "ACCESS_MOCK_LOCATION is not declared, app will not be listed"

shell("appops", "set", PACKAGE, "android:mock_location", "allow")
appops = shell("appops", "get", PACKAGE, "android:mock_location").stdout.strip()
print("app-op:", appops.replace("\n", " "), flush=True)
assert "allow" in appops, appops

try:
    started = shell(
        "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity",
        "--ed", "lat", str(LAT), "--ed", "lon", str(LON), "--ez", "start", "true",
    )
    print([line for line in started.stdout.splitlines() if "Status:" in line], flush=True)

    def mocked_fix():
        dump = shell("dumpsys", "location").stdout
        hits = [
            line.strip()
            for line in dump.splitlines()
            if "mock" in line.lower() and f"{LAT:.4f}" in line
        ]
        return hits

    try:
        hits = wait_for(mocked_fix, timeout=40)
    except AssertionError:
        print("---- diagnostics ----", flush=True)
        services = shell("dumpsys", "activity", "services", PACKAGE, check=False).stdout
        print("services:", services[:2000], flush=True)
        location = shell("dumpsys", "location", check=False).stdout
        for line in location.splitlines():
            if "mock" in line.lower() or "gps" in line.lower():
                print("loc:", line.strip()[:300], flush=True)
        logs = shell(
            "logcat", "-d", "-v", "brief",
            "-s", "MockMap", "AndroidRuntime", "ActivityManager", check=False,
        ).stdout
        print("logcat:", logs[-6000:], flush=True)
        raise
    for line in hits[:3]:
        print("dumpsys location:", line, flush=True)

    texts = wait_for(lambda: running_ui())
    print("ui:", [t for t in texts if t][:8], flush=True)
    assert any("开始模拟" in t for t in texts), texts

    # Stop through the same intent the UI/notification uses.
    shell("am", "start", "-n", f"{PACKAGE}/.MainActivity", "--ez", "stop", "true")
    wait_for(
        lambda: "ServiceRecord" not in shell(
            "dumpsys", "activity", "services", PACKAGE
        ).stdout
    )
    print("service stopped", flush=True)
finally:
    shell("rm", "-f", UI_XML, check=False)
    print(adb("uninstall", PACKAGE).stdout.strip(), flush=True)

assert PACKAGE not in shell("pm", "list", "packages", PACKAGE).stdout
assert shell("run-as", PACKAGE, "ls", check=False).returncode != 0
ops = shell("appops", "get", PACKAGE, "android:mock_location", check=False)
assert ops.returncode != 0 or "No operations" in ops.stdout, ops.stdout

for directory in ("data", "media", "obb"):
    assert shell("test", "!", "-e", f"/sdcard/Android/{directory}/{PACKAGE}").returncode == 0
assert shell("test", "!", "-e", "/sdcard/osmdroid").returncode == 0
assert shell("test", "!", "-e", "/sdcard/mockmap-ui.xml").returncode == 0

print("Mock injection, stop, and zero-residue uninstall passed.", flush=True)
sys.exit(0)
