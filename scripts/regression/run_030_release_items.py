"""Automated UI regression driver for Mailtavi lite 0.3.0 (Items 1, 2, 3, 4, 5, 7).

Targets ONLY emulator-5580 with local mock fault server (127.0.0.1:21143/21025/21080).
Saves screenshots and structured JSON evidence to docs/screenshots/0.3.0/.
"""
import json
import os
import re
import subprocess
import sys
import time
import urllib.request
import xml.etree.ElementTree as ET

ADB = os.path.join(os.environ["LOCALAPPDATA"], "Android", "Sdk", "platform-tools", "adb.exe")
SERIAL = "emulator-5580"
REPO_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
SHOT_DIR = os.path.join(REPO_ROOT, "docs", "screenshots", "0.3.0")
os.makedirs(SHOT_DIR, exist_ok=True)
TEMP_DIR = os.environ.get("TEMP", ".")
DUMP_XML = os.path.join(TEMP_DIR, "zmail_reg_ui.xml")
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
    remote = "/sdcard/zmail_shot.png"
    local = os.path.join(SHOT_DIR, name)
    adb("shell", "screencap", "-p", remote, check=True)
    adb("pull", remote, local, check=True)
    adb("shell", "rm", "-f", remote, check=False)
    print(f"SHOT {name} ({os.path.getsize(local)} B)", flush=True)

def dump_nodes():
    for _ in range(5):
        adb("shell", "rm", "-f", "/sdcard/zmail_reg.xml", check=False)
        out = adb("shell", "uiautomator", "dump", "/sdcard/zmail_reg.xml", check=False)
        if "dumped to" in out:
            if os.path.exists(DUMP_XML):
                os.remove(DUMP_XML)
            adb("pull", "/sdcard/zmail_reg.xml", DUMP_XML, check=False)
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
    time.sleep(1.0)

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
    print(f"  TIMEOUT({desc}): {all_text(last)[:300]}", flush=True)
    return None, last

def ensure_nav(tab_text, check_pred):
    for attempt in range(4):
        nodes = dump_nodes()
        if check_pred(nodes):
            return nodes
        tab = find_node(nodes, exact_text=tab_text)
        if tab:
            y = tab["cy"] - 30 if attempt == 0 else tab["cy"]
            print(f"  NAV {tab_text} @ ({tab['cx']},{y})", flush=True)
            adb("shell", "input", "tap", str(tab["cx"]), str(y))
            time.sleep(1.5)
        else:
            back()
    nodes = dump_nodes()
    return nodes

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

def set_theme(label):
    nodes = ensure_nav("设置", lambda ns: find_node(ns, exact_text="外观与阅读") is not None or find_node(ns, exact_text="深色") is not None)
    app_row = find_node(nodes, text_contains="外观与阅读")
    if app_row:
        tap(app_row, "外观与阅读")
        time.sleep(1.2)
        nodes = dump_nodes()
    btn = find_node(nodes, exact_text=label)
    if btn:
        tap(btn, f"theme={label}")
        time.sleep(1.2)
    back()
    time.sleep(0.8)

def open_composer_and_fill(to_val, subj_val, body_val):
    nodes = ensure_nav("收件箱", lambda ns: find_node(ns, exact_desc="写邮件") is not None or find_node(ns, text_contains="主力收件箱") is not None)
    fab = find_node(nodes, exact_desc="写邮件")
    if not fab:
        raise RuntimeError("Missing 写邮件 FAB")
    tap(fab, "写邮件")
    _, nodes = wait_for(lambda ns: find_node(ns, exact_text="发送"), timeout=10, desc="Composer")
    time.sleep(0.6)
    edits = sorted([n for n in nodes if "EditText" in n["cls"]], key=lambda e: e["cy"])
    if len(edits) < 3:
        raise RuntimeError(f"Expected 3 EditText in Composer, got {len(edits)}")
    tap(edits[0], "To"); time.sleep(0.4); type_ascii(to_val); time.sleep(0.4)
    tap(edits[1], "Subject"); time.sleep(0.4); type_ascii(subj_val); time.sleep(0.4)
    tap(edits[2], "Body"); time.sleep(0.4); type_ascii(body_val); time.sleep(0.4)
    back() # hide keyboard
    time.sleep(0.6)
    return dump_nodes()

