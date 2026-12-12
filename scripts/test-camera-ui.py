"""在 CI 临时模拟器中通过系统界面操作真实 APK，验证预览、勾选、双存与回到取景。"""
import os
from pathlib import Path
import re
import subprocess
import time
from xml.etree import ElementTree

APP = "com.lulucamera.app.debug"


def adb(*args):
    return subprocess.check_output(["adb", *args], timeout=25)


def wait_for(label):
    for _ in range(6):
        time.sleep(1)
        path = "/sdcard/lulu.xml"
        out = adb("shell", "uiautomator", "dump", path)
        if b"ERROR" in out:
            continue
        xml = adb("exec-out", "cat", path)
        if not xml.startswith(b"<?xml"):
            continue
        Path("ui.xml").write_bytes(xml)
        for node in ElementTree.fromstring(xml).iter("node"):
            if node.get("package") == APP and label in (node.get("text"), node.get("content-desc")):
                return node
    raise AssertionError(f"界面未出现 {label}")


def tap(label):
    node = wait_for(label)
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.attrib["bounds"]))
    adb("shell", "input", "tap", str((x1+x2)//2), str((y1+y2)//2))


def main():
    if os.environ.get("GITHUB_ACTIONS") != "true" or not adb("get-serialno").startswith(b"emulator-"):
        raise RuntimeError("只允许使用 Actions 临时模拟器")
    # 测试快照由 CaptureGalleryTest 生成，源图为双人合成场景，无个人信息。
    wait_for("保存噜噜图")
    tap("同时保存噜噜图和原图")
    wait_for("保存两张")
    Path("preview.png").write_bytes(adb("exec-out", "screencap", "-p"))
    # 冷启动恢复刚才的替换图和勾选状态，再验证取消勾选及重新勾选。
    adb("shell", "am", "force-stop", APP)
    adb("shell", "am", "start", "-W", "-n", f"{APP}/com.lulucamera.app.MainActivity")
    wait_for("保存两张")
    tap("同时保存噜噜图和原图")
    wait_for("保存噜噜图")
    tap("同时保存噜噜图和原图")
    wait_for("保存两张")
    tap("原图")
    tap("保存两张")
    gallery = "/sdcard/Pictures/LuLuCamera"
    for _ in range(20):
        time.sleep(.5)
        names = adb("shell", "ls", gallery).decode().split()
        photos = [p for p in names if re.fullmatch(r"LuLuCamera_[0-9]+_[a-f0-9]{8}_(original|lulu)\.png", p)]
        if len(photos) == 2:
            break
    assert len(photos) == 2 and photos[0].rsplit("_", 1)[0] == photos[1].rsplit("_", 1)[0], photos
    capture = adb("shell", "run-as", APP, "ls", "files/captures").decode().strip()
    assert re.fullmatch(r"[0-9a-f-]{36}", capture), capture
    for path in photos:
        which = "original" if path.endswith("_original.png") else "instant"
        source = adb("exec-out", "run-as", APP, "cat", f"files/captures/{capture}/{which}.png")
        assert source.startswith(b"\x89PNG") and source == adb("exec-out", "cat", f"{gallery}/{path}")
        if which == "instant":
            Path("example.png").write_bytes(source)
    both = adb("exec-out", "run-as", APP, "cat", "files/example-both.png")
    assert both.startswith(b"\x89PNG") and both != Path("example.png").read_bytes()
    Path("example-both.png").write_bytes(both)
    for name in ("wave-a", "wave-b", "waist", "close", "hardware"):
        photo = Path(name + ".png").read_bytes()
        assert photo.startswith(b"\x89PNG")
    gpu = adb("exec-out", "run-as", APP, "cat", "files/gpu.txt").decode()
    assert gpu.startswith("mean_absolute_channel_error=")
    print(gpu)
    tap("重拍")
    wait_for("拍照")
    # 两个镜头均须完成模型推理，排除仅显示原图的降级模式。
    wait_for("已识别 0 人")
    tap("切到前置")
    wait_for("切到后置")
    wait_for("已识别 0 人")
    Path("camera.png").write_bytes(adb("exec-out", "screencap", "-p"))
    tap("拍照")
    wait_for("保存原图")
    tap("保存原图")
    for _ in range(20):
        time.sleep(.5)
        new_names = set(adb("shell", "ls", gallery).decode().split()) - set(photos)
        if new_names:
            break
    assert len(new_names) == 1 and new_names.pop().endswith("_original.png"), "原图应单独保存"
    print("::notice::已验证冷启动保留勾选、双存、文件一致性、重拍、前后摄像头与原图拍摄")


if __name__ == "__main__":
    main()
