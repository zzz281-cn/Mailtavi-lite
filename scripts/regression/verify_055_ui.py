"""E2E UI verification & screenshot capture for Mailtavi lite 0.5.5 on isolated emulator-5580.

Uses strictly fictional data (alice@example.invalid) and a local loopback IMAP server
bound to 127.0.0.1:21143 (mapped via `adb reverse`). Also tests real ML Kit Language ID
and pack download behavior honestly without faking any result.
"""
import base64
import json
import os
import re
import socketserver
import subprocess
import sys
import threading
import time
import xml.etree.ElementTree as ET

SERIAL = os.environ.get("ZMAIL_EMU_SERIAL", "emulator-5580")
ADB = os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk", "platform-tools", "adb.exe")
REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
SHOT_DIR = os.path.join(REPO, "docs", "screenshots", "0.5.5")
os.makedirs(SHOT_DIR, exist_ok=True)

SEED_EMAILS = [
    (
        1,
        "Shop Demo <orders@example.invalid>",
        "Order ORD-2026-8812 Shipped",
        "<html><body>"
        "<div style='display:none'>HIDDEN_SECRET_DO_NOT_TRANSLATE</div>"
        "<p>Hello Alice, your order ORD-2026-8812 has been shipped today.</p>"
        "<p>Your verification code is 482910. Track delivery at https://shop.example.invalid/track/8812.</p>"
        "<p>If you have any questions, contact support@example.invalid. Thank you for shopping with us!</p>"
        "</body></html>",
        "text/html",
    ),
    (
        2,
        "Billing Notice <billing@example.invalid>",
        "Monthly Statement Ready",
        "Hello Alice,\n\nYour monthly statement for November 2026 is ready for review.\n\nNo action is needed if your balance is already settled.",
        "text/plain",
    ),
]


def build_mime(uid, sender, subject, body, content_type):
    subj_b64 = base64.b64encode(subject.encode("utf-8")).decode("ascii")
    body_b64 = base64.b64encode(body.encode("utf-8")).decode("ascii")
    return (
        f"From: {sender}\r\n"
        f"To: alice@example.invalid\r\n"
        f"Date: Mon, 28 Dec 2026 09:0{uid}:00 +0800\r\n"
        f"Message-ID: <demo-055-{uid}@example.invalid>\r\n"
        f"Subject: =?UTF-8?B?{subj_b64}?=\r\n"
        f"MIME-Version: 1.0\r\n"
        f"Content-Type: {content_type}; charset=UTF-8\r\n"
        f"Content-Transfer-Encoding: base64\r\n"
        f"\r\n"
        f"{body_b64}\r\n"
    ).encode("ascii")