def item7_multi_accounts():
    print("\n=== ITEM 7: MULTI-ACCOUNT MANAGEMENT ===", flush=True)
    nodes = ensure_nav("账号库", lambda ns: find_node(ns, text_contains="还没有添加邮箱账号") is not None or find_node(ns, exact_desc="添加账号") is not None)
    batch_btn = find_node(nodes, exact_text="批量导入")
    if batch_btn:
        tap(batch_btn, "批量导入")
    else:
        fab = find_node(nodes, exact_desc="添加账号")
        tap(fab, "添加账号")
        item, nodes = wait_for(lambda ns: find_node(ns, text_contains="批量导入账号"), timeout=6, desc="FAB menu")
        tap(item, "批量导入账号")
    _, nodes = wait_for(lambda ns: find_node(ns, text_contains="开始导入"), timeout=10, desc="BatchImportSheet")
    edits = [n for n in nodes if "EditText" in n["cls"]]
    paste_box = max(edits, key=lambda n: n["bounds"][3] - n["bounds"][1])
    tap(paste_box, "paste_box")
    time.sleep(0.5)
    # Import 3 fictional accounts in one batch.
    lines = [
        "alice@example.invalid----demo-pass----127.0.0.1----21143----127.0.0.1----21025",
        "bob@example.invalid----demo-pass----127.0.0.1----21143----127.0.0.1----21025",
        "carol@example.invalid----demo-pass----127.0.0.1----21143----127.0.0.1----21025",
    ]
    for i, ln in enumerate(lines):
        type_ascii(ln)
        if i < len(lines) - 1:
            adb("shell", "input", "keyevent", "66") # Enter
        time.sleep(0.3)
    back() # hide IME
    time.sleep(0.8)
    nodes = dump_nodes()
    p0 = find_node(nodes, exact_text="P0 主力")
    if p0:
        tap(p0, "P0 主力")
        time.sleep(0.4)
        nodes = dump_nodes()
    start_btn = find_node(nodes, text_contains="开始导入")
    parsed_label = start_btn["text"] if start_btn else "missing"
    tap(start_btn, parsed_label)
    _, nodes = wait_for(lambda ns: find_node(ns, text_contains="alice@example.invalid") if not find_node(ns, text_contains="批量导入账号") else None, timeout=15, desc="3 accounts imported")
    time.sleep(1.5)
    nodes = dump_nodes()
    shot("07_multi_accounts_imported.png")
    has_all_3 = all(find_node(nodes, text_contains=u) is not None for u in ["alice@example.invalid", "bob@example.invalid", "carol@example.invalid"])

    # Create a group
    grp_btn = find_node(nodes, exact_desc="分组管理")
    group_created = False
    if grp_btn:
        tap(grp_btn, "分组管理")
        _, gnodes = wait_for(lambda ns: find_node(ns, exact_text="添加分组"), timeout=8, desc="GroupManagerDialog")
        gedits = [n for n in gnodes if "EditText" in n["cls"]]
        if gedits:
            tap(gedits[0], "group_name")
            time.sleep(0.4)
            type_ascii("RegressionGrp")
            time.sleep(0.4)
            back() # hide IME so buttons sit at normal positions
            time.sleep(0.6)
            add_g = find_node(dump_nodes(), exact_text="添加分组")
            if add_g:
                tap(add_g, "添加分组")
                time.sleep(1.0)
                gnodes = dump_nodes()
                group_created = find_node(gnodes, text_contains="RegressionGrp") is not None
        done_g = find_node(dump_nodes(), exact_text="完成")
        if done_g:
            tap(done_g, "完成")
        else:
            back()
        wait_for(lambda ns: True if find_node(ns, text_contains="管理分组与代理") is None else None, timeout=8, desc="Group dialog closed")
        time.sleep(0.8)

    # Search for "carol"
    nodes = dump_nodes()
    search_boxes = [n for n in nodes if "EditText" in n["cls"]]
    search_ok = False
    if search_boxes:
        tap(search_boxes[0], "search_accounts")
        time.sleep(0.4)
        type_ascii("carol")
        time.sleep(1.2)
        back()
        time.sleep(0.8)
        snodes = dump_nodes()
        search_ok = (find_node(snodes, text_contains="carol@example.invalid") is not None) and (find_node(snodes, text_contains="alice@example.invalid") is None)
        shot("07_multi_accounts_search.png")
        clear_btn = find_node(snodes, exact_desc="清除")
        if clear_btn:
            tap(clear_btn, "清除")
            time.sleep(1.0)

    # Enter multi-select and delete bob@example.invalid
    nodes = dump_nodes()
    sel_btn = find_node(nodes, exact_desc="批量多选")
    deleted_ok = False
    remaining = []
    if sel_btn:
        tap(sel_btn, "批量多选")
        time.sleep(0.8)
        nodes = dump_nodes()
        bob_node = find_node(nodes, text_contains="bob@example.invalid")
        if bob_node:
            tap(bob_node, "select_bob")
            time.sleep(0.8)
            nodes = dump_nodes()
            del_btn = find_node(nodes, exact_text="删除")
            if not del_btn:
                more = find_node(nodes, exact_text="更多")
                if more:
                    tap(more, "更多")
                    time.sleep(0.8)
                    del_btn = find_node(dump_nodes(), exact_text="删除")
            if del_btn:
                tap(del_btn, "删除")
                time.sleep(0.8)
                confirm = find_node(dump_nodes(), exact_text="删除")
                if confirm:
                    tap(confirm, "confirm_delete")
                    time.sleep(1.5)
        nodes = dump_nodes()
        remaining = [u for u in ["alice@example.invalid", "bob@example.invalid", "carol@example.invalid"] if find_node(nodes, text_contains=u)]
        deleted_ok = (remaining == ["alice@example.invalid", "carol@example.invalid"])
        shot("07_multi_accounts_after_delete.png")

    results["item7_multi_accounts"] = {
        "parsed_label": parsed_label,
        "imported_all_3": has_all_3,
        "group_created": group_created,
        "search_filtered_carol_only": search_ok,
        "deleted_bob_remaining": remaining,
        "passed": has_all_3 and group_created and search_ok and deleted_ok,
    }
    print("ITEM 7:", json.dumps(results["item7_multi_accounts"], ensure_ascii=False), flush=True)

