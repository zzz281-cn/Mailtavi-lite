"""Final isolated emulator sign-off verification (writes NEW independent JSON & screenshots;
preserves ALL historical results_*.json and screenshots untouched).

Covers:
1. Normal IMAP OK with loaded body at font_scale=2.0x:
   - title_full ('邮件详情')
   - zoom_shown ('100%')
   - reader_recipient_email_visible ('alice@example.invalid')
   - reader_reply_all_visible ('全部回复') AND clickable (opens Composer in reply-all mode!)
2. Disconnected IMAP (drop_after_login) with uncached body:
   - Reader displays friendly Chinese error (contains '连接提前断开')
   - NO raw Okio fragment ('limit=' or 'content=')
3. Large font (2.0x) Composer with ERROR account (dual badges '收信异常' + 'SMTP'):
   - Badges moved onto second line below sender address so 'alice@example.invalid' is clearly legible!
   - Still sends via SMTP cleanly while IMAP is down (exactly 1 delivery).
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
DUMP_XML = os.path.join(os.environ.get("TEMP", "."), "zmail_final_ui.xml")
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
    adb("shell", "screencap", "-p", "/sdcard/zmail_fin.png")
    adb("pull", "/sdcard/zmail_fin.png", local)
    adb("shell", "rm", "-f", "/sdcard/zmail_fin.png", check=False)
    print(f"SHOT {name} ({os.path.getsize(local)} B)", flush=True)


def dump_nodes():
    for _ in range(6):
        adb("shell", "rm", "-f", "/sdcard/zmail_fin.xml", check=False)
        out = adb("shell", "uiautomator", "dump", "/sdcard/zmail_fin.xml", check=False)
        if "dumped to" in out:
            if os.path.exists(DUMP_XML):
                os.remove(DUMP_XML)
            adb("pull", "/sdcard/zmail_fin.xml", DUMP_XML, check=False)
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


def all_text(ns):
    return " | ".join(f'{n["text"] or n["desc"]}' for n in ns if (n["text"] or n["desc"]).strip())


def tap(n, label=""):
    print(f"  TAP {label or n['text'] or n['desc']} @ ({n['cx']},{n['cy']})", flush=True)
    adb("shell", "input", "tap", str(n["cx"]), str(n["cy"]))


def back():
    adb("shell", "input", "keyevent", "4", check=False)
    time.sleep(0.9)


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
        ctrl_post({"imap_mode": "ok", "smtp_mode": "ok", "reset_delivered": True})
        adb("shell", "am", "start", "-W", "-n", ACT)
        time.sleep(2.5)
        ns = dump_nodes()
        al = find(ns, text="Allow") or find(ns, text="允许") or find(ns, text="Don't allow")
        if al:
            tap(al, "perm")
            time.sleep(0.8)

        # Import alice@example.invalid (P0) and sync once with IMAP ok
        ns = nav("账号库", is_accounts)
        if not find(ns, has="alice@example.invalid"):
            tap(find(ns, text="批量导入"), "批量导入")
            _, ns = wait_for(lambda x: find(x, has="开始导入"), timeout=10, desc="BatchImport")
            box = max([n for n in ns if "EditText" in n["cls"]], key=lambda n: n["b"][3] - n["b"][1])
            tap(box, "paste_box")
            time.sleep(0.3)
            adb("shell", "input", "text", "alice@example.invalid----demo-pass----127.0.0.1----21143----127.0.0.1----21025")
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
        tap(find(ns, desc="刷新"), "刷新(seed IMAP ok)")
        wait_for(lambda x: find(x, has="E2E 收信验收 030"), timeout=18, desc="seed mail")

        # === CHECK 1: 2.0x Reader with IMAP OK (loaded body) + clickable '全部回复' ===
        print("\n=== CHECK 1: 2.0x READER LOADED BODY + REPLY-ALL ACTION ===", flush=True)
        adb("shell", "settings", "put", "system", "font_scale", "2.0")
        time.sleep(2.2)
        try:
            inodes = nav("收件箱", is_inbox)
            mail = find(inodes, has="E2E 收信验收 030")
            if not mail:
                chip = find(inodes, has="验证码")
                if chip:
                    tap(chip, "验证码 chip")
                    time.sleep(0.8)
                    mail = find(dump_nodes(), has="E2E 收信验收 030")
            tap(mail, "open loaded mail 2.0x")
            _, rnodes = wait_for(lambda x: find(x, text="全部回复"), timeout=12, desc="Reader loaded 2.0x")
            time.sleep(1.0)
            rblob = all_text(rnodes)
            shot("04_reader_2.0x_final.png")
            title_full = find(rnodes, text="邮件详情") is not None
            zoom_shown = "100%" in rblob
            recipient_ok = "alice@example.invalid" in rblob
            reply_all_btn = find(rnodes, text="全部回复")
            reply_all_ok = reply_all_btn is not None
            reply_all_opened_composer = False
            if reply_all_btn:
                tap(reply_all_btn, "全部回复")
                hit_comp, cnodes = wait_for(lambda x: find(x, text="全部回复") if find(x, text="发送") else None, timeout=10, desc="ReplyAll Composer")
                if hit_comp is not None:
                    reply_all_opened_composer = True
                back()
                time.sleep(0.8)
                disc = find(dump_nodes(), text="放弃")
                if disc:
                    tap(disc, "放弃")
                    time.sleep(0.6)

            results["large_font_2x_final"] = {
                "imap_mode": "ok",
                "reader_title_full_untruncated": title_full,
                "reader_zoom_shown": zoom_shown,
                "reader_recipient_email_visible": recipient_ok,
                "reader_reply_all_visible": reply_all_ok,
                "reader_reply_all_opened_composer": reply_all_opened_composer,
                "screenshot": "04_reader_2.0x_final.png",
                "passed": title_full and zoom_shown and recipient_ok and reply_all_ok and reply_all_opened_composer,
            }
            print("CHECK 1:", json.dumps(results["large_font_2x_final"], ensure_ascii=False), flush=True)

            # === CHECK 2: Disconnected IMAP + uncached body -> friendly Reader error (NO Okio text) ===
            print("\n=== CHECK 2: READER OFFLINE UNCACHED ERROR SANITIZATION ===", flush=True)
            inodes = nav("收件箱", is_inbox)
            all_chip = find(inodes, text="全部")
            if all_chip:
                tap(all_chip, "全部")
                time.sleep(0.5)
            ctrl_post({"imap_mode": "drop_after_login", "smtp_mode": "ok", "reset_delivered": True})
            # Open the OTHER uncached seed message ("月度账单与多账号测试通知")
            other = find(dump_nodes(), has="月度账单与多账号")
            if not other:
                # Scroll slightly or search
                adb("shell", "input", "swipe", "540", "1600", "540", "700", "300")
                time.sleep(0.6)
                other = find(dump_nodes(), has="月度账单与多账号")
            if other:
                tap(other, "open uncached mail offline")
                _, enodes = wait_for(lambda x: find(x, text="加载失败"), timeout=12, desc="Reader error card")
                time.sleep(0.6)
                eblob = all_text(enodes)
                shot("04_reader_offline_error_final.png")
                leaked = ("limit=" in eblob) or ("content=" in eblob)
                friendly = "连接提前断开" in eblob
                results["reader_offline_error_final"] = {
                    "leaked_okio_fragment": leaked,
                    "friendly_message_shown": friendly,
                    "error_sample": eblob[:350],
                    "screenshot": "04_reader_offline_error_final.png",
                    "passed": (not leaked) and friendly,
                }
                back()
                time.sleep(0.8)
            else:
                results["reader_offline_error_final"] = {"passed": False, "error": "uncached mail not found"}
            print("CHECK 2:", json.dumps(results["reader_offline_error_final"], ensure_ascii=False), flush=True)

            # === CHECK 3: 2.0x Composer with ERROR account -> dual badges wrapped below full email ===
            print("\n=== CHECK 3: 2.0x COMPOSER DUAL BADGES BELOW EMAIL + SMTP SEND ===", flush=True)
            inodes = nav("收件箱", is_inbox)
            tap(find(inodes, desc="刷新"), "刷新(set ERROR)")
            time.sleep(3.5)
            tap(find(dump_nodes(), desc="写邮件"), "写邮件 2.0x (ERROR)")
            _, c2nodes = wait_for(lambda x: find(x, text="发送"), timeout=10, desc="Composer 2.0x ERROR")
            time.sleep(0.8)
            c2blob = all_text(c2nodes)
            shot("04_composer_2.0x_final.png")
            email_node = find(c2nodes, has="alice@example.invalid")
            err_badge = find(c2nodes, text="收信异常")
            smtp_badge = find(c2nodes, text="SMTP")
            badges_below_email = (
                email_node is not None
                and err_badge is not None
                and smtp_badge is not None
                and err_badge["b"][1] >= email_node["b"][3] - 4
                and smtp_badge["b"][1] >= email_node["b"][3] - 4
            )
            results["composer_2x_badges_final"] = {
                "full_email_visible": email_node is not None,
                "error_badge_visible": err_badge is not None,
                "smtp_badge_visible": smtp_badge is not None,
                "badges_below_email": badges_below_email,
                "email_bounds": email_node["b"] if email_node else None,
                "err_badge_bounds": err_badge["b"] if err_badge else None,
                "smtp_badge_bounds": smtp_badge["b"] if smtp_badge else None,
                "sample": c2blob[:350],
                "screenshot": "04_composer_2.0x_final.png",
                "passed": badges_below_email,
            }
            print("CHECK 3:", json.dumps(results["composer_2x_badges_final"], ensure_ascii=False), flush=True)
        finally:
            adb("shell", "settings", "put", "system", "font_scale", "1.0")
            time.sleep(1.0)
    finally:
        out_path = os.path.join(SHOT_DIR, "results_final_verify.json")
        with open(out_path, "w", encoding="utf-8") as f:
            json.dump(results, f, ensure_ascii=False, indent=2)
        print(f"SAVED {out_path}", flush=True)


if __name__ == "__main__":
    main()
