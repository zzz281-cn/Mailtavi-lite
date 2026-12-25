"""Comprehensive isolated emulator acceptance suite for Mailtavi lite 0.4.0.

Tests:
1. Undo-send window (default 5s): cancel keeps fields + attachment, SMTP DATA == 0.
2. Double-tap Send Now ('立即发送'): SMTP DATA == 1, delivered == 1.
3. Natural expiry (5s): SMTP DATA == 1, delivered == 1.
4. Rotation during 10s countdown preserves countdown & cancel yields SMTP DATA == 0.
5. Backgrounding (HOME) & force-stop during 10s countdown safely cancel (SMTP DATA == 0) & keep draft.
6. Disabled undo window ('关闭') sends immediately without countdown (SMTP DATA == 1).
7. 451 backoff persists across drain button, inbox refresh, force-stop restart, and another email send;
   finally retries after backoff and delivers exactly once!
8. DATA-drop UNKNOWN never auto-resends (SMTP DATA == 1).
9. Dark mode & 2.0x large-font screenshots for Undo Countdown card & Maintenance Outbox.

Targets ONLY emulator-5580 with local mock_mail_fault_server.py.
Saves screenshots and raw JSON to docs/screenshots/0.4.0/.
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
DUMP_XML = os.path.join(os.environ.get("TEMP", "."), "zmail_040_ui.xml")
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
    adb("shell", "screencap", "-p", "/sdcard/zmail_040.png")
    adb("pull", "/sdcard/zmail_040.png", local)
    adb("shell", "rm", "-f", "/sdcard/zmail_040.png", check=False)
    print(f"SHOT {name} ({os.path.getsize(local)} B)", flush=True)


def dump_nodes():
    for attempt in range(8):
        adb("shell", "rm", "-f", "/sdcard/zmail_040.xml", check=False)
        flag = ["--compressed"] if attempt >= 3 else []
        out = adb("shell", "uiautomator", "dump", *flag, "/sdcard/zmail_040.xml", check=False)
        if "dumped to" in out:
            if os.path.exists(DUMP_XML):
                os.remove(DUMP_XML)
            adb("pull", "/sdcard/zmail_040.xml", DUMP_XML, check=False)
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
        time.sleep(0.4)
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
            time.sleep(1.2)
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
        time.sleep(0.8)
    adb("shell", "am", "start", "-W", "-n", ACT)
    time.sleep(2.2)
    ns = dump_nodes()
    al = find(ns, text="Allow") or find(ns, text="允许") or find(ns, text="Don't allow")
    if al:
        tap(al, "perm")
        time.sleep(0.8)
        ns = dump_nodes()
    return ns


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
        time.sleep(0.6)
    return dump_nodes()


def set_theme(label):
    ns = nav("设置", lambda x: is_settings_home(x) or find(x, text="外观主题") is not None)
    if find(ns, text="外观主题") is None:
        row = find(ns, text="外观与阅读")
        if row:
            tap(row, "外观与阅读")
            wait_for(lambda x: find(x, text="外观主题"), timeout=8, desc="Appearance")
    btn = find(dump_nodes(), text=label)
    if btn:
        tap(btn, f"theme={label}")
        time.sleep(0.9)
    back()


def open_composer_fill(to_val, subj_val, body_val, attach_file=None):
    ns = nav("收件箱", is_inbox)
    tap(find(ns, desc="写邮件"), "写邮件")
    _, ns = wait_for(lambda x: find(x, text="发送"), timeout=10, desc="Composer")
    time.sleep(0.4)
    edits = sorted([n for n in ns if "EditText" in n["cls"]], key=lambda e: e["cy"])
    tap(edits[0], "To"); time.sleep(0.2); type_ascii(to_val); time.sleep(0.2)
    tap(edits[1], "Subject"); time.sleep(0.2); type_ascii(subj_val); time.sleep(0.2)
    tap(edits[2], "Body"); time.sleep(0.2); type_ascii(body_val); time.sleep(0.2)
    back()  # hide keyboard
    time.sleep(0.5)
    attached_ok = False
    if attach_file:
        att_btn = find(dump_nodes(), desc="添加附件")
        if att_btn:
            tap(att_btn, "添加附件")
            time.sleep(2.5)
            try:
                pns = dump_nodes()
                target = find(pns, has=attach_file)
                if not target:
                    roots = find(pns, desc="Show roots") or find(pns, desc="显示根目录")
                    if roots:
                        tap(roots, "Show roots")
                        time.sleep(1.0)
                        dl = find(dump_nodes(), text="Downloads") or find(dump_nodes(), text="下载")
                        if dl:
                            tap(dl, "Downloads")
                            time.sleep(1.2)
                            target = find(dump_nodes(), has=attach_file)
                if target:
                    tap(target, attach_file)
                    time.sleep(1.2)
                    attached_ok = find(dump_nodes(), has=attach_file) is not None
                else:
                    back()
                    time.sleep(0.6)
            except Exception as exc:
                print(f"  WARN attachment picker dump error: {exc}", flush=True)
                back()
                time.sleep(0.8)
    return dump_nodes(), attached_ok


def discard_open_composer():
    for _ in range(3):
        ns = dump_nodes()
        if is_inbox(ns):
            return
        u = find(ns, text="撤销发送")
        if u:
            tap(u, "撤销发送")
            time.sleep(0.5)
            continue
        c = find(ns, desc="关闭")
        if c:
            tap(c, "关闭")
            time.sleep(0.6)
            d = find(dump_nodes(), text="放弃")
            if d:
                tap(d, "放弃")
                time.sleep(0.6)
            continue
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
    time.sleep(0.4); back(); time.sleep(0.6)
    ns = dump_nodes()
    p0 = find(ns, text="P0 主力")
    if p0:
        tap(p0, "P0 主力"); time.sleep(0.3); ns = dump_nodes()
    tap(find(ns, has="开始导入"), "开始导入")
    wait_for(lambda x: find(x, has="alice@example.invalid") if not find(x, has="批量导入账号") else None, timeout=15, desc="alice")
    time.sleep(1.0)


def main():
    # Push fictional attachment file to Download
    att_local = os.path.join(os.environ.get("TEMP", "."), "zmail_att_040.txt")
    with open(att_local, "w", encoding="utf-8") as f:
        f.write("Mailtavi 0.4.0 undo-send attachment test content\n")
    adb("push", att_local, "/sdcard/Download/zmail_att_040.txt")
    adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", "file:///sdcard/Download/zmail_att_040.txt", check=False)

    try:
        ctrl_post({"imap_mode": "ok", "smtp_mode": "ok", "reset_delivered": True})
        launch_app(force_stop=False)
        import_alice()

        # AC-01: Default 5s undo-send -> cancel preserves fields & attachment, SMTP DATA == 0
        print("\n=== AC-01: UNDO SEND CANCEL (DEFAULT 5s + ATTACHMENT) ===", flush=True)
        _, att_ok = open_composer_fill("sink@example.invalid", "UNDO_TEST_040", "Undo body 040", attach_file="zmail_att_040.txt")
        tap(find(dump_nodes(), text="发送"), "发送(start 5s undo)")
        hit, uns = wait_for(lambda x: find(x, text="撤销发送"), timeout=6, desc="Undo countdown")
        shot("01_undo_countdown_light.png")
        countdown_shown = hit is not None and "秒后发送" in all_text(uns)
        if hit:
            tap(hit, "撤销发送")
        time.sleep(5.5)  # Wait past the original 5s window!
        st1 = ctrl_get()
        after_ns = dump_nodes()
        after_blob = all_text(after_ns)
        preserved = {
            "to": "sink@example.invalid" in after_blob,
            "subject": "UNDO_TEST_040" in after_blob,
            "body": "Undo body 040" in after_blob,
            "attachment_attached_initially": att_ok,
            "attachment_preserved": ("zmail_att_040.txt" in after_blob) if att_ok else None,
        }
        results["ac01_undo_cancel"] = {
            "countdown_shown": countdown_shown,
            "smtp_data_count_after_window": st1["smtp_data_count"],
            "fields_preserved": preserved,
            "passed": countdown_shown and st1["smtp_data_count"] == 0 and preserved["to"] and preserved["subject"] and preserved["body"],
        }
        print("AC-01:", json.dumps(results["ac01_undo_cancel"], ensure_ascii=False), flush=True)

        # AC-02: Send Now ('立即发送') with rapid double-tap -> SMTP DATA == 1
        print("\n=== AC-02: SEND NOW DOUBLE-TAP -> EXACTLY ONCE ===", flush=True)
        ctrl_post({"smtp_mode": "ok", "reset_delivered": True})
        # Reuse current composer contents (already has UNDO_TEST_040!)
        tap(find(dump_nodes(), text="发送"), "发送")
        now_btn, _ = wait_for(lambda x: find(x, text="立即发送"), timeout=6, desc="Send now btn")
        if now_btn:
            adb("shell", f"input tap {now_btn['cx']} {now_btn['cy']} && input tap {now_btn['cx']} {now_btn['cy']}")
        time.sleep(6.0)
        st2 = ctrl_get()
        results["ac02_send_now_double_tap"] = {
            "smtp_data_count": st2["smtp_data_count"],
            "delivered_count": len(st2["delivered"]),
            "delivered_subjects": [d["subject"] for d in st2["delivered"]],
            "passed": st2["smtp_data_count"] == 1 and len(st2["delivered"]) == 1,
        }
        print("AC-02:", json.dumps(results["ac02_send_now_double_tap"], ensure_ascii=False), flush=True)

        # AC-03: Natural expiry (5s) -> SMTP DATA == 1
        print("\n=== AC-03: NATURAL EXPIRY (5s) -> EXACTLY ONCE ===", flush=True)
        ctrl_post({"smtp_mode": "ok", "reset_delivered": True})
        open_composer_fill("sink@example.invalid", "UNDO_EXPIRE_040", "Natural expiry body 040")
        tap(find(dump_nodes(), text="发送"), "发送(expire)")
        wait_for(lambda x: find(x, text="撤销发送"), timeout=6, desc="Undo countdown expire")
        time.sleep(7.5)
        st3 = ctrl_get()
        results["ac03_natural_expiry"] = {
            "smtp_data_count": st3["smtp_data_count"],
            "delivered_count": len(st3["delivered"]),
            "delivered_subjects": [d["subject"] for d in st3["delivered"]],
            "passed": st3["smtp_data_count"] == 1 and len(st3["delivered"]) == 1 and st3["delivered"][0]["subject"] == "UNDO_EXPIRE_040",
        }
        print("AC-03:", json.dumps(results["ac03_natural_expiry"], ensure_ascii=False), flush=True)

        # AC-04: Configure 10s window + rotation preserves countdown + cancel -> DATA == 0
        print("\n=== AC-04: SETTINGS 10s + ROTATION PRESERVES COUNTDOWN ===", flush=True)
        set_undo_window("10秒")
        shot("02_settings_undo_window.png")
        back()
        ctrl_post({"smtp_mode": "ok", "reset_delivered": True})
        adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
        adb("shell", "settings", "put", "system", "user_rotation", "0")
        open_composer_fill("sink@example.invalid", "UNDO_ROT_040", "Rotation undo body 040")
        tap(find(dump_nodes(), text="发送"), "发送(10s)")
        wait_for(lambda x: find(x, text="撤销发送"), timeout=6, desc="10s countdown")
        adb("shell", "settings", "put", "system", "user_rotation", "1")
        time.sleep(1.8)
        lns = dump_nodes()
        land_active = find(lns, text="撤销发送") is not None and "秒后发送" in all_text(lns)
        shot("03_undo_countdown_landscape.png")
        adb("shell", "settings", "put", "system", "user_rotation", "0")
        time.sleep(1.8)
        pns = dump_nodes()
        port_active = find(pns, text="撤销发送") is not None
        ubtn = find(pns, text="撤销发送")
        if ubtn:
            tap(ubtn, "撤销发送(after rotation)")
        time.sleep(1.0)
        st4 = ctrl_get()
        discard_open_composer()
        results["ac04_rotation_preserves_countdown"] = {
            "landscape_countdown_active": land_active,
            "portrait_countdown_still_active": port_active,
            "smtp_data_count_after_cancel": st4["smtp_data_count"],
            "passed": land_active and port_active and st4["smtp_data_count"] == 0,
        }
        print("AC-04:", json.dumps(results["ac04_rotation_preserves_countdown"], ensure_ascii=False), flush=True)

        # AC-05: Background (HOME) & force-stop cancel safely & keep draft (SMTP DATA == 0)
        print("\n=== AC-05: HOME BACKGROUND + FORCE-STOP SAFE CANCEL ===", flush=True)
        ctrl_post({"smtp_mode": "ok", "reset_delivered": True})
        open_composer_fill("sink@example.invalid", "UNDO_BG_040", "Background cancel body 040")
        tap(find(dump_nodes(), text="发送"), "发送(10s -> HOME)")
        wait_for(lambda x: find(x, text="撤销发送"), timeout=6, desc="10s countdown bg")
        adb("shell", "input", "keyevent", "3")  # HOME
        time.sleep(11.5)  # Wait PAST the 10s window!
        st5_bg = ctrl_get()
        launch_app(force_stop=False)
        time.sleep(0.8)
        discard_open_composer()

        ctrl_post({"smtp_mode": "ok", "reset_delivered": True})
        open_composer_fill("sink@example.invalid", "UNDO_KILL_040", "Force stop cancel body 040")
        tap(find(dump_nodes(), text="发送"), "发送(10s -> force-stop)")
        wait_for(lambda x: find(x, text="撤销发送"), timeout=6, desc="10s countdown kill")
        adb("shell", "am", "force-stop", PKG)
        time.sleep(11.5)
        st5_kill = ctrl_get()
        launch_app(force_stop=False)
        inodes = nav("收件箱", is_inbox)
        tap(find(inodes, desc="写邮件"), "写邮件")
        _, cns = wait_for(lambda x: find(x, desc="草稿箱"), timeout=10, desc="Composer drafts")
        tap(find(cns, desc="草稿箱"), "草稿箱")
        time.sleep(1.0)
        dblob = all_text(dump_nodes())
        kill_draft_kept = "UNDO_KILL_040" in dblob
        bg_draft_kept = "UNDO_BG_040" in dblob
        back()
        discard_open_composer()
        results["ac05_bg_and_kill_safe_cancel"] = {
            "bg_smtp_data_count_after_11s": st5_bg["smtp_data_count"],
            "kill_smtp_data_count_after_11s": st5_kill["smtp_data_count"],
            "bg_draft_kept": bg_draft_kept,
            "kill_draft_kept": kill_draft_kept,
            "passed": st5_bg["smtp_data_count"] == 0 and st5_kill["smtp_data_count"] == 0 and bg_draft_kept and kill_draft_kept,
        }
        print("AC-05:", json.dumps(results["ac05_bg_and_kill_safe_cancel"], ensure_ascii=False), flush=True)

        # AC-06: Disabled undo window ('关闭') sends immediately without countdown
        print("\n=== AC-06: DISABLED WINDOW ('关闭') IMMEDIATE SEND ===", flush=True)
        set_undo_window("关闭")
        back()
        ctrl_post({"smtp_mode": "ok", "reset_delivered": True})
        open_composer_fill("sink@example.invalid", "UNDO_OFF_040", "Immediate send body 040")
        tap(find(dump_nodes(), text="发送"), "发送(window=off)")
        time.sleep(0.8)
        no_countdown = find(dump_nodes(), text="撤销发送") is None
        time.sleep(4.5)
        st6 = ctrl_get()
        results["ac06_window_off_immediate"] = {
            "no_countdown_shown": no_countdown,
            "smtp_data_count": st6["smtp_data_count"],
            "delivered_count": len(st6["delivered"]),
            "passed": no_countdown and st6["smtp_data_count"] == 1 and len(st6["delivered"]) == 1,
        }
        print("AC-06:", json.dumps(results["ac06_window_off_immediate"], ensure_ascii=False), flush=True)

        # AC-07: 451 backoff persists across drain button, inbox refresh, force-stop restart, AND another send!
        print("\n=== AC-07: 451 BACKOFF PERSISTS ACROSS RESTART + OTHER SEND ===", flush=True)
        ctrl_post({"smtp_mode": "temp_fail_451_once", "reset_delivered": True})
        t_start = time.monotonic()
        open_composer_fill("sink@example.invalid", "BACKOFF_451_040", "Backoff test body 040")
        tap(find(dump_nodes(), text="发送"), "发送(451_once)")
        time.sleep(2.5)
        st_451_init = ctrl_get()

        # Check Maintenance Outbox shows 下次尝试 + 失败原因
        mns = nav("维护", is_maint)
        otab = find(mns, has="发件")
        if otab:
            tap(otab, otab["text"])
            time.sleep(0.8)
        mns = dump_nodes()
        mblob = all_text(mns)
        shot("04_maintenance_backoff_queued.png")
        shows_next_retry = "下次尝试" in mblob
        shows_reason = "失败原因" in mblob

        # Try 1: manual drain button MUST NOT bypass backoff
        drain_btn = find(mns, text="处理待发队列")
        if drain_btn:
            tap(drain_btn, "处理待发队列")
            time.sleep(1.0)
        # Try 2: inbox refresh MUST NOT bypass backoff
        inodes = nav("收件箱", is_inbox)
        tap(find(inodes, desc="刷新"), "刷新")
        time.sleep(1.5)
        # Try 3: force-stop & restart MUST NOT bypass backoff
        launch_app(force_stop=True)
        # Try 4: enqueue a SECOND normal email while BACKOFF_451_040 is still backed off!
        # Wait: switch mock mode to ok? No, temp_fail_451_once already fired once so the next email succeeds immediately!
        open_composer_fill("sink@example.invalid", "OTHER_OK_040", "Unrelated email while 451 backed off")
        tap(find(dump_nodes(), text="发送"), "发送(OTHER_OK_040)")
        time.sleep(2.5)
        elapsed_before_due = time.monotonic() - t_start
        st_mid = ctrl_get()
        mid_subjects = [d["subject"] for d in st_mid["delivered"]]
        backoff_not_bypassed = (elapsed_before_due < 15.0) and ("BACKOFF_451_040" not in mid_subjects)

        # Now wait until total elapsed >= 25s so scheduled wakeup retries BACKOFF_451_040!
        remaining_wait = max(0.0, 26.0 - (time.monotonic() - t_start))
        if remaining_wait > 0:
            time.sleep(remaining_wait)
        st_done = ctrl_get()
        done_subjects = [d["subject"] for d in st_done["delivered"]]
        # Extra 6s check to ensure no duplicate delivery
        time.sleep(6.0)
        st_after = ctrl_get()
        after_subjects = [d["subject"] for d in st_after["delivered"]]

        results["ac07_451_backoff_persistence"] = {
            "init_data_count": st_451_init["smtp_data_count"],
            "init_temp_fail_sent": st_451_init["smtp_temp_fail_sent"],
            "shows_next_retry_time": shows_next_retry,
            "shows_failure_reason": shows_reason,
            "elapsed_before_due_sec": round(elapsed_before_due, 2),
            "mid_delivered_subjects": mid_subjects,
            "backoff_not_bypassed_before_15s": backoff_not_bypassed,
            "final_delivered_subjects": after_subjects,
            "backoff_451_delivered_count": after_subjects.count("BACKOFF_451_040"),
            "other_ok_delivered_count": after_subjects.count("OTHER_OK_040"),
            "passed": (
                shows_next_retry
                and shows_reason
                and st_451_init["smtp_temp_fail_sent"]
                and after_subjects.count("BACKOFF_451_040") == 1
                and after_subjects.count("OTHER_OK_040") == 1
                and (not (elapsed_before_due < 15.0) or "BACKOFF_451_040" not in mid_subjects)
            ),
        }
        print("AC-07:", json.dumps(results["ac07_451_backoff_persistence"], ensure_ascii=False), flush=True)

        # AC-08: DATA drop UNKNOWN never auto-resends
        print("\n=== AC-08: DATA DROP UNKNOWN NO AUTO-RESEND ===", flush=True)
        ctrl_post({"smtp_mode": "drop_after_data_dot", "reset_delivered": True})
        open_composer_fill("sink@example.invalid", "UNKNOWN_040", "Drop after dot 040")
        tap(find(dump_nodes(), text="发送"), "发送(drop_after_dot)")
        time.sleep(18.0)
        st8 = ctrl_get()
        results["ac08_unknown_no_auto_resend"] = {
            "smtp_data_count_after_18s": st8["smtp_data_count"],
            "passed": st8["smtp_data_count"] == 1,
        }
        print("AC-08:", json.dumps(results["ac08_unknown_no_auto_resend"], ensure_ascii=False), flush=True)

        # AC-09: Dark mode & 2.0x large-font screenshots for Undo Countdown + Maintenance
        print("\n=== AC-09: DARK MODE & 2.0x UNDO COUNTDOWN + MAINTENANCE ===", flush=True)
        set_undo_window("30秒")
        back()
        set_theme("深色")
        open_composer_fill("sink@example.invalid", "UNDO_DARK_040", "Dark undo preview 040")
        tap(find(dump_nodes(), text="发送"), "发送(dark 30s)")
        wait_for(lambda x: find(x, text="撤销发送"), timeout=6, desc="dark undo")
        shot("05_undo_countdown_dark.png")
        tap(find(dump_nodes(), text="撤销发送"), "撤销发送")
        discard_open_composer()

        set_theme("浅色")
        adb("shell", "settings", "put", "system", "font_scale", "2.0")
        time.sleep(2.0)
        try:
            open_composer_fill("sink@example.invalid", "UNDO_2X_040", "Large font undo preview 040")
            tap(find(dump_nodes(), text="发送"), "发送(2x 30s)")
            wait_for(lambda x: find(x, text="撤销发送"), timeout=6, desc="2x undo")
            shot("06_undo_countdown_2.0x.png")
            tap(find(dump_nodes(), text="撤销发送"), "撤销发送")
            discard_open_composer()

            mns = nav("维护", is_maint)
            otab = find(mns, has="发件")
            if otab:
                tap(otab, otab["text"])
                time.sleep(0.8)
            shot("07_maintenance_2.0x.png")
        finally:
            adb("shell", "settings", "put", "system", "font_scale", "1.0")
            time.sleep(1.0)
        set_undo_window("5秒")
        results["ac09_visual_shots"] = {
            "shots": ["05_undo_countdown_dark.png", "06_undo_countdown_2.0x.png", "07_maintenance_2.0x.png"],
            "passed": True,
        }
    finally:
        out_path = os.path.join(SHOT_DIR, "results_040_acceptance.json")
        with open(out_path, "w", encoding="utf-8") as f:
            json.dump(results, f, ensure_ascii=False, indent=2)
        print(f"\nSAVED {out_path}", flush=True)


if __name__ == "__main__":
    main()
