"""Focused isolated UI regression runner for remaining 0.3.0 items:
- Item 1b: quick close immediately after typing (<1s, before 1.2s auto-save debounce)
- Item 4: true Accounts & Reader screenshots at font_scale 1.5x and 2.0x
- Item 5: clean network fault suite against RLock-fixed mock_mail_fault_server.py

Targets ONLY emulator-5580. Expects Mailtavi-lite-0.3.0-TEMP-TEST-SIGNED.apk installed
and mock_mail_fault_server.py running on 127.0.0.1:21143/21025/21080 with adb reverse.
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
SHOT_DIR = os.path.join(REPO_ROOT, "docs", "screenshots", "0.3.0")
os.makedirs(SHOT_DIR, exist_ok=True)
TEMP_DIR = os.environ.get("TEMP", ".")
DUMP_XML = os.path.join(TEMP_DIR, "zmail_rem_ui.xml")
CTRL_URL = "http://127.0.0.1:21080"
PKG = "com.zmail.app"
ACT = "com.zmail.app/com.zmail.MainActivity"

results = {}


def adb(*args, check=True):
    cmd = [ADB, "-s", SERIAL] + list(args)
    r = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if check and r.returncode != 0:
        raise RuntimeError(f"adb {' '.join(args)} failed ({r.returncode}): {r.stderr.strip()}")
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
    remote = "/sdcard/zmail_rem_shot.png"
    local = os.path.join(SHOT_DIR, name)
    adb("shell", "screencap", "-p", remote, check=True)
    adb("pull", remote, local, check=True)
    adb("shell", "rm", "-f", remote, check=False)
    print(f"SHOT {name} ({os.path.getsize(local)} B)", flush=True)


def dump_nodes():
    for _ in range(6):
        adb("shell", "rm", "-f", "/sdcard/zmail_rem.xml", check=False)
        out = adb("shell", "uiautomator", "dump", "/sdcard/zmail_rem.xml", check=False)
        if "dumped to" in out:
            if os.path.exists(DUMP_XML):
                os.remove(DUMP_XML)
            adb("pull", "/sdcard/zmail_rem.xml", DUMP_XML, check=False)
            if os.path.exists(DUMP_XML) and os.path.getsize(DUMP_XML) > 0:
                tree = ET.parse(DUMP_XML)
                nodes = []
                for el in tree.getroot().iter("node"):
                    b = el.attrib.get("bounds", "")
                    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", b)
                    if not m:
                        continue
                    x1, y1, x2, y2 = map(int, m.groups())
                    nodes.append({
                        "text": el.attrib.get("text", ""),
                        "desc": el.attrib.get("content-desc", ""),
                        "cls": el.attrib.get("class", ""),
                        "clickable": el.attrib.get("clickable", "false") == "true",
                        "bounds": (x1, y1, x2, y2),
                        "cx": (x1 + x2) // 2,
                        "cy": (y1 + y2) // 2,
                    })
                return nodes
        time.sleep(0.7)
    raise RuntimeError("uiautomator dump failed")


def find_node(nodes, *, exact_text=None, text_contains=None, exact_desc=None, desc_contains=None, cls_contains=None):
    for n in nodes:
        if exact_text is not None and n["text"] != exact_text:
            continue
        if text_contains is not None and text_contains not in n["text"]:
            continue
        if exact_desc is not None and n["desc"] != exact_desc:
            continue
        if desc_contains is not None and desc_contains not in n["desc"]:
            continue
        if cls_contains is not None and cls_contains not in n["cls"]:
            continue
        return n
    return None


def all_text(nodes):
    return " | ".join(f'{n["text"] or n["desc"]}' for n in nodes if (n["text"] or n["desc"]).strip())


def tap(n, label=""):
    print(f"  TAP {label or n['text'] or n['desc']} @ ({n['cx']},{n['cy']})", flush=True)
    adb("shell", "input", "tap", str(n["cx"]), str(n["cy"]))


def back():
    adb("shell", "input", "keyevent", "4", check=False)
    time.sleep(0.9)


def type_ascii(text):
    adb("shell", "input", "text", text.replace(" ", "%s"))


def wait_for(pred, timeout=18, desc="cond"):
    deadline = time.time() + timeout
    last = []
    while time.time() < deadline:
        last = dump_nodes()
        hit = pred(last)
        if hit is not None:
            return hit, last
        time.sleep(0.9)
    print(f"  TIMEOUT({desc}): {all_text(last)[:350]}", flush=True)
    return None, last


def ensure_nav(tab_text, check_pred):
    for attempt in range(5):
        nodes = dump_nodes()
        if check_pred(nodes):
            return nodes
        tab = find_node(nodes, exact_text=tab_text)
        if tab:
            y = max(tab["cy"] - 24, 100) if attempt == 0 else tab["cy"]
            print(f"  NAV {tab_text} @ ({tab['cx']},{y})", flush=True)
            adb("shell", "input", "tap", str(tab["cx"]), str(y))
            time.sleep(1.4)
        else:
            back()
    return dump_nodes()


def launch_app(force_stop=False):
    if force_stop:
        adb("shell", "am", "force-stop", PKG)
        time.sleep(1.0)
    adb("shell", "am", "start", "-W", "-n", ACT)
    time.sleep(2.5)
    nodes = dump_nodes()
    allow = find_node(nodes, exact_text="Allow") or find_node(nodes, exact_text="允许") or find_node(nodes, exact_text="Don't allow")
    if allow:
        tap(allow, "perm")
        time.sleep(1.0)
        nodes = dump_nodes()
    return nodes


def is_accounts_screen(ns):
    return (
        find_node(ns, exact_desc="分组管理") is not None
        or find_node(ns, exact_desc="批量多选") is not None
        or find_node(ns, text_contains="还没有添加邮箱账号") is not None
    )


def is_inbox_screen(ns):
    return (
        find_node(ns, text_contains="主力收件箱") is not None
        and find_node(ns, exact_desc="写邮件") is not None
    )


def is_maintenance_screen(ns):
    return (
        find_node(ns, text_contains="维护中心") is not None
        or find_node(ns, text_contains="待发") is not None
        or find_node(ns, text_contains="发件队列") is not None
        or (find_node(ns, text_contains="授权") is not None and find_node(ns, text_contains="发件") is not None)
    )


def import_alice():
    print("\n=== SETUP: IMPORT alice@example.invalid (P0) ===", flush=True)
    nodes = ensure_nav("账号库", is_accounts_screen)
    if find_node(nodes, text_contains="alice@example.invalid"):
        print("  alice already present", flush=True)
        return
    batch_btn = find_node(nodes, exact_text="批量导入")
    if batch_btn:
        tap(batch_btn, "批量导入")
    else:
        fab = find_node(nodes, exact_desc="添加账号")
        tap(fab, "添加账号")
        item, _ = wait_for(lambda ns: find_node(ns, text_contains="批量导入账号"), timeout=6, desc="FAB menu")
        tap(item, "批量导入账号")
    _, nodes = wait_for(lambda ns: find_node(ns, text_contains="开始导入"), timeout=10, desc="BatchImportSheet")
    edits = [n for n in nodes if "EditText" in n["cls"]]
    paste_box = max(edits, key=lambda n: n["bounds"][3] - n["bounds"][1])
    tap(paste_box, "paste_box")
    time.sleep(0.4)
    type_ascii("alice@example.invalid----demo-pass----127.0.0.1----21143----127.0.0.1----21025")
    time.sleep(0.5)
    back()
    time.sleep(0.7)
    nodes = dump_nodes()
    p0 = find_node(nodes, exact_text="P0 主力")
    if p0:
        tap(p0, "P0 主力")
        time.sleep(0.4)
        nodes = dump_nodes()
    start_btn = find_node(nodes, text_contains="开始导入")
    tap(start_btn, start_btn["text"] if start_btn else "开始导入")
    _, nodes = wait_for(
        lambda ns: find_node(ns, text_contains="alice@example.invalid")
        if not find_node(ns, text_contains="批量导入账号")
        else None,
        timeout=15,
        desc="alice imported",
    )
    time.sleep(1.2)
    print("  imported alice@example.invalid", flush=True)


def item1b_quick_close():
    print("\n=== ITEM 1b: QUICK CLOSE (<1s before 1.2s auto-save) ===", flush=True)
    nodes = ensure_nav("收件箱", is_inbox_screen)
    fab = find_node(nodes, exact_desc="写邮件")
    tap(fab, "写邮件")
    _, nodes = wait_for(lambda ns: find_node(ns, exact_desc="关闭"), timeout=10, desc="Composer")
    edits = sorted([n for n in nodes if "EditText" in n["cls"]], key=lambda e: e["cy"])
    close_btn = find_node(nodes, exact_desc="关闭")
    if len(edits) < 2 or not close_btn:
        raise RuntimeError("Missing EditText or Close button in Composer")
    # Focus Subject first (no text yet, so baseline unchanged), wait briefly,
    # then type ONE short token and IMMEDIATELY tap Close in a single adb shell call!
    tap(edits[1], "focus Subject")
    time.sleep(0.35)
    t0 = time.monotonic()
    adb("shell", f"input text QUICK1 && input tap {close_btn['cx']} {close_btn['cy']}")
    elapsed_ms = int((time.monotonic() - t0) * 1000)
    time.sleep(0.9)
    cnodes = dump_nodes()
    blob = all_text(cnodes)
    dialog_shown = "保留未发送的内容" in blob
    shot("01_quick_close_dialog.png")
    dialog_buttons = [n["text"] for n in cnodes if n["text"] and n["text"] in ("保存草稿", "保存", "放弃", "丢弃", "不保存", "继续编辑", "取消")]
    # Dismiss dialog cleanly so we don't leave a stray draft.
    disc = find_node(cnodes, exact_text="放弃") or find_node(cnodes, exact_text="丢弃") or find_node(cnodes, exact_text="不保存")
    if disc:
        tap(disc, disc["text"])
        time.sleep(0.8)
    results["item1b_quick_close"] = {
        "type_and_close_elapsed_ms": elapsed_ms,
        "quick_close_prompt_shown": dialog_shown,
        "dialog_buttons": dialog_buttons,
        "visible_texts_sample": blob[:300],
        "passed": dialog_shown,
    }
    print("ITEM 1b:", json.dumps(results["item1b_quick_close"], ensure_ascii=False), flush=True)


def sync_inbox():
    nodes = ensure_nav("收件箱", is_inbox_screen)
    ref = find_node(nodes, exact_desc="刷新")
    if ref:
        tap(ref, "刷新")
    hit, nodes = wait_for(lambda ns: find_node(ns, text_contains="E2E 收信验收 030"), timeout=20, desc="Inbox E2E mail")
    return hit is not None, nodes


def item4_missing_views():
    print("\n=== ITEM 4: LARGE FONT ACCOUNTS & READER (1.5x / 2.0x) ===", flush=True)
    captured = {}
    try:
        for scale in ["1.5", "2.0"]:
            adb("shell", "settings", "put", "system", "font_scale", scale)
            time.sleep(2.0)

            # Accounts screen (strict check!)
            anodes = ensure_nav("账号库", is_accounts_screen)
            time.sleep(0.8)
            on_accounts = is_accounts_screen(anodes)
            fn_acc = f"04_accounts_{scale}x.png"
            shot(fn_acc)

            # Reader screen (via Inbox -> filter 验证码 if needed)
            inodes = ensure_nav("收件箱", is_inbox_screen)
            mail = find_node(inodes, text_contains="E2E 收信验收 030")
            if not mail:
                otp_chip = find_node(inodes, text_contains="验证码")
                if otp_chip:
                    tap(otp_chip, "验证码 chip")
                    time.sleep(1.0)
                    inodes = dump_nodes()
                    mail = find_node(inodes, text_contains="E2E 收信验收 030")
            if not mail:
                # Scroll down slightly
                adb("shell", "input", "swipe", "540", "1600", "540", "700", "350")
                time.sleep(1.0)
                inodes = dump_nodes()
                mail = find_node(inodes, text_contains="E2E 收信验收 030")
            on_reader = False
            reader_scrolled = False
            fn_rdr = f"04_reader_{scale}x.png"
            if mail:
                tap(mail, f"open E2E mail ({scale}x)")
                hit, rnodes = wait_for(
                    lambda ns: find_node(ns, text_contains="482910") or find_node(ns, exact_text="回复"),
                    timeout=10,
                    desc=f"Reader {scale}x",
                )
                time.sleep(1.5)
                on_reader = hit is not None
                shot(fn_rdr)
                # Scroll test inside reader
                adb("shell", "input", "swipe", "540", "1650", "540", "550", "350")
                time.sleep(0.8)
                reader_scrolled = True
                back()
                time.sleep(1.0)
            # Reset filter chip back to 全部 if tapped
            all_chip = find_node(dump_nodes(), exact_text="全部")
            if all_chip:
                tap(all_chip, "全部 chip")
                time.sleep(0.6)

            captured[scale] = {
                "accounts_shot": fn_acc,
                "accounts_verified": on_accounts,
                "reader_shot": fn_rdr if mail else None,
                "reader_verified": on_reader,
                "reader_scrolled": reader_scrolled,
            }
    finally:
        adb("shell", "settings", "put", "system", "font_scale", "1.0")
        time.sleep(1.5)

    results["item4_missing_views"] = captured
    print("ITEM 4 missing views:", json.dumps(captured, ensure_ascii=False), flush=True)


def open_composer_and_fill(to_val, subj_val, body_val):
    nodes = ensure_nav("收件箱", is_inbox_screen)
    fab = find_node(nodes, exact_desc="写邮件")
    if not fab:
        raise RuntimeError("Missing 写邮件 FAB")
    tap(fab, "写邮件")
    _, nodes = wait_for(lambda ns: find_node(ns, exact_text="发送"), timeout=10, desc="Composer")
    time.sleep(0.5)
    edits = sorted([n for n in nodes if "EditText" in n["cls"]], key=lambda e: e["cy"])
    if len(edits) < 3:
        raise RuntimeError(f"Expected 3 EditText in Composer, got {len(edits)}")
    tap(edits[0], "To"); time.sleep(0.3); type_ascii(to_val); time.sleep(0.3)
    tap(edits[1], "Subject"); time.sleep(0.3); type_ascii(subj_val); time.sleep(0.3)
    tap(edits[2], "Body"); time.sleep(0.3); type_ascii(body_val); time.sleep(0.3)
    back()
    time.sleep(0.6)
    return dump_nodes()


def send_mail_and_confirm(to_val, subj_val, body_val, label):
    nodes = open_composer_and_fill(to_val, subj_val, body_val)
    send_btn = find_node(nodes, exact_text="发送") or find_node(nodes, exact_desc="发送")
    if not send_btn:
        raise RuntimeError(f"Missing 发送 button for {label}")
    tap(send_btn, f"发送({label})")
    time.sleep(1.2)
    conf = find_node(dump_nodes(), exact_text="仍然发送")
    if conf:
        tap(conf, "仍然发送")
        time.sleep(0.8)


def item5_network_faults():
    print("\n=== ITEM 5: NETWORK FAULTS (clean run with RLock) ===", flush=True)
    # 5a. IMAP drop after login -> error surfaced -> recover
    ctrl_post({"imap_mode": "drop_after_login", "smtp_mode": "ok", "reset_delivered": True})
    nodes = ensure_nav("收件箱", is_inbox_screen)
    ref = find_node(nodes, exact_desc="刷新")
    tap(ref, "刷新(IMAP drop_after_login)")
    time.sleep(4.0)
    err_nodes = dump_nodes()
    shot("05_imap_fault_error.png")
    err_blob = all_text(err_nodes)
    imap_err_seen = any(k in err_blob for k in ["断开", "失败", "异常", "重试", "错误", "无法", "同步"])

    # Also check Maintenance -> sync/IMAP recovery
    st_fault = ctrl_get()
    ctrl_post({"imap_mode": "ok"})
    ref = find_node(dump_nodes(), exact_desc="刷新")
    if ref:
        tap(ref, "刷新(IMAP recover)")
    time.sleep(4.5)
    rec_nodes = dump_nodes()
    rec_blob = all_text(rec_nodes)
    shot("05_imap_recovered.png")
    imap_recovered = ("已同步" in rec_blob or "E2E 收信验收 030" in rec_blob) and not ("失败" in rec_blob and "1/1" not in rec_blob)
    st_after_rec = ctrl_get()

    # 5b. SMTP drop after DATA terminator -> UNKNOWN, NO auto-resend (count == 1)
    ctrl_post({"smtp_mode": "drop_after_data_dot", "reset_delivered": True})
    send_mail_and_confirm("sink@example.invalid", "FAULT_UNKNOWN_030", "Drop after DATA dot test", "drop_after_dot")
    time.sleep(18.0)
    st_unknown_18s = ctrl_get()

    # Open Maintenance -> Outbox tab
    nodes = ensure_nav("维护", is_maintenance_screen)
    outbox_tab = find_node(nodes, text_contains="发件")
    if outbox_tab:
        tap(outbox_tab, outbox_tab["text"])
        time.sleep(1.2)
    mnodes = dump_nodes()
    mblob = all_text(mnodes)
    shot("05_outbox_unknown.png")
    unknown_shown = ("未知" in mblob) or ("FAULT_UNKNOWN_030" in mblob)

    resend_btn = find_node(mnodes, text_contains="再次发送")
    anti_dup_dialog = False
    anti_dup_text = ""
    if resend_btn:
        tap(resend_btn, resend_btn["text"])
        time.sleep(1.0)
        dnodes = dump_nodes()
        dblob = all_text(dnodes)
        anti_dup_dialog = "可能造成重复投递" in dblob
        anti_dup_text = dblob[:350]
        shot("05_outbox_unknown_confirm.png")
        cancel = find_node(dnodes, exact_text="取消")
        if cancel:
            tap(cancel, "取消")
            time.sleep(1.5)
    st_after_cancel = ctrl_get()

    # 5c. SMTP 451 temporary failure once -> auto-retry succeeds & delivers exactly 1
    ctrl_post({"smtp_mode": "temp_fail_451_once", "reset_delivered": True})
    send_mail_and_confirm("sink@example.invalid", "FAULT_451_030", "Retry after 451 once", "451_once")
    # Poll up to 45s in 5s steps (WorkManager/outbox backoff may take 15-30s)
    st_451 = ctrl_get()
    for waited in range(0, 45, 5):
        time.sleep(5.0)
        st_451 = ctrl_get()
        if len(st_451["delivered"]) >= 1:
            print(f"  451 recovered & delivered after ~{waited + 5}s", flush=True)
            break
    # If still not delivered, capture Maintenance Outbox state and try manual retry once
    manual_retry_needed = False
    if len(st_451["delivered"]) == 0:
        nodes = ensure_nav("维护", is_maintenance_screen)
        outbox_tab = find_node(nodes, text_contains="发件")
        if outbox_tab:
            tap(outbox_tab, outbox_tab["text"])
            time.sleep(1.0)
        shot("05_outbox_451_before_manual.png")
        mnodes = dump_nodes()
        rbtn = find_node(mnodes, text_contains="重试") or find_node(mnodes, text_contains="立即发送") or find_node(mnodes, text_contains="重新发送")
        if rbtn:
            manual_retry_needed = True
            tap(rbtn, rbtn["text"])
            time.sleep(6.0)
            st_451 = ctrl_get()

    nodes = ensure_nav("维护", is_maintenance_screen)
    outbox_tab = find_node(nodes, text_contains="发件")
    if outbox_tab:
        tap(outbox_tab, outbox_tab["text"])
        time.sleep(1.0)
    shot("05_outbox_451_after.png")

    results["item5_network_faults"] = {
        "imap_error_surfaced": imap_err_seen,
        "imap_error_text_sample": err_blob[:300],
        "imap_connects_during_fault": st_fault["imap_connects"],
        "imap_connects_after_recover": st_after_rec["imap_connects"],
        "imap_recovered": imap_recovered,
        "imap_recover_text_sample": rec_blob[:300],
        "unknown_smtp_data_count_after_18s": st_unknown_18s["smtp_data_count"],
        "unknown_smtp_data_count_after_cancel": st_after_cancel["smtp_data_count"],
        "unknown_delivered_len": len(st_unknown_18s["delivered"]),
        "unknown_ui_shown": unknown_shown,
        "unknown_ui_sample": mblob[:350],
        "anti_duplicate_dialog_shown": anti_dup_dialog,
        "anti_duplicate_text": anti_dup_text,
        "smtp_451_temp_fail_sent": st_451["smtp_temp_fail_sent"],
        "smtp_451_data_count": st_451["smtp_data_count"],
        "smtp_451_delivered_count": len(st_451["delivered"]),
        "smtp_451_delivered": st_451["delivered"],
        "smtp_451_manual_retry_needed": manual_retry_needed,
    }
    print("ITEM 5:", json.dumps(results["item5_network_faults"], ensure_ascii=False), flush=True)


def item3b_landscape_scroll_check():
    print("\n=== ITEM 3b: LANDSCAPE SCROLL-UP CHECK (To/Subject/Body/Actions) ===", flush=True)
    adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
    adb("shell", "settings", "put", "system", "user_rotation", "0")
    time.sleep(0.6)
    try:
        open_composer_and_fill("rot@example.invalid", "ROT_CHECK_030", "Keep content across portrait-landscape-portrait")
        adb("shell", "settings", "put", "system", "user_rotation", "1")
        time.sleep(2.0)
        # First capture initial landscape view (likely scrolled to body)
        lnodes_init = dump_nodes()
        init_blob = all_text(lnodes_init)
        shot("03_composer_landscape_initial.png")
        # Scroll UP inside landscape content area (swipe down from y=450 to y=950)
        adb("shell", "input", "swipe", "1100", "420", "1100", "960", "350")
        time.sleep(0.9)
        lnodes_top = dump_nodes()
        top_blob = all_text(lnodes_top)
        shot("03_composer_landscape_scrolled_top.png")
        # Scroll back DOWN to verify body is still reachable
        adb("shell", "input", "swipe", "1100", "900", "1100", "350", "350")
        time.sleep(0.9)
        lnodes_bot = dump_nodes()
        bot_blob = all_text(lnodes_bot)

        land_check = {
            "init_body_visible": "Keep content" in init_blob,
            "scrolled_top_to_visible": "rot@example.invalid" in top_blob,
            "scrolled_top_subject_visible": "ROT_CHECK_030" in top_blob,
            "scrolled_bot_body_visible": "Keep content" in bot_blob,
            "send_reachable_top": find_node(lnodes_top, exact_text="发送") is not None or find_node(lnodes_top, exact_desc="发送") is not None,
            "send_reachable_bot": find_node(lnodes_bot, exact_text="发送") is not None or find_node(lnodes_bot, exact_desc="发送") is not None,
        }
        # Rotate back to Portrait
        adb("shell", "settings", "put", "system", "user_rotation", "0")
        time.sleep(2.0)
        pnodes = dump_nodes()
        pblob = all_text(pnodes)
        port_check = {
            "to": "rot@example.invalid" in pblob,
            "subject": "ROT_CHECK_030" in pblob,
            "body": "Keep content" in pblob,
            "send_reachable": find_node(pnodes, exact_text="发送") is not None or find_node(pnodes, exact_desc="发送") is not None,
        }
        # Close & discard
        close_btn = find_node(pnodes, exact_desc="关闭")
        if close_btn:
            tap(close_btn, "关闭")
            time.sleep(0.6)
            disc = find_node(dump_nodes(), exact_text="放弃") or find_node(dump_nodes(), exact_text="丢弃") or find_node(dump_nodes(), exact_text="不保存")
            if disc:
                tap(disc, disc["text"])
                time.sleep(0.6)
        results["item3b_landscape_scroll"] = {
            "landscape": land_check,
            "portrait_after": port_check,
            "passed": all(land_check.values()) and all(port_check.values()),
        }
        print("ITEM 3b:", json.dumps(results["item3b_landscape_scroll"], ensure_ascii=False), flush=True)
    finally:
        adb("shell", "settings", "put", "system", "user_rotation", "0")
        time.sleep(1.2)


def main():
    try:
        launch_app(force_stop=False)
        import_alice()
        item1b_quick_close()
        item3b_landscape_scroll_check()
        sync_inbox()
        item4_missing_views()
        item5_network_faults()
    finally:
        out_path = os.path.join(SHOT_DIR, "results_remaining.json")
        with open(out_path, "w", encoding="utf-8") as f:
            json.dump(results, f, ensure_ascii=False, indent=2)
        print(f"\nSAVED {out_path}", flush=True)


if __name__ == "__main__":
    main()
