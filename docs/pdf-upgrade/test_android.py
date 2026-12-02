"""Smoke-test the PDF reader in its dedicated Android 35 emulator."""
from pathlib import Path
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

from PIL import Image, ImageDraw

serial, out = sys.argv[1:]
if serial != "emulator-5586":
    raise SystemExit("Use the isolated PDF test emulator on port 5586")
out = Path(out)
out.mkdir(parents=True, exist_ok=True)
package = "com.gujiu.pdf"


def adb(*args):
    return subprocess.check_output(["adb", "-s", serial, *args])


def sh(*args):
    return adb("shell", *args)


def tree():
    sh("uiautomator", "dump", "/sdcard/pdf-fixture-ui.xml")
    return ET.fromstring(sh("cat", "/sdcard/pdf-fixture-ui.xml").strip())


def node(key, attribute="resource-id"):
    for _ in range(8):
        view = tree()
        for item in view.iter("node"):
            if item.attrib.get(attribute) == key:
                return item
        time.sleep(.6)
    raise AssertionError(f"Missing view {key}")


def tap(key, attribute="resource-id"):
    item = node(key, attribute)
    coords = list(map(int, re.findall(r"\d+", item.attrib["bounds"])))
    sh("input", "tap", str((coords[0] + coords[2]) // 2), str((coords[1] + coords[3]) // 2))


def vid(name):
    return f"{package}:id/{name}"


def shot(name):
    (out / f"{name}.png").write_bytes(adb("exec-out", "screencap", "-p"))


sh("cmd", "connectivity", "airplane-mode", "enable")
sh("svc", "wifi", "disable")
sh("svc", "data", "disable")
assert sh("settings", "get", "global", "airplane_mode_on").strip() == b"1"
sh("am", "force-stop", package)
folder = f"/sdcard/Android/data/{package}/files/PDF"
sh("rm", "-f", f"{folder}/Synthetic.pdf", f"{folder}/Corrupt.pdf", f"{folder}/Synthetic.annotations.json")
sh("am", "start", "-n", f"{package}/.ui.MainActivity")
node(vid("login_button"))
shot("01-remote-signed-out")
tap(vid("login_button"))
tap(vid("login_button"))
node(vid("login_error"))
shot("02-login-input-error")
tap(vid("cancel_button"))
tap(vid("nav_settings"))
node(vid("server_input"))
shot("03-settings")
tap(vid("save_button"))
tap(vid("nav_library"))
node(vid("status_text"))
assert node(vid("upload_button")).attrib["enabled"] == "false"
shot("04-local-empty")
pdf = out / "Synthetic.pdf"
paper = Image.new("RGB", (480, 640), "white")
drawing = ImageDraw.Draw(paper)
drawing.text((42, 52), "SYNTHETIC PDF READER FIXTURE", fill="black")
drawing.rectangle((42, 100, 430, 300), outline="#126454", width=3)
paper.save(pdf, "PDF", save_all=True, append_images=[paper.copy()])
sh("mkdir", "-p", folder)
adb("push", str(pdf), f"{folder}/Synthetic.pdf")
tap(vid("refresh_button"))
node("Synthetic.pdf", "text")
shot("05-local-files")
tap("Synthetic.pdf", "text")
for item in tree().iter("node"):
    if item.attrib.get("resource-id") == "android:id/ok":
        tap("android:id/ok")
        break
node(vid("tools_button"))
shot("06-reader")
tap(vid("tools_button"))
node(vid("tool_pen"))
shot("07-reader-tools")
tap(vid("tool_pen"))
tap(vid("color_button"))
shot("08-reader-color")
sh("input", "keyevent", "4")
tap(vid("width_button"))
shot("09-reader-width")
sh("input", "keyevent", "4")
tap(vid("tool_pen"))
sh("input", "swipe", "103", "263", "177", "319", "350")
panel = node(vid("tool_panel"))
left, top, right, bottom = map(int, re.findall(r"\d+", panel.attrib["bounds"]))
y = str((top + bottom) // 2)
sh("input", "swipe", str(right - 28), y, str(left + 24), y, "400")
tap(vid("undo_button"))
tap(vid("redo_button"))
tap(vid("fit_page_button"))
tap(vid("back_button"))
tap(vid("action_button"))
tap("重命名", "text")
shot("10-rename-dialog")
tap("取消", "text")
tap(vid("action_button"))
tap("删除", "text")
shot("11-delete-dialog")
tap("取消", "text")
node("Synthetic.pdf", "text")
tap(vid("action_button"))
tap("删除", "text")
tap("android:id/button1")
node(vid("status_text"))
assert not sh("ls", folder).strip(), "Synthetic fixture was not removed"
corrupt = out / "Corrupt.pdf"
corrupt.write_bytes(b"synthetic malformed PDF")
adb("push", str(corrupt), f"{folder}/Corrupt.pdf")
tap(vid("refresh_button"))
tap("Corrupt.pdf", "text")
node(vid("reader_error"))
shot("12-corrupt-pdf")
tap(vid("reader_return"))
node("Corrupt.pdf", "text")
sh("rm", f"{folder}/Corrupt.pdf")
print("PASS PDF Android signed-out, login validation, settings, library, reader controls, rename dialog, delete cancel and confirm")
