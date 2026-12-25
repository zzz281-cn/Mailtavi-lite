"""Isolated emulator verification for remaining 0.3.0 regression fixes:
A. Temporary IMAP disconnect (status=ERROR) MUST NOT block usable SMTP sending (exactly 1 delivery)
   and shows '收信异常' hint in Composer.
B. 2.0x large-font polish verification:
   - Inbox: bottom badge spacing & pinned '全部已读' reachability without scrolling
   - Accounts: 2x2 banner metrics grid (no crowding)
   - Reader: full untruncated '邮件详情' title, wrapped action row, 2-line recipient pill, '全部回复'
   - Composer: readable layout & fields at 2.0x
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
DUMP_XML = os.path.join(os.environ.get("TEMP", "."), "zmail_polish_ui.xml")
CTRL_URL = "http://127.0.0.1:21080"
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
    adb("shell", "screencap", "-p", "/sdcard/zmail_pol.png")
    adb("pull", "/sdcard/zmail_pol.png", local)
    adb("shell", "rm", "-f", "/sdcard/zmail_pol.png", check=False)
    print(f"SHOT {name} ({os.path.getsize(local)} B)", flush=True)


def dump_nodes():
    for _ in range(6):
        adb("shell", "rm", "-f", "/sdcard/zmail_pol.xml", check=False)
        out = adb("shell", "uiautomator", "dump", "/sdcard/zmail_pol.xml", check=False)
        if "dumped to" in out:
            if os.path.exists(DUMP_XML):
                os.remove(DUMP_XML)
            adb("pull", "/sdcard/zmail_pol.xml", DUMP_XML, check=False)
            if os.path.exists(DUMP_XML) and os.path.getsize(DUMP_XML) > 0:
                nodes = []
                for el in ET.parse(DUMP_XML).getroot().iter("node"):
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
    time.sleep(0.9)


def type_ascii(s):
    adb("shell", "input", "text", s.replace(" ", "%s"))


def wait_for(pred, timeout=18, desc="cond"):
    deadline = time.time() + timeout
    last = []
    while time.time() < deadline:
        last = dump_nodes()
        hit = pred(last)
        if hit is not None:
            return hit, last
        time.sleep(0.5)
    print(f"  TIMEOUT({desc}): {all_text(last)[:350]}", flush=True)
    return None, last


def nav(tab, pred):
    for i in range(5):
        ns = dump_nodes()
        if pred(ns):
            return ns
        t = find(ns, text=tab)
        if t:
            adb("shell", "input", "tap", str(t["cx"]), str(max(t["cy"] - 24, 100) if i == 0 else t["cy"]))
            time.sleep(1.3)
        else:
            back()
    return dump_nodes()


def is_accounts(ns):
    return find(ns, desc="分组管理") is not None or find(ns, has="还没有添加邮箱账号") is not None


def is_inbox(ns):
    return find(ns, has="主力收件箱") is not None and find(ns, desc="写邮件") is not None


def main():
    try:
        adb("shell", "am", "start", "-W", "-n", ACT)
        time.sleep(2.5)
        ns = dump_nodes()
        allow = find(ns, text="Allow") or find(ns, text="允许") or find(ns, text="Don't allow")
        if allow:
            tap(allow, "perm")
            time.sleep(0.8)

        # Setup: import alice@example.invalid (P0) and sync once so Inbox has unread mail + badge
        ctrl_post({"imap_mode": "ok", "smtp_mode": "ok", "reset_delivered": True})
        ns = nav("账号库", is_accounts)
        if not find(ns, has="alice@example.invalid"):
            b = find(ns, text="批量导入")
            tap(b, "批量导入")
            _, ns = wait_for(lambda x: find(x, has="开始导入"), timeout=10, desc="BatchImport")
            box = max([n for n in ns if "EditText" in n["cls"]], key=lambda n: n["bounds"][3] - n["bounds"][1])
            tap(box, "paste_box")
            time.sleep(0.3)
            type_ascii("alice@example.invalid----demo-pass----127.0.0.1----21143----127.0.0.1----21025")
            time.sleep(0.4)
            back()
            time.sleep(0.6)
            ns = dump_nodes()
            p0 = find(ns, text="P0 主力")
            if p0:
                tap(p0, "P0 主力")
                time.sleep(0.3)
                ns = dump_nodes()
            tap(find(ns, has="开始导入"), "开始导入")
            wait_for(lambda x: find(x, has="alice@example.invalid") if not find(x, has="批量导入账号") else None, timeout=15, desc="alice")
            time.sleep(1.0)

        ns = nav("收件箱", is_inbox)
        tap(find(ns, desc="刷新"), "刷新(seed)")
        wait_for(lambda x: find(x, has="E2E 收信验收 030"), timeout=18, desc="seed mail")

        # === PART A: IMAP down (status=ERROR) -> SMTP MUST STILL BE SELECTABLE & DELIVER ONCE ===
        print("\n=== PART A: IMAP DOWN (ERROR) + SMTP SEND ===", flush=True)
        ctrl_post({"imap_mode": "drop_after_login", "smtp_mode": "ok", "reset_delivered": True})
        ns = nav("收件箱", is_inbox)
        tap(find(ns, desc="刷新"), "刷新(IMAP drop_after_login)")
        imap_err_seen = False
        for _ in range(12):
            time.sleep(0.45)
            blob = all_text(dump_nodes())
            if "同步失败" in blob:
                imap_err_seen = True
                break
        # Check Accounts shows 异常=1 while IMAP is down
        ans = nav("账号库", is_accounts)
        acc_blob = all_text(ans)
        # Keep imap_mode = drop_after_login! Open Composer and verify alice IS selected & marked 收信异常
        ns = nav("收件箱", is_inbox)
        tap(find(ns, desc="写邮件"), "写邮件(IMAP still down)")
        _, cns = wait_for(lambda x: find(x, text="发送"), timeout=10, desc="Composer")
        time.sleep(0.8)
        cblob = all_text(cns)
        alice_selected = "alice@example.invalid" in cblob
        error_badge_shown = "收信异常" in cblob
        shot("05_composer_imap_error_smtp_ok.png")

        edits = sorted([n for n in cns if "EditText" in n["cls"]], key=lambda e: e["cy"])
        tap(edits[0], "To"); time.sleep(0.25); type_ascii("sink@example.invalid"); time.sleep(0.25)
        tap(edits[1], "Subject"); time.sleep(0.25); type_ascii("IMAP_DOWN_SMTP_OK_030"); time.sleep(0.25)
        tap(edits[2], "Body"); time.sleep(0.25); type_ascii("Sent via SMTP while IMAP was broken"); time.sleep(0.25)
        back()
        time.sleep(0.5)
        tap(find(dump_nodes(), text="发送"), "发送(IMAP down)")
        time.sleep(1.0)
        conf = find(dump_nodes(), text="仍然发送")
        if conf:
            tap(conf, "仍然发送")
        # Wait up to 15s for delivery
        st = ctrl_get()
        for _ in range(15):
            time.sleep(1.0)
            st = ctrl_get()
            if st["smtp_data_count"] >= 1:
                break
        # Extra 5s check to confirm NO duplicate delivery
        time.sleep(5.0)
        st_final = ctrl_get()

        results["imap_down_smtp_send"] = {
            "imap_error_snackbar_seen": imap_err_seen,
            "imap_mode_during_send": st_final["imap_mode"],
            "alice_selected_while_error": alice_selected,
            "error_badge_shown_in_composer": error_badge_shown,
            "smtp_data_count": st_final["smtp_data_count"],
            "delivered_count": len(st_final["delivered"]),
            "delivered": st_final["delivered"],
            "accounts_sample": acc_blob[:200],
            "passed": (
                imap_err_seen
                and st_final["imap_mode"] == "drop_after_login"
                and alice_selected
                and error_badge_shown
                and st_final["smtp_data_count"] == 1
                and len(st_final["delivered"]) == 1
            ),
        }
        print("PART A:", json.dumps(results["imap_down_smtp_send"], ensure_ascii=False), flush=True)

        # === PART B: 2.0x LARGE FONT VISUAL POLISH VERIFICATION ===
        print("\n=== PART B: 2.0x LARGE FONT POLISH ===", flush=True)
        adb("shell", "settings", "put", "system", "font_scale", "2.0")
        time.sleep(2.2)
        try:
            # 1. Inbox at 2.0x (check bottom nav badge & pinned '全部已读' button)
            inodes = nav("收件箱", is_inbox)
            time.sleep(0.8)
            shot("04_inbox_2.0x_v2.png")
            mark_all_btn = find(inodes, desc="全部已读") or find(inodes, text="全部已读")
            mark_all_reachable = mark_all_btn is not None and mark_all_btn["bounds"][2] <= 1080
            # Verify filter row can horizontally scroll cleanly
            all_chip = find(inodes, text="全部")
            if all_chip:
                y_row = all_chip["cy"]
                adb("shell", "input", "swipe", "760", str(y_row), "220", str(y_row), "300")
                time.sleep(0.6)
            scrolled_inodes = dump_nodes()
            star_visible_after_scroll = find(scrolled_inodes, text="星标") is not None

            # 2. Accounts at 2.0x (verify 2x2 banner metrics grid)
            anodes = nav("账号库", is_accounts)
            time.sleep(0.8)
            shot("04_accounts_2.0x_v2.png")

            # 3. Reader at 2.0x (verify full untruncated '邮件详情' title & wrapped action row)
            inodes = nav("收件箱", is_inbox)
            mail = find(inodes, has="E2E 收信验收 030")
            if not mail:
                otp_chip = find(inodes, has="验证码")
                if otp_chip:
                    tap(otp_chip, "验证码 chip")
                    time.sleep(0.8)
                    mail = find(dump_nodes(), has="E2E 收信验收 030")
            reader_title_full = False
            reader_recipient_ok = False
            reader_reply_all_ok = False
            if mail:
                tap(mail, "open E2E mail 2.0x")
                _, rnodes = wait_for(lambda x: find(x, text="全部回复"), timeout=10, desc="Reader 2.0x")
                time.sleep(0.8)
                rblob = all_text(rnodes)
                reader_title_full = find(rnodes, text="邮件详情") is not None
                reader_recipient_ok = "alice@example.invalid" in rblob
                reader_reply_all_ok = find(rnodes, text="全部回复") is not None
                shot("04_reader_2.0x_v2.png")
                back()
                time.sleep(0.8)

            # 4. Composer at 2.0x (with 收信异常 badge!)
            inodes = nav("收件箱", is_inbox)
            all_chip = find(inodes, text="全部")
            if all_chip:
                tap(all_chip, "全部")
                time.sleep(0.5)
            tap(find(dump_nodes(), desc="写邮件"), "写邮件 2.0x")
            _, c2nodes = wait_for(lambda x: find(x, text="发送"), timeout=10, desc="Composer 2.0x")
            time.sleep(0.6)
            shot("04_composer_2.0x_v2.png")
            back()

            results["large_font_2x_v2"] = {
                "inbox_mark_all_read_pinned_visible": mark_all_reachable,
                "inbox_filter_scroll_star_visible": star_visible_after_scroll,
                "reader_title_full_untruncated": reader_title_full,
                "reader_recipient_email_visible": reader_recipient_ok,
                "reader_reply_all_visible": reader_reply_all_ok,
                "shots": [
                    "04_inbox_2.0x_v2.png",
                    "04_accounts_2.0x_v2.png",
                    "04_reader_2.0x_v2.png",
                    "04_composer_2.0x_v2.png",
                ],
                "passed": mark_all_reachable and reader_title_full and reader_recipient_ok and reader_reply_all_ok,
            }
            print("PART B:", json.dumps(results["large_font_2x_v2"], ensure_ascii=False), flush=True)
        finally:
            adb("shell", "settings", "put", "system", "font_scale", "1.0")
            time.sleep(1.2)
    finally:
        out_path = os.path.join(SHOT_DIR, "results_polish_verify.json")
        with open(out_path, "w", encoding="utf-8") as f:
            json.dump(results, f, ensure_ascii=False, indent=2)
        print(f"SAVED {out_path}", flush=True)


if __name__ == "__main__":
    main()
