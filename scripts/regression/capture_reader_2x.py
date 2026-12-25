"""Capture loaded Reader screen at font_scale=2.0x on emulator-5580 with IMAP ok."""
import json
import os
import re
import subprocess
import time
import urllib.request
import xml.etree.ElementTree as ET

ADB = os.path.join(os.environ["LOCALAPPDATA"], "Android", "Sdk", "platform-tools", "adb.exe")
SERIAL = "emulator-5580"
REPO_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
SHOT = os.path.join(REPO_ROOT, "docs", "screenshots", "0.3.0", "04_reader_2.0x_v2.png")
XML = os.path.join(os.environ.get("TEMP", "."), "zmail_rdr2x.xml")


def adb(*a, check=True):
    r = subprocess.run([ADB, "-s", SERIAL] + list(a), capture_output=True, text=True, encoding="utf-8", errors="replace")
    if check and r.returncode != 0:
        raise RuntimeError(f"adb {' '.join(a)} failed: {r.stderr.strip()}")
    return r.stdout


def dump():
    for _ in range(6):
        adb("shell", "rm", "-f", "/sdcard/r.xml", check=False)
        if "dumped to" in adb("shell", "uiautomator", "dump", "/sdcard/r.xml", check=False):
            if os.path.exists(XML):
                os.remove(XML)
            adb("pull", "/sdcard/r.xml", XML, check=False)
            ns = []
            for el in ET.parse(XML).getroot().iter("node"):
                m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", el.attrib.get("bounds", ""))
                if not m:
                    continue
                x1, y1, x2, y2 = map(int, m.groups())
                ns.append({
                    "text": el.attrib.get("text", ""),
                    "desc": el.attrib.get("content-desc", ""),
                    "cls": el.attrib.get("class", ""),
                    "cx": (x1 + x2) // 2,
                    "cy": (y1 + y2) // 2,
                    "b": (x1, y1, x2, y2),
                })
            return ns
        time.sleep(0.5)
    raise RuntimeError("dump failed")


def find(ns, *, text=None, has=None, desc=None):
    for n in ns:
        if text is not None and n["text"] != text:
            continue
        if has is not None and has not in n["text"]:
            continue
        if desc is not None and n["desc"] != desc:
            continue
        return n
    return None


def tap(n):
    adb("shell", "input", "tap", str(n["cx"]), str(n["cy"]))


def main():
    urllib.request.urlopen(
        urllib.request.Request(
            "http://127.0.0.1:21080",
            data=json.dumps({"imap_mode": "ok", "smtp_mode": "ok"}).encode("utf-8"),
            method="POST",
            headers={"Content-Type": "application/json"},
        ),
        timeout=5,
    ).read()

    adb("shell", "am", "start", "-W", "-n", "com.zmail.app/com.zmail.MainActivity")
    time.sleep(2.5)
    ns = dump()
    al = find(ns, text="Allow") or find(ns, text="允许") or find(ns, text="Don't allow")
    if al:
        tap(al)
        time.sleep(0.8)
        ns = dump()

    tap(find(ns, text="账号库"))
    time.sleep(1.2)
    ns = dump()
    if not find(ns, has="alice@example.invalid"):
        tap(find(ns, text="批量导入"))
        time.sleep(1.2)
        ns = dump()
        box = max([n for n in ns if "EditText" in n["cls"]], key=lambda n: n["b"][3] - n["b"][1])
        tap(box)
        time.sleep(0.3)
        adb("shell", "input", "text", "alice@example.invalid----demo-pass----127.0.0.1----21143----127.0.0.1----21025")
        time.sleep(0.4)
        adb("shell", "input", "keyevent", "4")
        time.sleep(0.6)
        ns = dump()
        p0 = find(ns, text="P0 主力")
        if p0:
            tap(p0)
            time.sleep(0.3)
            ns = dump()
        tap(find(ns, has="开始导入"))
        time.sleep(2.5)
        ns = dump()

    inb = find(ns, text="收件箱")
    adb("shell", "input", "tap", str(inb["cx"]), str(inb["cy"] - 24))
    time.sleep(1.3)
    tap(find(dump(), desc="刷新"))
    time.sleep(3.5)

    adb("shell", "settings", "put", "system", "font_scale", "2.0")
    time.sleep(2.2)
    try:
        ns = dump()
        mail = find(ns, has="E2E 收信验收 030")
        if not mail:
            chip = find(ns, has="验证码")
            if chip:
                tap(chip)
                time.sleep(0.8)
            mail = find(dump(), has="E2E 收信验收 030")
        tap(mail)
        time.sleep(2.5)
        rns = dump()
        adb("shell", "screencap", "-p", "/sdcard/r.png")
        adb("pull", "/sdcard/r.png", SHOT)
        adb("shell", "rm", "-f", "/sdcard/r.png", check=False)
        blob = " | ".join(n["text"] or n["desc"] for n in rns if (n["text"] or n["desc"]).strip())
        print(json.dumps({
            "title_full": find(rns, text="邮件详情") is not None,
            "zoom_shown": "100%" in blob,
            "recipient_email": "alice@example.invalid" in blob,
            "reply_all": find(rns, text="全部回复") is not None,
            "sample": blob[:350],
        }, ensure_ascii=False))
    finally:
        adb("shell", "settings", "put", "system", "font_scale", "1.0")
        time.sleep(1.0)


if __name__ == "__main__":
    main()