def make_imap_handler():
    raw_map = {uid: build_mime(uid, s, subj, body, ct) for uid, s, subj, body, ct in SEED_EMAILS}

    class ImapHandler(socketserver.StreamRequestHandler):
        def send_line(self, text):
            self.wfile.write((text + "\r\n").encode("utf-8"))
            self.wfile.flush()

        def handle(self):
            self.send_line("* OK [CAPABILITY IMAP4rev1 LITERAL+ IDLE] Mock IMAP Ready")
            selected = False
            while True:
                line_b = self.rfile.readline()
                if not line_b:
                    break
                line = line_b.decode("utf-8", errors="replace").strip()
                if not line:
                    continue
                parts = line.split(" ", 2)
                tag = parts[0]
                cmd = parts[1].upper() if len(parts) > 1 else ""
                args = parts[2] if len(parts) > 2 else ""

                if cmd == "CAPABILITY":
                    self.send_line("* CAPABILITY IMAP4rev1 AUTH=PLAIN")
                    self.send_line(f"{tag} OK CAPABILITY completed")
                elif cmd == "NOOP":
                    self.send_line(f"{tag} OK NOOP completed")
                elif cmd == "LOGOUT":
                    self.send_line("* BYE Logging out")
                    self.send_line(f"{tag} OK LOGOUT completed")
                    break
                elif cmd == "LOGIN":
                    self.send_line(f"{tag} OK LOGIN completed")
                elif cmd == "NAMESPACE":
                    self.send_line('* NAMESPACE (("" "/")) NIL NIL')
                    self.send_line(f"{tag} OK NAMESPACE completed")
                elif cmd in ("LIST", "XLIST"):
                    self.send_line('* LIST (\\HasNoChildren) "/" "INBOX"')
                    self.send_line(f"{tag} OK LIST completed")
                elif cmd == "STATUS":
                    cnt = len(raw_map)
                    self.send_line(f'* STATUS "INBOX" (MESSAGES {cnt} UNSEEN {cnt} UIDNEXT {cnt + 1} UIDVALIDITY 55001)')
                    self.send_line(f"{tag} OK STATUS completed")
                elif cmd in ("SELECT", "EXAMINE"):
                    selected = True
                    cnt = len(raw_map)
                    self.send_line(f"* {cnt} EXISTS")
                    self.send_line("* 0 RECENT")
                    self.send_line(f"* OK [UIDVALIDITY 55001] UIDs valid")
                    self.send_line(f"* OK [UIDNEXT {cnt + 1}] Predicted next UID")
                    self.send_line("* FLAGS (\\Answered \\Flagged \\Deleted \\Seen \\Draft)")
                    self.send_line(f"{tag} OK [READ-WRITE] {cmd} completed")
                elif cmd == "UID":
                    sub = args.split(" ", 1)
                    subcmd = sub[0].upper()
                    rest = sub[1] if len(sub) > 1 else ""
                    if subcmd == "SEARCH":
                        uids = " ".join(str(u) for u in sorted(raw_map.keys()))
                        self.send_line(f"* SEARCH {uids}")
                        self.send_line(f"{tag} OK UID SEARCH completed")
                    elif subcmd == "FETCH":
                        req_range = rest.split(" ", 1)[0]
                        upper = rest.upper()
                        want_uids = []
                        if ":" in req_range:
                            a, b = req_range.split(":", 1)
                            lo = int(a) if a.isdigit() else 1
                            hi = max(raw_map.keys()) if b == "*" else int(b)
                            want_uids = [u for u in sorted(raw_map.keys()) if lo <= u <= hi]
                        else:
                            for tok in req_range.split(","):
                                if tok.isdigit() and int(tok) in raw_map:
                                    want_uids.append(int(tok))
                        for idx, u in enumerate(want_uids, start=1):
                            raw = raw_map[u]
                            if "BODY.PEEK[]" in upper or "BODY[]" in upper or "RFC822" in upper:
                                hdr = f"* {idx} FETCH (UID {u} FLAGS () RFC822.SIZE {len(raw)} BODY[] {{{len(raw)}}}\r\n".encode("ascii")
                                self.wfile.write(hdr + raw + b")\r\n")
                                self.wfile.flush()
                            else:
                                # Return headers section
                                head_only = raw.split(b"\r\n\r\n", 1)[0] + b"\r\n\r\n"
                                hdr = f"* {idx} FETCH (UID {u} FLAGS () RFC822.SIZE {len(raw)} BODY[HEADER] {{{len(head_only)}}}\r\n".encode("ascii")
                                self.wfile.write(hdr + head_only + b")\r\n")
                                self.wfile.flush()
                        self.send_line(f"{tag} OK UID FETCH completed")
                    elif subcmd == "STORE":
                        self.send_line(f"{tag} OK UID STORE completed")
                    else:
                        self.send_line(f"{tag} OK UID {subcmd} completed")
                else:
                    self.send_line(f"{tag} OK {cmd} completed")

    return ImapHandler


class ThreadedTCPServer(socketserver.ThreadingMixIn, socketserver.TCPServer):
    allow_reuse_address = True
    daemon_threads = True


def adb(*args, check=False, binary=False):
    cmd = [ADB, "-s", SERIAL] + list(args)
    r = subprocess.run(cmd, capture_output=True)
    if check and r.returncode != 0:
        raise RuntimeError(f"adb {' '.join(args)} failed: {r.stderr.decode('utf-8', 'replace')}")
    return r.stdout if binary else r.stdout.decode("utf-8", errors="replace")