def item1_draft_recovery():
    print("\n=== ITEM 1: DRAFT RECOVERY ===", flush=True)
    # 1a. Edit fields -> wait 4s WITHOUT manual save -> force-stop -> relaunch -> check drafts!
    open_composer_and_fill("draft-auto@example.invalid", "AUTO_DRAFT_030", "Auto save check body 030")
    time.sleep(4.0)
    launch_app(force_stop=True)
    nodes = ensure_nav("收件箱", lambda ns: find_node(ns, exact_desc="写邮件") is not None or find_node(ns, text_contains="主力收件箱") is not None)
    tap(find_node(nodes, exact_desc="写邮件"), "写邮件")
    _, nodes = wait_for(lambda ns: find_node(ns, exact_desc="草稿箱"), timeout=10, desc="Composer drafts btn")
    tap(find_node(nodes, exact_desc="草稿箱"), "草稿箱")
    time.sleep(1.2)
    dnodes = dump_nodes()
    auto_draft_survived = find_node(dnodes, text_contains="AUTO_DRAFT_030") is not None
    shot("01_drafts_after_autosave_forcestop.png")
    back()
    time.sleep(0.8)

    # 1b. Quick type -> immediately tap close -> check discard confirmation dialog
    nodes = dump_nodes()
    edits = sorted([n for n in nodes if "EditText" in n["cls"]], key=lambda e: e["cy"])
    if len(edits) >= 3:
        tap(edits[0], "To"); time.sleep(0.3); type_ascii("quick@example.invalid"); time.sleep(0.3)
        tap(edits[1], "Subject"); time.sleep(0.3); type_ascii("QUICK_CLOSE_030"); time.sleep(0.3)
        tap(edits[2], "Body"); time.sleep(0.3); type_ascii("Quick close body"); time.sleep(0.3)
    # Hide keyboard? Tap close icon directly (top bar stays above keyboard).
    nodes = dump_nodes()
    close_btn = find_node(nodes, exact_desc="关闭")
    if close_btn:
        tap(close_btn, "关闭(immediately)")
    else:
        back()
    time.sleep(1.0)
    cnodes = dump_nodes()
    discard_dialog = find_node(cnodes, text_contains="保留未发送的内容") is not None
    shot("01_quick_close_dialog.png")

    # 1c. Test manual save (or dialog save) -> force-stop -> reopen draft & verify all 3 fields
    save_in_dialog = find_node(cnodes, text_contains="保存")
    if save_in_dialog:
        tap(save_in_dialog, save_in_dialog["text"])
        time.sleep(1.5)
    else:
        # Try manual save button
        sbtn = find_node(dump_nodes(), exact_desc="保存草稿")
        if sbtn:
            tap(sbtn, "保存草稿")
            time.sleep(1.5)

    launch_app(force_stop=True)
    nodes = ensure_nav("收件箱", lambda ns: find_node(ns, exact_desc="写邮件") is not None or find_node(ns, text_contains="主力收件箱") is not None)
    tap(find_node(nodes, exact_desc="写邮件"), "写邮件")
    _, nodes = wait_for(lambda ns: find_node(ns, exact_desc="草稿箱"), timeout=10, desc="Composer drafts btn 2")
    tap(find_node(nodes, exact_desc="草稿箱"), "草稿箱")
    time.sleep(1.2)
    dnodes = dump_nodes()
    manual_draft_item = find_node(dnodes, text_contains="QUICK_CLOSE_030")
    fields_restored = {}
    if manual_draft_item:
        tap(manual_draft_item, "open_saved_draft")
        time.sleep(1.5)
        rnodes = dump_nodes()
        blob = all_text(rnodes)
        fields_restored = {
            "to": "quick@example.invalid" in blob,
            "subject": "QUICK_CLOSE_030" in blob,
            "body": "Quick close body" in blob,
        }
        shot("01_draft_restored_fields.png")
    # Leave composer cleanly
    back(); time.sleep(0.5)
    nodes = dump_nodes()
    close_btn = find_node(nodes, exact_desc="关闭")
    if close_btn:
        tap(close_btn, "关闭")
        time.sleep(0.6)
        disc = find_node(dump_nodes(), text_contains="丢弃") or find_node(dump_nodes(), text_contains="不保存")
        if disc: tap(disc, disc["text"])

    results["item1_draft_recovery"] = {
        "auto_save_without_manual_button_survived_forcestop": auto_draft_survived,
        "quick_close_prompt_shown": discard_dialog,
        "manual_save_restored_fields": fields_restored,
    }
    print("ITEM 1:", json.dumps(results["item1_draft_recovery"], ensure_ascii=False), flush=True)

