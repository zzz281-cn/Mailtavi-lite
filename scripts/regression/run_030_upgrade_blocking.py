"""Automated UI test for Item 6: In-app upgrade blocking via Settings -> About -> Select local APK.

Uses app-debug.apk (versionCode=3, signed with Android Debug key) and 4 fixture APKs pushed
to /sdcard/Download/ inside the disposable -read-only emulator-5580 overlay.
"""
import json
import os
import re
import subprocess
import time
import xml.etree.ElementTree as ET

ADB = os.path.join(os.environ["LOCALAPPDATA"], "Android", "Sdk", "platform-tools", "adb.exe")
SERIAL = "emulator-5580"
REPO_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
SHOT_DIR = os.path.join(REPO_ROOT, "docs", "screenshots", "0.3.0")
os.makedirs(SHOT_DIR, exist_ok=True)
DUMP_XML = os.path.join(os.environ.get("TEMP", "."), "zmail_upd_ui.xml")
PKG = "com.zmail.app"
ACT = "com.zmail.app/com.zmail.MainActivity"

CASES = [
    ("same_signer_lower_vc2.apk", "06_reject_lower_vc2.png", ["较低", "降级"]),
    ("diff_signer_higher_vc4.apk", "06_reject_diff_signer.png", ["签名", "不一致"]),
    ("wrong_pkg_vc4.apk", "06_reject_wrong_pkg.png", ["不属于", "不匹配", "包名"]),
    ("corrupt_file.apk", "06_reject_corrupt.png", ["无法识别", "损坏", "签名无效"]),
]

def adb(*args, check=True):
    r = subprocess.run([ADB, "-s", SERIAL] + list(args), capture_output=True, text=True, encoding="utf-8", errors="replace")
    if check and r.returncode != 0:
        raise RuntimeError(f"adb {' '.join(args)} failed: {r.stderr.strip()}")
    return r.stdout

def dump_nodes():
    for _ in range(5):
        adb("shell", "rm", "-f", "/sdcard/zmail_upd.xml", check=False)
        out = adb("shell", "uiautomator", "dump", "/sdcard/zmail_upd.xml", check=False)
        if "dumped to" in out:
            if os.path.exists(DUMP_XML): os.remove(DUMP_XML)
            adb("pull", "/sdcard/zmail_upd.xml", DUMP_XML, check=False)
            if os.path.exists(DUMP_XML) and os.path.getsize(DUMP_XML) > 0:
                tree = ET.parse(DUMP_XML)
                nodes = []
                for el in tree.getroot().iter("node"):
                    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", el.attrib.get("bounds", ""))
                    if not m: continue
                    x1, y1, x2, y2 = map(int, m.groups())
                    nodes.append({
                        "text": el.attrib.get("text", ""),
                        "desc": el.attrib.get("content-desc", ""),
                        "cls": el.attrib.get("class", ""),
                        "bounds": (x1, y1, x2, y2),
                        "cx": (x1 + x2) // 2,
                        "cy": (y1 + y2) // 2,
                    })
                return nodes
        time.sleep(0.7)
    raise RuntimeError("uiautomator dump failed")

def find_node(nodes, *, exact_text=None, text_contains=None, desc_contains=None):
    for n in nodes:
        if exact_text is not None and n["text"] != exact_text: continue
        if text_contains is not None and text_contains not in n["text"]: continue
        if desc_contains is not None and desc_contains not in n["desc"]: continue
        return n
    return None

def tap(n, label=""):
    print(f"  TAP {label or n['text'] or n['desc']} @ ({n['cx']},{n['cy']})", flush=True)
    adb("shell", "input", "tap", str(n["cx"]), str(n["cy"]))

def shot(name):
    local = os.path.join(SHOT_DIR, name)
    adb("shell", "screencap", "-p", "/sdcard/zmail_upd_shot.png")
    adb("pull", "/sdcard/zmail_upd_shot.png", local)
    adb("shell", "rm", "-f", "/sdcard/zmail_upd_shot.png", check=False)
    print(f"  SHOT {name} ({os.path.getsize(local)} B)", flush=True)