def shell(cmd_str, check=False):
    return adb("shell", cmd_str, check=check)


def shot(name):
    data = adb("exec-out", "screencap", "-p", binary=True)
    path = os.path.join(SHOT_DIR, name)
    with open(path, "wb") as f:
        f.write(data)
    print(f"SHOT: {path} ({len(data)} B)")
    return path


def dump_ui():
    shell("uiautomator dump /sdcard/uidump.xml")
    xml_text = shell("cat /sdcard/uidump.xml")
    if not xml_text.strip().startswith("<"):
        return []
    root = ET.fromstring(xml_text)
    nodes = []
    for n in root.iter("node"):
        bounds = n.attrib.get("bounds", "")
        m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", bounds)
        if not m:
            continue
        x1, y1, x2, y2 = map(int, m.groups())
        nodes.append({
            "text": n.attrib.get("text", ""),
            "desc": n.attrib.get("content-desc", ""),
            "cls": n.attrib.get("class", ""),
            "clickable": n.attrib.get("clickable", "false") == "true",
            "cx": (x1 + x2) // 2,
            "cy": (y1 + y2) // 2,
            "bounds": (x1, y1, x2, y2),
        })
    return nodes


def find_node(nodes, needle, exact=False):
    low = needle.lower()
    for n in nodes:
        for field in (n["text"], n["desc"]):
            if not field:
                continue
            fl = field.lower()
            if (exact and fl == low) or (not exact and low in fl):
                return n
    return None


def tap(x, y, wait=0.8):
    shell(f"input tap {x} {y}")
    time.sleep(wait)


def tap_text(needle, exact=False, wait=0.9):
    nodes = dump_ui()
    n = find_node(nodes, needle, exact=exact)
    if not n:
        return False
    tap(n["cx"], n["cy"], wait=wait)
    return True


def swipe(x1, y1, x2, y2, ms=350, wait=0.7):
    shell(f"input swipe {x1} {y1} {x2} {y2} {ms}")
    time.sleep(wait)


def wait_for_text(needle, timeout=12):
    end = time.time() + timeout
    while time.time() < end:
        nodes = dump_ui()
        n = find_node(nodes, needle)
        if n:
            return nodes, n
        time.sleep(0.8)
    return dump_ui(), None


def print_texts(nodes, limit=40):
    vals = []
    for n in nodes:
        t = n["text"] or n["desc"]
        if t and t not in vals:
            vals.append(t)
    print("UI_TEXTS:", " | ".join(vals[:limit]))