def sync_inbox_and_open_reader():
    nodes = ensure_nav("收件箱", lambda ns: find_node(ns, exact_desc="刷新") is not None or find_node(ns, text_contains="主力收件箱") is not None)
    ref = find_node(nodes, exact_desc="刷新")
    if ref:
        tap(ref, "刷新")
    hit, nodes = wait_for(lambda ns: find_node(ns, text_contains="E2E 收信验收 030"), timeout=20, desc="Inbox mail")
    return hit, nodes

def item2_dark_mode():
    print("\n=== ITEM 2: DARK MODE ===", flush=True)
    # Capture light Inbox first for comparison.
    sync_inbox_and_open_reader()
    shot("02_inbox_light.png")

    set_theme("深色")
    _, nodes = sync_inbox_and_open_reader()
    time.sleep(0.8)
    shot("02_inbox_dark.png")

    mail = find_node(nodes, text_contains="E2E 收信验收 030")
    if mail:
        tap(mail, "open_mail_dark")
        time.sleep(2.5)
        shot("02_reader_dark.png")
        back()
        time.sleep(1.0)

    nodes = dump_nodes()
    fab = find_node(nodes, exact_desc="写邮件")
    if fab:
        tap(fab, "写邮件_dark")
        wait_for(lambda ns: find_node(ns, exact_text="发送"), timeout=10, desc="Composer dark")
        time.sleep(0.6)
        shot("02_composer_dark.png")
        # Leave composer for next item
        close_btn = find_node(dump_nodes(), exact_desc="关闭")
        if close_btn: tap(close_btn, "关闭")
        time.sleep(0.5)

    # Restore light theme for clean baseline before rotation/font tests
    set_theme("浅色")
    results["item2_dark_mode"] = {"captured": ["02_inbox_light.png", "02_inbox_dark.png", "02_reader_dark.png", "02_composer_dark.png"]}
    print("ITEM 2:", json.dumps(results["item2_dark_mode"], ensure_ascii=False), flush=True)

