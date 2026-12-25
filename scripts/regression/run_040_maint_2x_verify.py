"""Focused verification of 2.0x MaintenanceScreen header/cards & exact 451 backoff deadline on isolated emulator-5580.

Writes docs/screenshots/0.4.0/results_040_maint2x_fix.json and 07_maintenance_2.0x_fixed.png (plus 07_maintenance_2.0x_card.png scrolled).
Preserves earlier JSONs and screenshots untouched.
"""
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
SHOT_DIR = os.path.join(REPO_ROOT, "docs", "screenshots", "0.4.0")
os.makedirs(SHOT_DIR, exist_ok=True)
DUMP_XML = os.path.join(os.environ.get("TEMP", "."), "zmail_040_m2x_ui.xml")
CTRL_URL = "http://127.0.0.1:21080"
ACT = "com.zmail.app/com.zmail.MainActivity"

results = {}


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
    adb("shell", "screencap", "-p", "/sdcard/zmail_040m.png")
    adb("pull", "/sdcard/zmail_040m.png", local)
    adb("shell", "rm", "-f", "/sdcard/zmail_040m.png", check=False)
    print(f"SHOT {name} ({os.path.getsize(local)} B)", flush=True)


def dump_nodes():
    for attempt in range(8):
        adb("shell", "rm", "-f", "/sdcard/zmail_040m.xml", check=False)
        flag = ["--compressed"] if attempt >= 3 else []
        out = adb("shell", "uiautomator", "dump", *flag, "/sdcard/zmail_040m.xml", check=False)
        if "dumped to" in out:
            if os.path.exists(DUMP_XML):
                os.remove(DUMP_XML)
            adb("pull", "/sdcard/zmail_040m.xml", DUMP_XML, check=False)
            if os.path.exists(DUMP_XML) and os.path.getsize(DUMP_XML) > 0:
                ns = []
                for el in ET.parse(DUMP_XML).getroot().iter("node"):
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
        time.sleep(0.45)
    raise RuntimeError("uiautomator dump failed")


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


def all_text(ns):
    return " | ".join(f'{n["text"] or n["desc"]}' for n in ns if (n["text"] or n["desc"]).strip())


def tap(n, label=""):
    print(f"  TAP {label or n['text'] or n['desc']} @ ({n['cx']},{n['cy']})", flush=True)
    adb("shell", "input", "tap", str(n["cx"]), str(n["cy"]))


def back():
    adb("shell", "input", "keyevent", "4", check=False)
    time.sleep(0.7)


def type_ascii(s):
    adb("shell", "input", "text", s.replace(" ", "%s"))


def wait_for(pred, timeout=16, desc="cond"):
    deadline = time.time() + timeout
    last = []
    while time.time() < deadline:
        last = dump_nodes()
        hit = pred(last)
        if hit is not None:
            return hit, last
        time.sleep(0.35)
    print(f"  TIMEOUT({desc}): {all_text(last)[:350]}", flush=True)
    return None, last


def nav(tab, pred):
    for i in range(6):
        ns = dump_nodes()
        if pred(ns):
            return ns
        t = find(ns, text=tab)
        if t:
            adb("shell", "input", "tap", str(t["cx"]), str(max(t["cy"] - 24, 100) if i == 0 else t["cy"]))
            time.sleep(1.0)
        else:
            back()
    return dump_nodes()


def is_accounts(ns):
    return find(ns, desc="分组管理") is not None or find(ns, has="还没有添加邮箱账号") is not None


def is_inbox(ns):
    return find(ns, has="主力收件箱") is not None and find(ns, desc="写邮件") is not None


def is_maint(ns):
    return find(ns, has="维护与队列") is not None or find(ns, has="发件与写回") is not None


def is_settings_home(ns):
    return find(ns, text="写信与发送") is not None or find(ns, text="外观与阅读") is not None