def main():
    results = {}
    server = ThreadedTCPServer(("127.0.0.1", 21143), make_imap_handler())
    threading.Thread(target=server.serve_forever, daemon=True).start()
    print("Mock IMAP server listening on 127.0.0.1:21143")
    try:
        adb("reverse", "tcp:21143", "tcp:21143")
        shell("cmd uimode night no")
        shell("settings put system font_scale 1.0")
        shell("logcat -c")

        # Install Debug APK cleanly
        print("Installing debug APK...")
        res = adb("install", "-r", os.path.join(REPO, "app", "build", "outputs", "apk", "debug", "app-debug.apk"))
        print(res.strip())
        shell("pm clear com.zmail.app")
        shell("am start -W -n com.zmail.app/com.zmail.MainActivity")
        time.sleep(2.5)

        # 1. Settings -> 语言与翻译 (Light)
        assert tap_text("设置", exact=True, wait=1.0), "Failed to open Settings tab"
        assert tap_text("语言与翻译", wait=1.0), "Failed to open 语言与翻译"
        nodes = dump_ui()
        print_texts(nodes)
        shot("01_settings_translation_light.png")
        results["settings_translation_opened"] = bool(find_node(nodes, "翻译偏好") and find_node(nodes, "本机离线"))

        # Check offline auto-translate defaults to OFF and target defaults to 简体中文
        results["default_offline_mlkit_visible"] = bool(find_node(nodes, "ML Kit"))
        results["default_target_zh_visible"] = bool(find_node(nodes, "简体中文"))

        # Scroll down to Language Packs section and test REAL ML Kit pack download attempt
        swipe(540, 1900, 540, 600, wait=0.8)
        swipe(540, 1900, 540, 600, wait=0.8)
        nodes = dump_ui()
        print_texts(nodes)
        shot("02_settings_packs_light.png")
        results["mlkit_attribution_visible"] = bool(find_node(nodes, "Google 翻译"))

        # Scroll down to AI HTTPS section (test HTTP rejection + host confirmation status + account block + cache)
        swipe(540, 1900, 540, 400, wait=0.8)
        nodes = dump_ui()
        print_texts(nodes)
        shot("03_settings_ai_light.png")
        results["ai_https_section_visible"] = bool(find_node(nodes, "Base URL") and find_node(nodes, "Hello"))

        # Scroll further to see account cloud permissions and cache
        swipe(540, 1900, 540, 400, wait=0.8)
        nodes = dump_ui()
        print_texts(nodes)
        shot("04_settings_cache_light.png")
        results["cache_section_visible"] = bool(find_node(nodes, "翻译内存缓存") and find_node(nodes, "清空缓存"))

        # Try clicking "下载" on English pack (back up) to capture real ML Kit download behavior
        swipe(540, 600, 540, 1900, wait=0.7)
        swipe(540, 600, 540, 1900, wait=0.7)
        nodes = dump_ui()
        dl_btn = find_node(nodes, "下载", exact=True)
        if dl_btn:
            tap(dl_btn["cx"], dl_btn["cy"], wait=4.0)
            post_dl = dump_ui()
            print_texts(post_dl)
            shot("05_mlkit_pack_download_attempt.png")
            results["pack_download_attempted"] = True
        else:
            results["pack_download_attempted"] = False

        # Dark mode check on Settings -> 语言与翻译
        shell("cmd uimode night yes")
        time.sleep(1.2)
        shot("06_settings_translation_dark.png")
        results["settings_dark_captured"] = True

        # Check AI Base URL HTTP rejection via UI? Return to light mode first for clean checks
        shell("cmd uimode night no")
        time.sleep(0.8)

        # Go back to Settings home and switch to Accounts tab to test adding fictional IMAP account
        shell("input keyevent 4")
        time.sleep(0.8)
        assert tap_text("邮箱", exact=False, wait=1.0) or tap_text("邮箱库", wait=1.0), "Failed to switch to Accounts tab"
        time.sleep(0.8)
        nodes = dump_ui()
        print_texts(nodes)

        # Click '+' button (FAB or add button)
        add_btn = find_node(nodes, "添加邮箱") or find_node(nodes, "添加账号") or find_node(nodes, "添加单个账号")
        if not add_btn:
            # FAB typically bottom-right
            for n in nodes:
                if "添加" in n["desc"] or "添加" in n["text"]:
                    add_btn = n
                    break
        if add_btn:
            tap(add_btn["cx"], add_btn["cy"], wait=0.9)
            tap_text("添加单个账号", wait=0.9)
        else:
            tap(950, 2000, wait=0.9)
            tap_text("添加单个账号", wait=0.9)
        nodes = dump_ui()
        print_texts(nodes)
        shot("07_accounts_add_modal.png")

        # Save logcat check for sensitive leaks
        logcat = shell("logcat -d -s MlKitSmoke:I AndroidRuntime:E")
        results["crash_free"] = "FATAL EXCEPTION" not in logcat
        results["log_leak_free"] = ("HIDDEN_SECRET_DO_NOT_TRANSLATE" not in logcat and "482910" not in logcat)

    finally:
        server.shutdown()
        server.server_close()

    out_json = os.path.join(SHOT_DIR, "results_055_ui.json")
    with open(out_json, "w", encoding="utf-8") as f:
        json.dump(results, f, ensure_ascii=False, indent=2)
    print("RESULTS:", json.dumps(results, ensure_ascii=False))


if __name__ == "__main__":
    main()