def item3_rotation():
    print("\n=== ITEM 3: ORIENTATION ROTATION ===", flush=True)
    adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
    adb("shell", "settings", "put", "system", "user_rotation", "0")
    time.sleep(0.8)
    nodes = open_composer_and_fill("rot@example.invalid", "ROT_CHECK_030", "Keep content across portrait-landscape-portrait")
    shot("03_composer_portrait_before.png")

    # Rotate to Landscape
    adb("shell", "settings", "put", "system", "user_rotation", "1")
    time.sleep(2.0)
    lnodes = dump_nodes()
    lblob = all_text(lnodes)
    shot("03_composer_landscape.png")
    land_ok = {
        "to": "rot@example.invalid" in lblob,
        "subject": "ROT_CHECK_030" in lblob,
        "body": "Keep content" in lblob,
        "send_reachable": find_node(lnodes, exact_text="发送") is not None or find_node(lnodes, exact_desc="发送") is not None,
    }

    # Rotate back to Portrait
    adb("shell", "settings", "put", "system", "user_rotation", "0")
    time.sleep(2.0)
    pnodes = dump_nodes()
    pblob = all_text(pnodes)
    shot("03_composer_portrait_after.png")
    port_ok = {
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
        disc = find_node(dump_nodes(), text_contains="丢弃") or find_node(dump_nodes(), text_contains="不保存")
        if disc: tap(disc, disc["text"])
        time.sleep(0.6)

    results["item3_rotation"] = {"landscape": land_ok, "portrait_after": port_ok, "passed": all(land_ok.values()) and all(port_ok.values())}
    print("ITEM 3:", json.dumps(results["item3_rotation"], ensure_ascii=False), flush=True)

def item4_large_font():
    print("\n=== ITEM 4: LARGE FONT SCALE 1.5x / 2.0x ===", flush=True)
    captured = []
    for scale in ["1.5", "2.0"]:
        adb("shell", "settings", "put", "system", "font_scale", scale)
        time.sleep(1.8)
        nodes = ensure_nav("收件箱", lambda ns: find_node(ns, text_contains="主力收件箱") is not None or find_node(ns, exact_desc="刷新") is not None)
        time.sleep(0.8)
        fn = f"04_inbox_{scale}x.png"; shot(fn); captured.append(fn)

        mail = find_node(nodes, text_contains="E2E 收信验收 030")
        if mail:
            tap(mail, f"reader_{scale}x")
            time.sleep(2.2)
            fn = f"04_reader_{scale}x.png"; shot(fn); captured.append(fn)
            # Scroll check in reader
            adb("shell", "input", "swipe", "540", "1700", "540", "600", "350")
            time.sleep(0.6)
            back()
            time.sleep(1.0)

        nodes = ensure_nav("账号库", lambda ns: find_node(ns, text_contains="alice@example.invalid") is not None)
        time.sleep(0.8)
        fn = f"04_accounts_{scale}x.png"; shot(fn); captured.append(fn)

        nodes = ensure_nav("收件箱", lambda ns: find_node(ns, exact_desc="写邮件") is not None)
        fab = find_node(nodes, exact_desc="写邮件")
        if fab:
            tap(fab, f"composer_{scale}x")
            time.sleep(1.2)
            fn = f"04_composer_{scale}x.png"; shot(fn); captured.append(fn)
            back()
            time.sleep(0.8)

    adb("shell", "settings", "put", "system", "font_scale", "1.0")
    time.sleep(1.2)
    results["item4_large_font"] = {"captured": captured}
    print("ITEM 4:", json.dumps(results["item4_large_font"], ensure_ascii=False), flush=True)

def item5_network_faults():
    print("\n=== ITEM 5: NETWORK FAULTS ===", flush=True)
    # 5a. IMAP drop after login -> verify error surfaced & recovery works
    ctrl_post({"imap_mode": "drop_after_login", "smtp_mode": "ok", "reset_delivered": True})
    nodes = ensure_nav("收件箱", lambda ns: find_node(ns, exact_desc="刷新") is not None)
    tap(find_node(nodes, exact_desc="刷新"), "刷新(IMAP fault)")
    time.sleep(4.0)
    err_nodes = dump_nodes()
    shot("05_imap_fault_error.png")
    err_text = all_text(err_nodes)
    imap_err_seen = any(k in err_text for k in ["断开", "失败", "异常", "重试", "同步"])

    # Recover IMAP
    ctrl_post({"imap_mode": "ok"})
    ref = find_node(dump_nodes(), exact_desc="刷新")
    if ref: tap(ref, "刷新(IMAP recover)")
    time.sleep(4.0)
    rec_nodes = dump_nodes()
    imap_recovered = find_node(rec_nodes, text_contains="E2E 收信验收 030") is not None

    # 5b. SMTP drop after DATA terminator -> MUST enter UNKNOWN & NOT auto-resend (count == 1)
    ctrl_post({"smtp_mode": "drop_after_data_dot", "reset_delivered": True})
    nodes = open_composer_and_fill("sink@example.invalid", "FAULT_UNKNOWN_030", "Drop after dot test")
    send_btn = find_node(nodes, exact_text="发送") or find_node(nodes, exact_desc="发送")
    tap(send_btn, "发送(drop_after_dot)")
    time.sleep(1.0)
    conf = find_node(dump_nodes(), exact_text="仍然发送")
    if conf: tap(conf, "仍然发送")

    # Wait 18 seconds to confirm NO automatic resend occurs!
    time.sleep(18.0)
    st = ctrl_get()
    data_count_after_wait = st["smtp_data_count"]

    # Go to Maintenance -> Outbox tab and verify UNKNOWN UI + anti-duplicate dialog
    nodes = ensure_nav("维护", lambda ns: find_node(ns, text_contains="发件") is not None or find_node(ns, text_contains="授权") is not None)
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
    if resend_btn:
        tap(resend_btn, "再次发送…")
        time.sleep(1.0)
        dnodes = dump_nodes()
        anti_dup_dialog = find_node(dnodes, text_contains="可能造成重复投递") is not None
        shot("05_outbox_unknown_confirm.png")
        cancel = find_node(dnodes, exact_text="取消")
        if cancel: tap(cancel, "取消")
        time.sleep(1.0)

    # Confirm count is STILL 1 after cancelling
    st_after_cancel = ctrl_get()

    # 5c. SMTP 451 temporary error once -> auto-retry succeeds and delivers once!
    ctrl_post({"smtp_mode": "temp_fail_451_once", "reset_delivered": True})
    nodes = open_composer_and_fill("sink@example.invalid", "FAULT_451_030", "Retry after 451 test")
    send_btn = find_node(nodes, exact_text="发送") or find_node(nodes, exact_desc="发送")
    tap(send_btn, "发送(451_once)")
    time.sleep(1.0)
    conf = find_node(dump_nodes(), exact_text="仍然发送")
    if conf: tap(conf, "仍然发送")
    # Outbox backoff starts at 15s for retry 1
    time.sleep(22.0)
    st_451 = ctrl_get()

    results["item5_network_faults"] = {
        "imap_error_surfaced": imap_err_seen,
        "imap_recovered": imap_recovered,
        "unknown_smtp_data_count_after_18s": data_count_after_wait,
        "unknown_smtp_data_count_after_cancel": st_after_cancel["smtp_data_count"],
        "unknown_ui_shown": unknown_shown,
        "anti_duplicate_dialog_shown": anti_dup_dialog,
        "smtp_451_temp_fail_sent": st_451["smtp_temp_fail_sent"],
        "smtp_451_delivered_count": len(st_451["delivered"]),
        "passed": imap_recovered and data_count_after_wait == 1 and st_after_cancel["smtp_data_count"] == 1 and anti_dup_dialog and len(st_451["delivered"]) == 1,
    }
    print("ITEM 5:", json.dumps(results["item5_network_faults"], ensure_ascii=False), flush=True)

def main():
    try:
        launch_app(force_stop=False)
        item7_multi_accounts()
        item1_draft_recovery()
        item2_dark_mode()
        item3_rotation()
        item4_large_font()
        item5_network_faults()
    finally:
        out_path = os.path.join(SHOT_DIR, "results_release.json")
        with open(out_path, "w", encoding="utf-8") as f:
            json.dump(results, f, ensure_ascii=False, indent=2)
        print(f"\nSAVED {out_path}", flush=True)

if __name__ == "__main__":
    main()
