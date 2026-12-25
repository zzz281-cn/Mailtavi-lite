"""Verify post-fix Outbox UNKNOWN sanitized message and anti-duplicate dialog on emulator-5580."""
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
SHOT_DIR = os.path.join(REPO_ROOT, "docs", "screenshots", "0.3.0")
DUMP_XML = os.path.join(os.environ.get("TEMP", "."), "zmail_unk_ui.xml")
CTRL_URL = "http://127.0.0.1:21080"
ACT = "com.zmail.app/com.zmail.MainActivity"

def adb(*args, check=True):
    r = subprocess.run([ADB, "-s", SERIAL] + list(args), capture_output=True, text=True, encoding="utf-8", errors="replace")
    if check and r.returncode != 0:
        raise RuntimeError(f"adb {' '.join(args)} failed: {r.stderr.strip()}")
    return r.stdout

def ctrl_get():
    with urllib.request.urlopen(CTRL_URL, timeout=5) as r:
        return json.loads(r.read().decode("utf-8"))

def ctrl_post(payload):
    data = json.dumps(payload).encode("utf-8")
    req = urllib.request.Request(CTRL_URL, data=data, method="POST", headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=5) as r:
        return json.loads(r.read().decode("utf-8"))

def shot(name):
    local = os.path.join(SHOT_DIR, name)
    adb("shell", "screencap", "-p", "/sdcard/zmail_unk.png")
    adb("pull", "/sdcard/zmail_unk.png", local)
    adb("shell", "rm", "-f", "/sdcard/zmail_unk.png", check=False)
    print(f"SHOT {name} ({os.path.getsize(local)} B)", flush=True)

def dump_nodes():
    for _ in range(6):
        adb("shell", "rm", "-f", "/sdcard/zmail_unk.xml", check=False)
        out = adb("shell", "uiautomator", "dump", "/sdcard/zmail_unk.xml", check=False)
        if "dumped to" in out:
            if os.path.exists(DUMP_XML): os.remove(DUMP_XML)
            adb("pull", "/sdcard/zmail_unk.xml", DUMP_XML, check=False)
            if os.path.exists(DUMP_XML) and os.path.getsize(DUMP_XML) > 0:
                nodes = []
                for el in ET.parse(DUMP_XML).getroot().iter("node"):
                    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", el.attrib.get("bounds", ""))
                    if not m: continue
                    x1, y1, x2, y2 = map(int, m.groups())
                    nodes.append({
                        "text": el.attrib.get("text", ""),
                        "desc": el.attrib.get("content-desc", ""),
                        "cls": el.attrib.get("class", ""),
                        "cx": (x1 + x2) // 2,
                        "cy": (y1 + y2) // 2,
                        "bounds": (x1, y1, x2, y2),
                    })
                return nodes
        time.sleep(0.5)
    raise RuntimeError("dump failed")

def find(ns, *, text=None, has=None, desc=None):
    for n in ns:
        if text is not None and n["text"] != text: continue
        if has is not None and has not in n["text"]: continue
        if desc is not None and n["desc"] != desc: continue
        return n
    return None

def all_text(ns):
    return " | ".join(f'{n["text"] or n["desc"]}' for n in ns if (n["text"] or n["desc"]).strip())

def tap(n, label=""):
    print(f"  TAP {label or n['text'] or n['desc']} @ ({n['cx']},{n['cy']})", flush=True)
    adb("shell", "input", "tap", str(n["cx"]), str(n["cy"]))

def type_ascii(s):
    adb("shell", "input", "text", s.replace(" ", "%s"))

def nav(tab, pred):
    for i in range(5):
        ns = dump_nodes()
        if pred(ns): return ns
        t = find(ns, text=tab)
        if t:
            adb("shell", "input", "tap", str(t["cx"]), str(max(t["cy"] - 24, 100) if i == 0 else t["cy"]))
            time.sleep(1.3)
        else:
            adb("shell", "input", "keyevent", "4", check=False)
            time.sleep(0.8)
    return dump_nodes()