def navigate_to_about():
    adb("shell", "am", "start", "-W", "-n", ACT)
    time.sleep(2.5)
    nodes = dump_nodes()
    allow = find_node(nodes, exact_text="Allow") or find_node(nodes, exact_text="允许") or find_node(nodes, exact_text="Don't allow")
    if allow:
        tap(allow, "perm"); time.sleep(1.0); nodes = dump_nodes()
    if find_node(nodes, exact_text="选择本地 APK"):
        return nodes
    stab = find_node(nodes, exact_text="设置")
    if stab:
        adb("shell", "input", "tap", str(stab["cx"]), str(stab["cy"] - 30))
        time.sleep(1.5)
    nodes = dump_nodes()
    about = find_node(nodes, text_contains="关于与升级")
    if about:
        tap(about, "关于与升级")
        time.sleep(1.2)
    return dump_nodes()

def pick_from_saf(filename):
    # Open SAF hamburger menu -> Downloads if file not immediately visible
    for attempt in range(4):
        nodes = dump_nodes()
        hit = find_node(nodes, text_contains=filename)
        if hit:
            tap(hit, filename)
            return True
        if attempt == 0:
            # Try opening roots drawer in DocumentsUI
            roots = find_node(nodes, desc_contains="Show roots") or find_node(nodes, desc_contains="显示根目录") or find_node(nodes, desc_contains="根目录")
            if roots:
                tap(roots, "Show roots")
                time.sleep(1.0)
                dnodes = dump_nodes()
                dl = find_node(dnodes, exact_text="Downloads") or find_node(dnodes, exact_text="下载")
                if dl:
                    tap(dl, dl["text"])
                    time.sleep(1.2)
                    continue
        # Scroll down inside DocumentsUI
        adb("shell", "input", "swipe", "540", "1700", "540", "700", "350")
        time.sleep(0.9)
    return False

def main():
    out = {}
    navigate_to_about()
    for fname, shot_name, keywords in CASES:
        print(f"\n=== UPGRADE CASE: {fname} ===", flush=True)
        nodes = dump_nodes()
        if not find_node(nodes, exact_text="选择本地 APK"):
            nodes = navigate_to_about()
        btn = find_node(nodes, exact_text="选择本地 APK")
        if not btn:
            raise RuntimeError("Cannot find 选择本地 APK button")
        tap(btn, "选择本地 APK")
        time.sleep(1.5)
        picked = pick_from_saf(fname)
        if not picked:
            print(f"  WARN: Could not locate {fname} in SAF picker", flush=True)
            shot(shot_name)
            adb("shell", "input", "keyevent", "4")
            out[fname] = {"picked": False, "passed": False}
            continue
        time.sleep(2.5)
        rnodes = dump_nodes()
        texts = [n["text"] for n in rnodes if n["text"].strip()]
        shot(shot_name)
        matched_msg = next((t for t in texts if any(k in t for k in keywords)), None)
        no_install_btn = find_node(rnodes, text_contains="交给系统安装") is None
        out[fname] = {
            "picked": True,
            "rejection_message": matched_msg,
            "install_button_absent": no_install_btn,
            "visible_texts_sample": texts[:12],
            "passed": (matched_msg is not None) and no_install_btn,
        }
        print(f"  RESULT: {json.dumps(out[fname], ensure_ascii=False)}", flush=True)
        # Reset notice before next case
        rst = find_node(rnodes, exact_text="返回版本信息")
        if rst:
            tap(rst, "返回版本信息")
            time.sleep(0.8)

    out_path = os.path.join(SHOT_DIR, "results_upgrade_blocking.json")
    with open(out_path, "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False, indent=2)
    print(f"\nSAVED {out_path}", flush=True)

if __name__ == "__main__":
    main()
