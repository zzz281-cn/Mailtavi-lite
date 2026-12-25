"""Targeted follow-up verification for Mailtavi lite 0.4.0 on isolated emulator-5580.

Preserves results_040_acceptance.json and writes results_040_supplement.json:
- ac04b_rotation_30s_cancel: 30s undo window survives Landscape->Portrait rotation and cancels with SMTP DATA == 0.
- ac07b_backoff_manual_drain_blocked: 451 backoff blocks immediate manual '处理待发队列' within <10s and delivers once after ~15s.
- ac09_2x_undo_and_maintenance: clean 2.0x screenshots (filling fields at 1.0x first) for Undo Countdown & Maintenance Outbox.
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
DUMP_XML = os.path.join(os.environ.get("TEMP", "."), "zmail_040_supp_ui.xml")
CTRL_URL = "http://127.0.0.1:21080"
PKG = "com.zmail.app"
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
    adb("shell", "screencap", "-p", "/sdcard/zmail_040s.png")
    adb("pull", "/sdcard/zmail_040s.png", local)
    adb("shell", "rm", "-f", "/sdcard/zmail_040s.png", check=False)
    print(f"SHOT {name} ({os.path.getsize(local)} B)", flush=True)


def dump_nodes():
    for attempt in range(8):
        adb("shell", "rm", "-f", "/sdcard/zmail_040s.xml", check=False)
        flag = ["--compressed"] if attempt >= 3 else []
        out = adb("shell", "uiautomator", "dump", *flag, "/sdcard/zmail_040s.xml", check=False)
        if "dumped to" in out:
            if os.path.exists(DUMP_XML):
                os.remove(DUMP_XML)
            adb("pull", "/sdcard/zmail_040s.xml", DUMP_XML, check=False)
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
    time.sleep(0.8)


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
            time.sleep(1.1)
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


def launch_app():
    adb("shell", "am", "start", "-W", "-n", ACT)
    time.sleep(2.2)
    ns = dump_nodes()
    al = find(ns, text="Allow") or find(ns, text="允许") or find(ns, text="Don't allow")
    if al:
        tap(al, "perm")
        time.sleep(0.8)


def set_undo_window(label):
    ns = nav("设置", lambda x: is_settings_home(x) or find(x, text="发送前撤销窗口") is not None)
    if find(ns, text="发送前撤销窗口") is None:
        row = find(ns, text="写信与发送")
        if row:
            tap(row, "写信与发送")
            wait_for(lambda x: find(x, text="发送前撤销窗口"), timeout=8, desc="ComposingSettings")
    btn = find(dump_nodes(), text=label)
    if btn:
        tap(btn, f"undo={label}")
        time.sleep(0.5)
    back()


def import_alice():
    ns = nav("账号库", is_accounts)
    if find(ns, has="alice@example.invalid"):
        return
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


def open_composer_fill(to_val, subj_val, body_val):
    ns = nav("收件箱", is_inbox)
    tap(find(ns, desc="写邮件"), "写邮件")
    _, ns = wait_for(lambda x: find(x, text="发送"), timeout=10, desc="Composer")
    time.sleep(0.4)
    edits = sorted([n for n in ns if "EditText" in n["cls"]], key=lambda e: e["cy"])
    tap(edits[0], "To"); time.sleep(0.2); type_ascii(to_val); time.sleep(0.2)
    tap(edits[1], "Subject"); time.sleep(0.2); type_ascii(subj_val); time.sleep(0.2)
    tap(edits[2], "Body"); time.sleep(0.2); type_ascii(body_val); time.sleep(0.2)
    back()
    time.sleep(0.4)
    return dump_nodes()


def discard_open_composer():
    for _ in range(3):
        ns = dump_nodes()
        if is_inbox(ns):
            return
        u = find(ns, text="撤销发送")
        if u:
            tap(u, "撤销发送")
            time.sleep(0.4)
            continue
        c = find(ns, desc="关闭")
        if c:
            tap(c, "关闭")
            time.sleep(0.5)
            d = find(dump_nodes(), text="放弃")
            if d:
                tap(d, "放弃")
                time.sleep(0.5)
            continue
        back()


def main():
    try:
        ctrl_post({"imap_mode": "ok", "smtp_mode": "ok", "reset_delivered": True})
        adb("shell", "settings", "put", "system", "font_scale", "1.0")
        adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
        adb("shell", "settings", "put", "system", "user_rotation", "0")
        launch_app()
        import_alice()

        # AC-04b: 30s undo window survives rotation & cancels cleanly
        print("\n=== AC-04b: 30s UNDO + ROTATION + CANCEL ===", flush=True)
        set_undo_window("30秒")
        ctrl_post({"smtp_mode": "ok", "reset_delivered": True})
        open_composer_fill("sink@example.invalid", "UNDO_ROT30_040", "Rotation 30s undo body 040")
        tap(find(dump_nodes(), text="发送"), "发送(30s)")
        hit, _ = wait_for(lambda x: find(x, text="撤销发送"), timeout=6, desc="30s countdown")
        adb("shell", "settings", "put", "system", "user_rotation", "1")
        time.sleep(1.5)
        lns = dump_nodes()
        land_active = find(lns, text="撤销发送") is not None and "秒后发送" in all_text(lns)
        shot("03b_undo_countdown_landscape_30s.png")
        adb("shell", "settings", "put", "system", "user_rotation", "0")
        time.sleep(1.5)
        pns = dump_nodes()
        port_active = find(pns, text="撤销发送") is not None and "秒后发送" in all_text(pns)
        ubtn = find(pns, text="撤销发送")
        if ubtn:
            tap(ubtn, "撤销发送(after rotation)")
        time.sleep(1.0)
        after_blob = all_text(dump_nodes())
        time.sleep(3.0)
        st4 = ctrl_get()
        results["ac04b_rotation_30s_cancel"] = {
            "started_countdown": hit is not None,
            "landscape_countdown_active": land_active,
            "portrait_countdown_still_active": port_active,
            "fields_preserved": {
                "to": "sink@example.invalid" in after_blob,
                "subject": "UNDO_ROT30_040" in after_blob,
                "body": "Rotation 30s undo body 040" in after_blob,
            },
            "smtp_data_count_after_cancel": st4["smtp_data_count"],
            "passed": (
                hit is not None
                and land_active
                and port_active
                and st4["smtp_data_count"] == 0
                and "sink@example.invalid" in after_blob
                and "UNDO_ROT30_040" in after_blob
                and "Rotation 30s undo body 040" in after_blob
            ),
        }
        print("AC-04b:", json.dumps(results["ac04b_rotation_30s_cancel"], ensure_ascii=False), flush=True)

        # AC-09a: Clean 2.0x undo countdown screenshot (fields filled at 1.0x FIRST!)
        print("\n=== AC-09a: CLEAN 2.0x UNDO COUNTDOWN SCREENSHOT ===", flush=True)
        adb("shell", "settings", "put", "system", "font_scale", "2.0")
        time.sleep(1.8)
        send_btn = find(dump_nodes(), text="发送")
        if send_btn:
            tap(send_btn, "发送(2.0x 30s)")
            hit2x, uns2x = wait_for(lambda x: find(x, text="撤销发送"), timeout=8, desc="2.0x undo card")
            time.sleep(0.5)
            shot("06_undo_countdown_2.0x.png")
            blob2x = all_text(dump_nodes())
            has_both = ("撤销发送" in blob2x) and ("立即发送" in blob2x) and ("秒后发送" in blob2x)
            if hit2x:
                tap(find(dump_nodes(), text="撤销发送") or hit2x, "撤销发送(2.0x)")
            time.sleep(0.5)
        else:
            has_both = False
            hit2x = None
        adb("shell", "settings", "put", "system", "font_scale", "1.0")
        time.sleep(1.2)
        discard_open_composer()
        results["ac09a_undo_countdown_2x"] = {
            "countdown_shown": hit2x is not None,
            "all_controls_present": has_both,
            "screenshot": "06_undo_countdown_2.0x.png",
            "passed": hit2x is not None and has_both,
        }
        print("AC-09a:", json.dumps(results["ac09a_undo_countdown_2x"], ensure_ascii=False), flush=True)

        # AC-07b + AC-09b: 451 blocks manual drain within <10s, capture crisp 2.0x Maintenance Outbox, then delivers once!
        print("\n=== AC-07b + AC-09b: 451 BACKOFF BLOCKS DRAIN + 2.0x MAINTENANCE ===", flush=True)
        set_undo_window("关闭")
        ctrl_post({"smtp_mode": "temp_fail_451_once", "reset_delivered": True})
        t0 = time.monotonic()
        open_composer_fill("sink@example.invalid", "BACKOFF_2X_040", "Backoff 2x check body 040")
        tap(find(dump_nodes(), text="发送"), "发送(451_once)")
        time.sleep(1.8)
        mns = nav("维护", is_maint)
        otab = find(mns, has="发件")
        if otab:
            tap(otab, otab["text"])
            time.sleep(0.5)
        mns = dump_nodes()
        drain = find(mns, text="处理待发队列")
        if drain:
            tap(drain, "处理待发队列(early)")
            time.sleep(1.0)
        elapsed_after_drain = round(time.monotonic() - t0, 2)
        st_early = ctrl_get()

        # Switch to 2.0x and screenshot Maintenance Outbox while item is still backed off!
        adb("shell", "settings", "put", "system", "font_scale", "2.0")
        time.sleep(1.5)
        mns2x = dump_nodes()
        otab2 = find(mns2x, has="发件")
        if otab2 and "下次尝试" not in all_text(mns2x):
            tap(otab2, otab2["text"])
            time.sleep(0.6)
        mblob2x = all_text(dump_nodes())
        shot("07_maintenance_2.0x.png")
        adb("shell", "settings", "put", "system", "font_scale", "1.0")
        time.sleep(1.0)

        # Wait until after 15s backoff window so wakeup delivers exactly once
        rem = max(0.0, 22.0 - (time.monotonic() - t0))
        if rem > 0:
            time.sleep(rem)
        st_final = ctrl_get()
        final_subjs = [d["subject"] for d in st_final["delivered"]]

        results["ac07b_backoff_manual_drain_blocked"] = {
            "elapsed_after_manual_drain_sec": elapsed_after_drain,
            "smtp_data_count_after_manual_drain": st_early["smtp_data_count"],
            "temp_fail_sent": st_early["smtp_temp_fail_sent"],
            "blocked_before_15s": (elapsed_after_drain < 15.0) and (st_early["smtp_data_count"] == 1) and (len(st_early["delivered"]) == 0),
            "final_smtp_data_count": st_final["smtp_data_count"],
            "final_delivered_subjects": final_subjs,
            "passed": (
                st_early["smtp_temp_fail_sent"]
                and elapsed_after_drain < 15.0
                and st_early["smtp_data_count"] == 1
                and len(st_early["delivered"]) == 0
                and final_subjs.count("BACKOFF_2X_040") == 1
                and st_final["smtp_data_count"] == 2
            ),
        }
        results["ac09b_maintenance_2x"] = {
            "shows_next_retry": "下次尝试" in mblob2x,
            "shows_failure_reason": "失败原因" in mblob2x,
            "screenshot": "07_maintenance_2.0x.png",
            "passed": "下次尝试" in mblob2x and "失败原因" in mblob2x,
        }
        print("AC-07b:", json.dumps(results["ac07b_backoff_manual_drain_blocked"], ensure_ascii=False), flush=True)
        print("AC-09b:", json.dumps(results["ac09b_maintenance_2x"], ensure_ascii=False), flush=True)

        set_undo_window("5秒")
    finally:
        adb("shell", "settings", "put", "system", "font_scale", "1.0", check=False)
        adb("shell", "settings", "put", "system", "user_rotation", "0", check=False)
        out_path = os.path.join(SHOT_DIR, "results_040_supplement.json")
        with open(out_path, "w", encoding="utf-8") as f:
            json.dump(results, f, ensure_ascii=False, indent=2)
        print(f"\nSAVED {out_path}", flush=True)


if __name__ == "__main__":
    main()