def main():
    res = {}
    try:
        adb("shell", "am", "start", "-W", "-n", ACT)
        time.sleep(2.5)
        ns = dump_nodes()
        allow = find(ns, text="Allow") or find(ns, text="允许") or find(ns, text="Don't allow")
        if allow: tap(allow, "perm"); time.sleep(0.8)

        # Import alice as P0
        ns = nav("账号库", lambda x: find(x, desc="分组管理") is not None or find(x, has="还没有添加邮箱账号") is not None)
        if not find(ns, has="alice@example.invalid"):
            b = find(ns, text="批量导入")
            tap(b, "批量导入")
            time.sleep(1.2)
            ns = dump_nodes()
            box = max([n for n in ns if "EditText" in n["cls"]], key=lambda n: n["bounds"][3] - n["bounds"][1])
            tap(box, "paste_box"); time.sleep(0.3)
            type_ascii("alice@example.invalid----demo-pass----127.0.0.1----21143----127.0.0.1----21025")
            time.sleep(0.4); adb("shell", "input", "keyevent", "4", check=False); time.sleep(0.6)
            ns = dump_nodes()
            p0 = find(ns, text="P0 主力")
            if p0: tap(p0, "P0 主力"); time.sleep(0.3); ns = dump_nodes()
            tap(find(ns, has="开始导入"), "开始导入")
            time.sleep(2.5)

        # Set SMTP fault mode (IMAP stays ok so alice stays ACTIVE!)
        ctrl_post({"imap_mode": "ok", "smtp_mode": "drop_after_data_dot", "reset_delivered": True})

        ns = nav("收件箱", lambda x: find(x, has="主力收件箱") is not None and find(x, desc="写邮件") is not None)
        tap(find(ns, desc="写邮件"), "写邮件")
        time.sleep(1.2)
        ns = dump_nodes()
        edits = sorted([n for n in ns if "EditText" in n["cls"]], key=lambda e: e["cy"])
        tap(edits[0], "To"); time.sleep(0.25); type_ascii("sink@example.invalid"); time.sleep(0.25)
        tap(edits[1], "Subject"); time.sleep(0.25); type_ascii("FAULT_UNKNOWN_FIX"); time.sleep(0.25)
        tap(edits[2], "Body"); time.sleep(0.25); type_ascii("Sanitized unknown error test"); time.sleep(0.25)
        adb("shell", "input", "keyevent", "4", check=False); time.sleep(0.5)
        ns = dump_nodes()
        tap(find(ns, text="发送"), "发送")
        time.sleep(18.0)
        st_before = ctrl_get()

        ns = nav("维护", lambda x: find(x, has="维护与队列") is not None or find(x, has="发件与写回") is not None)
        otab = find(ns, has="发件")
        if otab: tap(otab, otab["text"]); time.sleep(1.0)
        # Scroll down so the red '再次发送…' button is cleanly above the bottom bar
        adb("shell", "input", "swipe", "540", "1750", "540", "700", "350")
        time.sleep(1.0)
        mns = dump_nodes()
        mblob = all_text(mns)
        shot("05_outbox_unknown_fixed.png")

        resend = find(mns, has="再次发送")
        anti_dup = False
        anti_dup_text = ""
        if resend:
            tap(resend, resend["text"])
            time.sleep(1.0)
            dns = dump_nodes()
            dblob = all_text(dns)
            anti_dup = "可能造成重复投递" in dblob
            anti_dup_text = dblob[:350]
            shot("05_outbox_unknown_confirm.png")
            cancel = find(dns, text="取消")
            if cancel: tap(cancel, "取消"); time.sleep(1.5)
        st_after = ctrl_get()
        res = {
            "smtp_data_count_after_18s": st_before["smtp_data_count"],
            "smtp_data_count_after_cancel": st_after["smtp_data_count"],
            "leaked_okio_fragment": ("limit=" in mblob) or ("content=" in mblob),
            "has_clean_reason": "连接提前断开" in mblob,
            "resend_button_found": resend is not None,
            "anti_duplicate_dialog_shown": anti_dup,
            "anti_duplicate_text": anti_dup_text,
            "outbox_sample": mblob[:400],
        }
        print("RESULT:", json.dumps(res, ensure_ascii=False), flush=True)
    finally:
        out_path = os.path.join(SHOT_DIR, "results_unknown_confirm.json")
        with open(out_path, "w", encoding="utf-8") as f:
            json.dump(res, f, ensure_ascii=False, indent=2)
        print(f"SAVED {out_path}", flush=True)

if __name__ == "__main__":
    main()
