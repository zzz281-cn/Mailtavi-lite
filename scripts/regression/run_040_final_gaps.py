"""Strict Gap-2 verification for Mailtavi lite 0.4.0 on isolated emulator-5580.

Does NOT modify any historical JSON/screenshot files and does NOT weaken assertions.
Writes docs/screenshots/0.4.0/results_040_final_gaps.json and:
- 07_maintenance_2.0x_backoff_card.png (live QUEUED 451 card at 2.0x showing header, drain btn, subject, 下次尝试, 失败原因)

Flow:
1. Pre-switch Maintenance -> Outbox check and set undo window = 关闭.
2. Arm mock smtp_mode=temp_fail_451_n with smtp_temp_fail_remaining=2 (1st 451 -> 15s backoff, 2nd 451 -> 30s backoff).
3. Send BACKOFF_GAP2_040; poll mock ctrl endpoint for exact monotonic timestamp t_451_1.
4. Immediately force-stop & restart app, navigate to Maintenance -> Outbox, tap 处理待发队列 BEFORE t_451_1 + 15s;
   verify smtp_data_count == 1 and delivered == 0 (restart + manual drain did NOT bypass backoff!).
5. Wait for 2nd 451 at monotonic t_451_2 (verify t_451_2 - t_451_1 >= 14.0s).
6. Now inside the 30s backoff window, set font_scale=2.0, scroll Maintenance Outbox to the live QUEUED card,
   capture 07_maintenance_2.0x_backoff_card.png, and strictly assert ALL of:
   - header_text_found == True and header_width_px > 200
   - drain_btn_visible == True
   - subject_visible == True
   - next_retry_visible == True
   - reason_visible == True
7. Restore font_scale=1.0, wait for final delivery at t_delivered (verify t_delivered - t_451_2 >= 28.0s,
   smtp_data_count == 3, delivered_subjects == ['BACKOFF_GAP2_040']).
8. Also attach parsed mock server log timestamps for independent verification.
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
DUMP_XML = os.path.join(os.environ.get("TEMP", "."), "zmail_040_gaps_ui.xml")
MOCK_LOG = os.path.join(os.environ.get("TEMP", "."), "zmail_mock_fault.log")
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
    adb("shell", "screencap", "-p", "/sdcard/zmail_040g.png")
    adb("pull", "/sdcard/zmail_040g.png", local)
    adb("shell", "rm", "-f", "/sdcard/zmail_040g.png", check=False)
    print(f"SHOT {name} ({os.path.getsize(local)} B)", flush=True)


def dump_nodes():
    for attempt in range(8):
        adb("shell", "rm", "-f", "/sdcard/zmail_040g.xml", check=False)
        flag = ["--compressed"] if attempt >= 3 else []
        out = adb("shell", "uiautomator", "dump", *flag, "/sdcard/zmail_040g.xml", check=False)
        if "dumped to" in out:
            if os.path.exists(DUMP_XML):
                os.remove(DUMP_XML)
            adb("pull", "/sdcard/zmail_040g.xml", DUMP_XML, check=False)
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
        time.sleep(0.4)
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
    time.sleep(0.6)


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
            time.sleep(0.9)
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


def launch_app(force_stop=False):
    if force_stop:
        adb("shell", "am", "force-stop", PKG)
        time.sleep(0.5)
    adb("shell", "am", "start", "-W", "-n", ACT)
    time.sleep(1.8)
    ns = dump_nodes()
    al = find(ns, text="Allow") or find(ns, text="允许") or find(ns, text="Don't allow")
    if al:
        tap(al, "perm")
        time.sleep(0.6)


def parse_mock_events():
    events = []
    if os.path.exists(MOCK_LOG):
        with open(MOCK_LOG, "r", encoding="utf-8", errors="replace") as f:
            for line in f:
                if "BACKOFF_GAP2_040" in line and ("451 temporary failure" in line or "DELIVERED" in line):
                    events.append(line.strip())
    return events


def main():
    try:
        ctrl_post({"imap_mode": "ok", "smtp_mode": "ok", "smtp_temp_fail_remaining": 0, "reset_delivered": True})
        adb("shell", "settings", "put", "system", "font_scale", "1.0")
        launch_app(force_stop=False)

        # Import fictional alice@example.invalid
        ns = nav("账号库", is_accounts)
        if not find(ns, has="alice@example.invalid"):
            tap(find(ns, text="批量导入"), "批量导入")
            _, ns = wait_for(lambda x: find(x, has="开始导入"), timeout=10, desc="BatchImport")
            box = max([n for n in ns if "EditText" in n["cls"]], key=lambda n: n["b"][3] - n["b"][1])
            tap(box, "paste_box"); time.sleep(0.25)
            type_ascii("alice@example.invalid----demo-pass----127.0.0.1----21143----127.0.0.1----21025")
            time.sleep(0.3); back(); time.sleep(0.4)
            ns = dump_nodes()
            p0 = find(ns, text="P0 主力")
            if p0:
                tap(p0, "P0 主力"); time.sleep(0.25); ns = dump_nodes()
            tap(find(ns, has="开始导入"), "开始导入")
            wait_for(lambda x: find(x, has="alice@example.invalid") if not find(x, has="批量导入账号") else None, timeout=15, desc="alice")
            time.sleep(0.6)

        # Set undo window = 关闭 for direct outbox backoff verification
        ns = nav("设置", lambda x: is_settings_home(x) or find(x, text="发送前撤销窗口") is not None)
        if find(ns, text="发送前撤销窗口") is None:
            tap(find(ns, text="写信与发送"), "写信与发送")
            wait_for(lambda x: find(x, text="发送前撤销窗口"), timeout=8, desc="ComposingSettings")
        tap(find(dump_nodes(), text="关闭"), "undo=关闭")
        time.sleep(0.35)
        back()

        # Pre-fill composer BEFORE arming 451
        ns = nav("收件箱", is_inbox)
        tap(find(ns, desc="写邮件"), "写邮件")
        _, ns = wait_for(lambda x: find(x, text="发送"), timeout=10, desc="Composer")
        time.sleep(0.3)
        edits = sorted([n for n in ns if "EditText" in n["cls"]], key=lambda e: e["cy"])
        tap(edits[0], "To"); time.sleep(0.2); type_ascii("sink@example.invalid"); time.sleep(0.2)
        tap(edits[1], "Subject"); time.sleep(0.2); type_ascii("BACKOFF_GAP2_040"); time.sleep(0.2)
        tap(edits[2], "Body"); time.sleep(0.2); type_ascii("Gap 2 strict 2x queued card and backoff check"); time.sleep(0.2)
        back()
        time.sleep(0.3)

        # Arm 2 consecutive 451s: 1st -> 15s backoff, 2nd -> 30s backoff, 3rd -> 250 OK!
        ctrl_post({"smtp_mode": "temp_fail_451_n", "smtp_temp_fail_remaining": 2, "reset_delivered": True})
        tap(find(dump_nodes(), text="发送"), "发送(451x2)")

        # Poll ctrl endpoint tightly to capture exact monotonic timestamp of 1st 451
        t_451_1 = None
        deadline = time.monotonic() + 12.0
        while time.monotonic() < deadline:
            st = ctrl_get()
            if st["smtp_data_count"] >= 1 and st["smtp_temp_fail_remaining"] == 1:
                t_451_1 = time.monotonic()
                break
            time.sleep(0.15)
        if t_451_1 is None:
            raise RuntimeError(f"1st 451 did not arrive: {ctrl_get()}")
        print(f"T_451_1 captured (count=1, remaining=1)", flush=True)

        # Force-stop & restart immediately, then try manual drain BEFORE 15s backoff expires!
        launch_app(force_stop=True)
        mns = nav("维护", is_maint)
        otab = find(mns, has="发件")
        if otab:
            tap(otab, otab["text"])
            time.sleep(0.4)
        mns = dump_nodes()
        drain = find(mns, text="处理待发队列")
        if drain:
            tap(drain, "处理待发队列(after restart, early)")
            time.sleep(0.5)
        elapsed_after_restart_drain = round(time.monotonic() - t_451_1, 2)
        st_early = ctrl_get()
        early_blocked = (elapsed_after_restart_drain < 15.0) and (st_early["smtp_data_count"] == 1) and (len(st_early["delivered"]) == 0)
        print(f"AFTER RESTART+DRAIN: elapsed={elapsed_after_restart_drain}s data={st_early['smtp_data_count']} delivered={len(st_early['delivered'])}", flush=True)

        # Switch to 2.0x NOW so Maintenance Outbox is already open and ready when 2nd 451 hits!
        adb("shell", "settings", "put", "system", "font_scale", "2.0")
        time.sleep(1.5)

        # Wait for 2nd 451 (gives a full 30-second backoff window!)
        t_451_2 = None
        deadline2 = t_451_1 + 28.0
        while time.monotonic() < deadline2:
            st = ctrl_get()
            if st["smtp_data_count"] >= 2 and st["smtp_temp_fail_remaining"] == 0:
                t_451_2 = time.monotonic()
                break
            time.sleep(0.2)
        if t_451_2 is None:
            raise RuntimeError(f"2nd 451 did not arrive: {ctrl_get()}")
        delta_1_to_2 = round(t_451_2 - t_451_1, 2)
        print(f"T_451_2 captured! delta_1_to_2={delta_1_to_2}s (expected ~15s)", flush=True)

        # Inside the 30s backoff window at 2.0x: ensure Outbox tab is open and scroll card fully into view!
        mns2 = dump_nodes()
        otab2 = find(mns2, has="发件")
        if otab2 and "发件箱队列" not in all_text(mns2):
            tap(otab2, otab2["text"])
            time.sleep(0.5)
        adb("shell", "input", "swipe", "540", "1750", "540", "450", "350")
        time.sleep(0.6)
        card_ns = dump_nodes()
        card_blob = all_text(card_ns)
        # If 下次尝试 or 失败原因 is just below fold, scroll slightly more
        if "下次尝试" not in card_blob or "失败原因" not in card_blob:
            adb("shell", "input", "swipe", "540", "1650", "540", "950", "300")
            time.sleep(0.6)
            card_ns = dump_nodes()
            card_blob = all_text(card_ns)

        shot("07_maintenance_2.0x_backoff_card.png")

        hdr_node = find(card_ns, text="发件箱队列")
        hdr_width = (hdr_node["b"][2] - hdr_node["b"][0]) if hdr_node else 0
        drain_btn = find(card_ns, text="处理待发队列")
        drain_vis = drain_btn is not None
        subj_vis = "BACKOFF_GAP2_040" in card_blob
        next_retry_vis = "下次尝试" in card_blob
        reason_vis = ("失败原因" in card_blob) and ("451" in card_blob)
        queued_badge_vis = "待发送" in card_blob

        # Also prove tapping 处理待发队列 at 2.0x inside 30s window STILL does not bypass backoff!
        early_2x_drain_elapsed = round(time.monotonic() - t_451_2, 2)
        if drain_btn:
            tap(drain_btn, "处理待发队列(2.0x early)")
            time.sleep(0.8)
        st_mid_2x = ctrl_get()
        second_backoff_blocked = (early_2x_drain_elapsed < 28.0) and (st_mid_2x["smtp_data_count"] == 2) and (len(st_mid_2x["delivered"]) == 0)

        # Wait for final delivery (after ~30s backoff)
        t_delivered = None
        deadline3 = t_451_2 + 45.0
        while time.monotonic() < deadline3:
            st = ctrl_get()
            if len(st["delivered"]) >= 1:
                t_delivered = time.monotonic()
                break
            time.sleep(0.25)
        st_final = ctrl_get()
        # Extra 4s watch to confirm no duplicate delivery
        time.sleep(4.0)
        st_after = ctrl_get()
        delta_2_to_delivered = round(t_delivered - t_451_2, 2) if t_delivered else None
        final_subjs = [d["subject"] for d in st_after["delivered"]]

        server_events = parse_mock_events()
        res = {
            "t_451_1_to_restart_drain_sec": elapsed_after_restart_drain,
            "data_count_after_restart_early_drain": st_early["smtp_data_count"],
            "early_restart_drain_blocked": early_blocked,
            "delta_451_1_to_451_2_sec": delta_1_to_2,
            "delta_451_2_to_2x_early_drain_sec": early_2x_drain_elapsed,
            "second_backoff_blocked_early_drain": second_backoff_blocked,
            "delta_451_2_to_delivered_sec": delta_2_to_delivered,
            "header_text_found": hdr_node is not None,
            "header_width_px": hdr_width,
            "drain_btn_visible": drain_vis,
            "subject_visible": subj_vis,
            "queued_badge_visible": queued_badge_vis,
            "next_retry_visible": next_retry_vis,
            "reason_visible": reason_vis,
            "final_smtp_data_count": st_after["smtp_data_count"],
            "final_delivered_subjects": final_subjs,
            "server_events": server_events,
            "passed": (
                early_blocked
                and delta_1_to_2 >= 14.0
                and second_backoff_blocked
                and delta_2_to_delivered is not None
                and delta_2_to_delivered >= 28.0
                and hdr_node is not None
                and hdr_width > 200
                and drain_vis
                and subj_vis
                and queued_badge_vis
                and next_retry_vis
                and reason_vis
                and st_after["smtp_data_count"] == 3
                and final_subjs == ["BACKOFF_GAP2_040"]
            ),
        }
        results["gap2_2x_queued_card_and_backoff"] = res
        print("GAP2_RESULT:", json.dumps(res, ensure_ascii=False, indent=2), flush=True)
    finally:
        adb("shell", "settings", "put", "system", "font_scale", "1.0", check=False)
        out_path = os.path.join(SHOT_DIR, "results_040_final_gaps.json")
        with open(out_path, "w", encoding="utf-8") as f:
            json.dump(results, f, ensure_ascii=False, indent=2)
        print(f"SAVED {out_path}", flush=True)


if __name__ == "__main__":
    main()
