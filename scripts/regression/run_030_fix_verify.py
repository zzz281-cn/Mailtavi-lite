"""Targeted post-fix re-verification on isolated emulator-5580:
1. Reader at font_scale=2.0x (recipient badge & '全部回复' button fit without clipping)
2. Inbox UnifiedP0 refresh under IMAP drop_after_login (shows '同步失败：0/1 个主力账号成功')
3. Outbox UNKNOWN state under SMTP drop_after_data_dot:
   - sanitized error message (no raw Okio 'limit=' / 'content=')
   - scroll to reveal '再次发送…', tap it, verify '可能造成重复投递' dialog
   - tap '取消' and verify smtp_data_count remains 1 (no auto-resend)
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
DUMP_XML = os.path.join(os.environ.get("TEMP", "."), "zmail_fix_ui.xml")
CTRL_URL = "http://127.0.0.1:21080"
PKG = "com.zmail.app"
ACT = "com.zmail.app/com.zmail.MainActivity"

results = {}


def adb(*args, check=True):
    r = subprocess.run([ADB, "-s", SERIAL] + list(args), capture_output=True, text=True, encoding="utf-8", errors="replace")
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
    local = os.path.join(SHOT_DIR, name)
    adb("shell", "screencap", "-p", "/sdcard/zmail_fix.png")
    adb("pull", "/sdcard/zmail_fix.png", local)
    adb("shell", "rm", "-f", "/sdcard/zmail_fix.png", check=False)
    print(f"SHOT {name} ({os.path.getsize(local)} B)", flush=True)


def dump_nodes():
    for _ in range(6):
        adb("shell", "rm", "-f", "/sdcard/zmail_fix.xml", check=False)
        out = adb("shell", "uiautomator", "dump", "/sdcard/zmail_fix.xml", check=False)
        if "dumped to" in out:
            if os.path.exists(DUMP_XML):
                os.remove(DUMP_XML)
            adb("pull", "/sdcard/zmail_fix.xml", DUMP_XML, check=False)
            if os.path.exists(DUMP_XML) and os.path.getsize(DUMP_XML) > 0:
                tree = ET.parse(DUMP_XML)
                nodes = []
                for el in tree.getroot().iter("node"):
                    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", el.attrib.get("bounds", ""))
                    if not m:
                        continue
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
    raise RuntimeError("uiautomator dump failed")


def find_node(nodes, *, exact_text=None, text_contains=None, exact_desc=None):
    for n in nodes:
        if exact_text is not None and n["text"] != exact_text:
            continue
        if text_contains is not None and text_contains not in n["text"]:
            continue
        if exact_desc is not None and n["desc"] != exact_desc:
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
        time.sleep(0.6)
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
            adb("shell", "input", "tap", str(tab["cx"]), str(y))
            time.sleep(1.3)
        else:
            back()
    return dump_nodes()


def is_accounts(ns):
    return find_node(ns, exact_desc="分组管理") is not None or find_node(ns, text_contains="还没有添加邮箱账号") is not None


def is_inbox(ns):
    return find_node(ns, text_contains="主力收件箱") is not None and find_node(ns, exact_desc="写邮件") is not None


def is_maint(ns):
    return find_node(ns, text_contains="维护与队列") is not None or find_node(ns, text_contains="发件与写回") is not None


def main():
    try:
        adb("shell", "am", "start", "-W", "-n", ACT)
        time.sleep(2.5)
        nodes = dump_nodes()
        allow = find_node(nodes, exact_text="Allow") or find_node(nodes, exact_text="允许") or find_node(nodes, exact_text="Don't allow")
        if allow:
            tap(allow, "perm")
            time.sleep(0.8)

        # Import alice@example.invalid as P0
        nodes = ensure_nav("账号库", is_accounts)
        if not find_node(nodes, text_contains="alice@example.invalid"):
            b = find_node(nodes, exact_text="批量导入")
            if b:
                tap(b, "批量导入")
            else:
                tap(find_node(nodes, exact_desc="添加账号"), "添加账号")
                it, _ = wait_for(lambda ns: find_node(ns, text_contains="批量导入账号"), timeout=6, desc="FAB")
                tap(it, "批量导入账号")
            _, nodes = wait_for(lambda ns: find_node(ns, text_contains="开始导入"), timeout=10, desc="BatchImport")
            box = max([n for n in nodes if "EditText" in n["cls"]], key=lambda n: n["bounds"][3] - n["bounds"][1])
            tap(box, "paste_box")
            time.sleep(0.3)
            type_ascii("alice@example.invalid----demo-pass----127.0.0.1----21143----127.0.0.1----21025")
            time.sleep(0.4)
            back()
            time.sleep(0.6)
            nodes = dump_nodes()
            p0 = find_node(nodes, exact_text="P0 主力")
            if p0:
                tap(p0, "P0 主力")
                time.sleep(0.3)
                nodes = dump_nodes()
            tap(find_node(nodes, text_contains="开始导入"), "开始导入")
            wait_for(lambda ns: find_node(ns, text_contains="alice@example.invalid") if not find_node(ns, text_contains="批量导入账号") else None, timeout=15, desc="alice")
            time.sleep(1.0)

        # 1. Sync inbox
        nodes = ensure_nav("收件箱", is_inbox)
        tap(find_node(nodes, exact_desc="刷新"), "刷新")
        wait_for(lambda ns: find_node(ns, text_contains="E2E 收信验收 030"), timeout=18, desc="mail")

        # 2. Verify Reader at 2.0x font scale
        print("\n=== VERIFY 1: READER AT 2.0x ===", flush=True)
        adb("shell", "settings", "put", "system", "font_scale", "2.0")
        time.sleep(2.0)
        try:
            inodes = ensure_nav("收件箱", is_inbox)
            mail = find_node(inodes, text_contains="E2E 收信验收 030")
            if not mail:
                otp_chip = find_node(inodes, text_contains="验证码")
                if otp_chip:
                    tap(otp_chip, "验证码 chip")
                    time.sleep(1.0)
                    mail = find_node(dump_nodes(), text_contains="E2E 收信验收 030")
            tap(mail, "open mail 2.0x")
            _, rnodes = wait_for(lambda ns: find_node(ns, exact_text="全部回复"), timeout=10, desc="reader 2.0x")
            time.sleep(1.0)
            rblob = all_text(rnodes)
            shot("04_reader_2.0x_fixed.png")
            results["reader_2x_fixed"] = {
                "recipient_email_visible": "alice@example.invalid" in rblob,
                "reply_all_visible": "全部回复" in rblob,
            }
            print("READER 2.0x:", json.dumps(results["reader_2x_fixed"], ensure_ascii=False), flush=True)
            back()
            time.sleep(0.8)
            all_chip = find_node(dump_nodes(), exact_text="全部")
            if all_chip:
                tap(all_chip, "全部")
                time.sleep(0.5)
        finally:
            adb("shell", "settings", "put", "system", "font_scale", "1.0")
            time.sleep(1.5)

        # 3. Verify IMAP drop_after_login error snackbar on UnifiedP0
        print("\n=== VERIFY 2: IMAP FAILURE SNACKBAR ===", flush=True)
        ctrl_post({"imap_mode": "drop_after_login", "smtp_mode": "ok", "reset_delivered": True})
        nodes = ensure_nav("收件箱", is_inbox)
        tap(find_node(nodes, exact_desc="刷新"), "刷新(drop_after_login)")
        hit_err = None
        err_sample = ""
        for _ in range(12):
            time.sleep(0.45)
            en = dump_nodes()
            b = all_text(en)
            if "同步失败" in b or "0/1" in b:
                hit_err = True
                err_sample = b
                shot("05_imap_fault_error_fixed.png")
                break
        if not hit_err:
            shot("05_imap_fault_error_fixed.png")
            err_sample = all_text(dump_nodes())
        ctrl_post({"imap_mode": "ok"})
        results["imap_fault_snackbar"] = {
            "error_seen": bool(hit_err),
            "sample": err_sample[:400],
        }
        print("IMAP FAULT:", json.dumps(results["imap_fault_snackbar"], ensure_ascii=False), flush=True)

        # 4. Verify SMTP drop_after_data_dot -> sanitized error + anti-dup dialog + count stays 1
        print("\n=== VERIFY 3: OUTBOX UNKNOWN SANITIZED + ANTI-DUP DIALOG ===", flush=True)
        ctrl_post({"smtp_mode": "drop_after_data_dot", "reset_delivered": True})
        nodes = ensure_nav("收件箱", is_inbox)
        tap(find_node(nodes, exact_desc="写邮件"), "写邮件")
        _, nodes = wait_for(lambda ns: find_node(ns, exact_text="发送"), timeout=10, desc="composer")
        edits = sorted([n for n in nodes if "EditText" in n["cls"]], key=lambda e: e["cy"])
        tap(edits[0], "To"); time.sleep(0.25); type_ascii("sink@example.invalid"); time.sleep(0.25)
        tap(edits[1], "Subject"); time.sleep(0.25); type_ascii("FAULT_UNKNOWN_FIX"); time.sleep(0.25)
        tap(edits[2], "Body"); time.sleep(0.25); type_ascii("Sanitized unknown error test"); time.sleep(0.25)
        back()
        time.sleep(0.5)
        nodes = dump_nodes()
        tap(find_node(nodes, exact_text="发送"), "发送(drop_after_dot)")
        time.sleep(1.0)
        conf = find_node(dump_nodes(), exact_text="仍然发送")
        if conf:
            tap(conf, "仍然发送")
        time.sleep(18.0)
        st_before = ctrl_get()

        nodes = ensure_nav("维护", is_maint)
        outbox_tab = find_node(nodes, text_contains="发件")
        if outbox_tab:
            tap(outbox_tab, outbox_tab["text"])
            time.sleep(1.0)
        # Scroll down inside Outbox tab so '再次发送…' is clearly visible above bottom bar
        adb("shell", "input", "swipe", "540", "1700", "540", "800", "350")
        time.sleep(0.9)
        mnodes = dump_nodes()
        mblob = all_text(mnodes)
        shot("05_outbox_unknown_fixed.png")

        leaked_okio = ("limit=" in mblob) or ("content=" in mblob)
        has_clean_reason = "连接提前断开" in mblob
        resend_btn = find_node(mnodes, text_contains="再次发送")
        anti_dup_shown = False
        anti_dup_sample = ""
        if resend_btn:
            tap(resend_btn, resend_btn["text"])
            time.sleep(0.9)
            dnodes = dump_nodes()
            dblob = all_text(dnodes)
            anti_dup_shown = "可能造成重复投递" in dblob
            anti_dup_sample = dblob[:350]
            shot("05_outbox_unknown_confirm.png")
            cancel = find_node(dnodes, exact_text="取消")
            if cancel:
                tap(cancel, "取消")
                time.sleep(1.5)
        st_after = ctrl_get()
        results["outbox_unknown_fixed"] = {
            "smtp_data_count_after_18s": st_before["smtp_data_count"],
            "smtp_data_count_after_cancel": st_after["smtp_data_count"],
            "leaked_okio_fragment": leaked_okio,
            "has_clean_reason": has_clean_reason,
            "resend_button_found": resend_btn is not None,
            "anti_duplicate_dialog_shown": anti_dup_shown,
            "anti_duplicate_sample": anti_dup_sample,
        }
        print("OUTBOX UNKNOWN:", json.dumps(results["outbox_unknown_fixed"], ensure_ascii=False), flush=True)
    finally:
        out_path = os.path.join(SHOT_DIR, "results_fix_verify.json")
        with open(out_path, "w", encoding="utf-8") as f:
            json.dump(results, f, ensure_ascii=False, indent=2)
        print(f"SAVED {out_path}", flush=True)


if __name__ == "__main__":
    main()