def main():
    try:
        ctrl_post({"imap_mode": "ok", "smtp_mode": "ok", "reset_delivered": True})
        adb("shell", "settings", "put", "system", "font_scale", "1.0")
        adb("shell", "am", "start", "-W", "-n", ACT)
        time.sleep(2.2)
        ns = dump_nodes()
        al = find(ns, text="Allow") or find(ns, text="允许") or find(ns, text="Don't allow")
        if al:
            tap(al, "perm")
            time.sleep(0.8)

        # Import fictional alice@example.invalid
        ns = nav("账号库", is_accounts)
        if not find(ns, has="alice@example.invalid"):
            tap(find(ns, text="批量导入"), "批量导入")
            _, ns = wait_for(lambda x: find(x, has="开始导入"), timeout=10, desc="BatchImport")
            box = max([n for n in ns if "EditText" in n["cls"]], key=lambda n: n["b"][3] - n["b"][1])
            tap(box, "paste_box"); time.sleep(0.3)
            type_ascii("alice@example.invalid----demo-pass----127.0.0.1----21143----127.0.0.1----21025")
            time.sleep(0.4); back(); time.sleep(0.5)
            ns = dump_nodes()
            p0 = find(ns, text="P0 主力")
            if p0:
                tap(p0, "P0 主力"); time.sleep(0.3); ns = dump_nodes()
            tap(find(ns, has="开始导入"), "开始导入")
            wait_for(lambda x: find(x, has="alice@example.invalid") if not find(x, has="批量导入账号") else None, timeout=15, desc="alice")
            time.sleep(0.8)

        # Disable undo window for direct queue test
        ns = nav("设置", lambda x: is_settings_home(x) or find(x, text="发送前撤销窗口") is not None)
        if find(ns, text="发送前撤销窗口") is None:
            tap(find(ns, text="写信与发送"), "写信与发送")
            wait_for(lambda x: find(x, text="发送前撤销窗口"), timeout=8, desc="ComposingSettings")
        tap(find(dump_nodes(), text="关闭"), "undo=关闭")
        time.sleep(0.4)
        back()

        # Pre-navigate composer and fill BEFORE starting timer
        ns = nav("收件箱", is_inbox)
        tap(find(ns, desc="写邮件"), "写邮件")
        _, ns = wait_for(lambda x: find(x, text="发送"), timeout=10, desc="Composer")
        time.sleep(0.3)
        edits = sorted([n for n in ns if "EditText" in n["cls"]], key=lambda e: e["cy"])
        tap(edits[0], "To"); time.sleep(0.2); type_ascii("sink@example.invalid"); time.sleep(0.2)
        tap(edits[1], "Subject"); time.sleep(0.2); type_ascii("BACKOFF_FIX_040"); time.sleep(0.2)
        tap(edits[2], "Body"); time.sleep(0.2); type_ascii("Backoff 2x fixed check 040"); time.sleep(0.2)
        back()
        time.sleep(0.3)

        # Arm 451 fault and start timer RIGHT at send tap!
        ctrl_post({"smtp_mode": "temp_fail_451_once", "reset_delivered": True})
        t_send = time.monotonic()
        tap(find(dump_nodes(), text="发送"), "发送(451)")
        time.sleep(1.5)
        st_init = ctrl_get()

        # Navigate quickly to Maintenance -> Outbox and tap 处理待发队列 BEFORE 15s!
        mns = nav("维护", is_maint)
        otab = find(mns, has="发件")
        if otab:
            tap(otab, otab["text"])
            time.sleep(0.4)
        mns = dump_nodes()
        drain = find(mns, text="处理待发队列")
        if drain:
            tap(drain, "处理待发队列(early)")
            time.sleep(0.6)
        elapsed_after_drain = round(time.monotonic() - t_send, 2)
        st_early = ctrl_get()

        # Immediately bump to 2.0x and screenshot Maintenance Outbox (scrolled so header + card are center stage!)
        adb("shell", "settings", "put", "system", "font_scale", "2.0")
        time.sleep(1.5)
        mns2 = dump_nodes()
        otab2 = find(mns2, has="发件")
        if otab2 and "发件箱队列" not in all_text(mns2):
            tap(otab2, otab2["text"])
            time.sleep(0.5)
        adb("shell", "input", "swipe", "540", "1700", "540", "550", "350")
        time.sleep(0.6)
        card_ns = dump_nodes()
        card_blob = all_text(card_ns)
        shot("07_maintenance_2.0x_fixed.png")

        # Also check header & buttons explicitly visible without squishing
        hdr_node = find(card_ns, text="发件箱队列")
        hdr_width = (hdr_node["b"][2] - hdr_node["b"][0]) if hdr_node else 0
        drain_visible = find(card_ns, text="处理待发队列") is not None
        next_retry_visible = "下次尝试" in card_blob
        reason_visible = "失败原因" in card_blob

        adb("shell", "settings", "put", "system", "font_scale", "1.0")
        time.sleep(0.8)

        # Wait for scheduled retry delivery
        rem = max(0.0, 22.0 - (time.monotonic() - t_send))
        if rem > 0:
            time.sleep(rem)
        st_final = ctrl_get()
        final_subjs = [d["subject"] for d in st_final["delivered"]]

        results["maint_2x_fix_and_451_early_drain"] = {
            "init_temp_fail_sent": st_init["smtp_temp_fail_sent"],
            "elapsed_after_manual_drain_sec": elapsed_after_drain,
            "smtp_data_count_after_manual_drain": st_early["smtp_data_count"],
            "delivered_after_manual_drain": len(st_early["delivered"]),
            "backoff_blocked_early_drain": (
                st_init["smtp_temp_fail_sent"]
                and elapsed_after_drain < 15.0
                and st_early["smtp_data_count"] == 1
                and len(st_early["delivered"]) == 0
            ),
            "header_text_found": hdr_node is not None,
            "header_width_px": hdr_width,
            "drain_btn_visible": drain_visible,
            "next_retry_visible": next_retry_visible,
            "reason_visible": reason_visible,
            "final_smtp_data_count": st_final["smtp_data_count"],
            "final_delivered_subjects": final_subjs,
            "passed": (
                st_init["smtp_temp_fail_sent"]
                and elapsed_after_drain < 15.0
                and st_early["smtp_data_count"] == 1
                and len(st_early["delivered"]) == 0
                and hdr_node is not None
                and hdr_width > 200
                and drain_visible
                and next_retry_visible
                and reason_visible
                and st_final["smtp_data_count"] == 2
                and final_subjs.count("BACKOFF_FIX_040") == 1
            ),
        }
        print("RESULT:", json.dumps(results["maint_2x_fix_and_451_early_drain"], ensure_ascii=False), flush=True)
    finally:
        adb("shell", "settings", "put", "system", "font_scale", "1.0", check=False)
        out_path = os.path.join(SHOT_DIR, "results_040_maint2x_fix.json")
        with open(out_path, "w", encoding="utf-8") as f:
            json.dump(results, f, ensure_ascii=False, indent=2)
        print(f"SAVED {out_path}", flush=True)


if __name__ == "__main__":
    main()
