"""Independent re-verification E2E for Mailtavi lite 0.5.5 Astra review fixes.

Preserves original verify_055_reader_e2e.py / results_055_reader_e2e.json untouched.
Writes independent results to docs/screenshots/0.5.5/results_055_reverify.json.
"""
import base64
import json
import os
import re
import socketserver
import subprocess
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
        "<html><head><style>.css-hidden{display:none!important;} #id-hidden{visibility:hidden;}</style></head><body>"
        "<div class='css-hidden'>CSS_CLASS_HIDDEN_SECRET</div>"
        "<span id='id-hidden'>CSS_ID_HIDDEN_SECRET</span>"
        "<div style='display:none'>INLINE_HIDDEN_SECRET</div>"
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
        f"Message-ID: <demo-055r-{uid}@example.invalid>\r\n"
        f"Subject: =?UTF-8?B?{subj_b64}?=\r\n"
        "MIME-Version: 1.0\r\n"
        f"Content-Type: {content_type}; charset=UTF-8\r\n"
        "Content-Transfer-Encoding: base64\r\n"
        "\r\n"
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
                    self.send_line(f'* STATUS "INBOX" (MESSAGES {cnt} UNSEEN {cnt} UIDNEXT {cnt + 1} UIDVALIDITY 55002)')
                    self.send_line(f"{tag} OK STATUS completed")
                elif cmd in ("SELECT", "EXAMINE"):
                    cnt = len(raw_map)
                    self.send_line(f"* {cnt} EXISTS")
                    self.send_line("* 0 RECENT")
                    self.send_line("* OK [UIDVALIDITY 55002] UIDs valid")
                    self.send_line(f"* OK [UIDNEXT {cnt + 1}] Predicted next UID")
                    self.send_line("* FLAGS (\\Answered \\Flagged \\Deleted \\Seen \\Draft)")
                    self.send_line(f"{tag} OK [READ-WRITE] {cmd} completed")
                elif cmd == "UID":
                    sub = args.split(" ", 1)
                    subcmd = sub[0].upper()
                    rest = sub[1] if len(sub) > 1 else ""
                    if subcmd == "SEARCH":
                        self.send_line("* SEARCH " + " ".join(str(u) for u in sorted(raw_map.keys())))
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
                            if "HEADER.FIELDS" in upper:
                                m_sec = re.search(r"HEADER\.FIELDS\s*\([^)]*\)", rest, re.IGNORECASE)
                                section = m_sec.group(0) if m_sec else "HEADER.FIELDS (DATE FROM TO SUBJECT MESSAGE-ID CONTENT-TYPE)"
                                head_only = raw.split(b"\r\n\r\n", 1)[0] + b"\r\n\r\n"
                                hdr = f"* {idx} FETCH (UID {u} FLAGS () RFC822.SIZE {len(raw)} BODY[{section}] {{{len(head_only)}}}\r\n".encode("ascii")
                                self.wfile.write(hdr + head_only + b")\r\n")
                                self.wfile.flush()
                            elif "BODY.PEEK[]<0.16384>" in upper:
                                chunk = raw[:16384]
                                hdr = f"* {idx} FETCH (UID {u} FLAGS () RFC822.SIZE {len(raw)} BODY[]<0> {{{len(chunk)}}}\r\n".encode("ascii")
                                self.wfile.write(hdr + chunk + b")\r\n")
                                self.wfile.flush()
                            elif "BODY.PEEK[]" in upper or "BODY[]" in upper or "RFC822]" in upper:
                                hdr = f"* {idx} FETCH (UID {u} FLAGS () RFC822.SIZE {len(raw)} BODY[] {{{len(raw)}}}\r\n".encode("ascii")
                                self.wfile.write(hdr + raw + b")\r\n")
                                self.wfile.flush()
                            else:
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


def adb(*args, binary=False):
    r = subprocess.run([ADB, "-s", SERIAL] + list(args), capture_output=True)
    return r.stdout if binary else r.stdout.decode("utf-8", errors="replace")


def shell(cmd_str):
    return adb("shell", cmd_str)


def shot(name):
    data = adb("exec-out", "screencap", "-p", binary=True)
    path = os.path.join(SHOT_DIR, name)
    with open(path, "wb") as f:
        f.write(data)
    print(f"SHOT: {name} ({len(data)} B)")


def dump_ui():
    for _ in range(5):
        shell("rm -f /sdcard/uidump.xml")
        if "dumped to" in shell("uiautomator dump /sdcard/uidump.xml"):
            xml_text = shell("cat /sdcard/uidump.xml")
            if xml_text.strip().startswith("<"):
                root = ET.fromstring(xml_text)
                nodes = []
                for n in root.iter("node"):
                    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", n.attrib.get("bounds", ""))
                    if not m:
                        continue
                    x1, y1, x2, y2 = map(int, m.groups())
                    nodes.append({
                        "text": n.attrib.get("text", ""),
                        "desc": n.attrib.get("content-desc", ""),
                        "cls": n.attrib.get("class", ""),
                        "cx": (x1 + x2) // 2,
                        "cy": (y1 + y2) // 2,
                        "bounds": (x1, y1, x2, y2),
                    })
                return nodes
        time.sleep(0.5)
    return []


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


def texts_of(nodes):
    out = []
    for n in nodes:
        t = (n["text"] or n["desc"]).strip()
        if t and t not in out:
            out.append(t)
    return out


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


def wait_for(needle, timeout=25):
    end = time.time() + timeout
    while time.time() < end:
        nodes = dump_ui()
        if find_node(nodes, needle):
            return nodes, True
        time.sleep(1.0)
    return dump_ui(), False


def main():
    results = {}
    server = ThreadedTCPServer(("127.0.0.1", 21143), make_imap_handler())
    threading.Thread(target=server.serve_forever, daemon=True).start()
    try:
        adb("reverse", "tcp:21143", "tcp:21143")
        shell("svc wifi enable")
        shell("svc data enable")
        shell("cmd uimode night no")
        shell("settings put system font_scale 1.0")
        shell("settings put system user_rotation 0")
        shell("logcat -c")

        print(adb("install", "-r", os.path.join(REPO, "app", "build", "outputs", "apk", "debug", "app-debug.apk")).strip())
        shell("pm clear com.zmail.app")
        shell("am start -W -n com.zmail.app/com.zmail.MainActivity")
        time.sleep(2.5)
        nodes = dump_ui()
        al = find_node(nodes, "Allow", exact=True) or find_node(nodes, "允许", exact=True)
        if al:
            tap(al["cx"], al["cy"], wait=0.7)

        # Batch import fictional IMAP account
        assert tap_text("邮箱库", exact=True, wait=1.2)
        assert tap_text("批量导入", exact=True, wait=1.5)
        nodes, sheet_ok = wait_for("批量导入账号", timeout=6)
        assert sheet_ok
        box = max([n for n in nodes if "EditText" in n["cls"]], key=lambda n: n["bounds"][3] - n["bounds"][1])
        tap(box["cx"], box["cy"], wait=0.5)
        shell("input text 'alice@example.invalid----demo-pass----127.0.0.1----21143----127.0.0.1----21025'")
        time.sleep(0.8)
        shell("input keyevent 4")
        time.sleep(0.8)
        nodes = dump_ui()
        p0 = find_node(nodes, "P0 主要")
        if p0:
            tap(p0["cx"], p0["cy"], wait=0.4)
        imp = find_node(dump_ui(), "开始导入")
        assert imp
        tap(imp["cx"], imp["cy"], wait=3.0)

        # Open Inbox & refresh
        tap_text("收件箱", exact=True, wait=1.2)
        ref = find_node(dump_ui(), "刷新")
        if ref:
            tap(ref["cx"], ref["cy"], wait=4.0)
        nodes, ok_sync = wait_for("ORD-2026-8812", timeout=15)
        results["synced"] = ok_sync
        assert ok_sync

        # Open Email 1 -> download zh pack -> verify REAL offline ML Kit segment protection!
        tap_text("ORD-2026-8812", wait=2.5)
        tap_text("翻译", exact=True, wait=2.5)
        if find_node(dump_ui(), "下载语言包"):
            tap_text("下载语言包", wait=2.0)
        nodes, ok_dl = wait_for("双语", timeout=65)
        time.sleep(1.5)
        nodes = dump_ui()
        # Switch to 译文 mode so we inspect ONLY the translated text without original text!
        tap_text("译文", exact=True, wait=1.2)
        trans_nodes = dump_ui()
        trans_text = " ".join(texts_of(trans_nodes))
        print("TRANSLATED_ONLY_TEXTS:", " | ".join(texts_of(trans_nodes)))
        shot("reverify_10_offline_url_verbatim.png")

        results["real_mlkit_translated"] = ok_dl
        results["offline_preserves_https_url_verbatim"] = (
            "https://shop.example.invalid/track/8812" in trans_text and "https：//" not in trans_text
        )
        results["offline_preserves_otp_verbatim"] = "482910" in trans_text
        results["offline_preserves_order_verbatim"] = "ORD-2026-8812" in trans_text
        results["offline_preserves_email_verbatim"] = "support@example.invalid" in trans_text
        results["css_hidden_excluded"] = (
            "CSS_CLASS_HIDDEN_SECRET" not in trans_text and
            "CSS_ID_HIDDEN_SECRET" not in trans_text and
            "INLINE_HIDDEN_SECRET" not in trans_text
        )

        # Back -> disable network -> open Email 2 -> translate offline!
        shell("svc wifi disable")
        shell("svc data disable")
        time.sleep(2.0)
        shell("input keyevent 4")
        time.sleep(1.0)
        nodes, ok2 = wait_for("Monthly Statement", timeout=10)
        if ok2:
            tap_text("Monthly Statement", wait=2.2)
            tap_text("翻译", exact=True, wait=4.0)
            off2 = " ".join(texts_of(dump_ui()))
            results["airplane_offline_second_email"] = ("每月" in off2 or "账单" in off2 or "双语" in off2)
        shell("svc wifi enable")
        shell("svc data enable")
        time.sleep(1.5)
        shell("input keyevent 4")
        time.sleep(0.8)

        # Settings -> AI HTTPS bound key + endpoint-changed warning
        tap_text("设置", exact=True, wait=0.9)
        tap_text("语言与翻译", wait=0.9)
        swipe(540, 1900, 540, 400, wait=0.7)
        swipe(540, 1900, 540, 400, wait=0.7)
        nodes = dump_ui()
        edits = [n for n in nodes if "EditText" in n["cls"]]
        if len(edits) >= 3:
            tap(edits[0]["cx"], edits[0]["cy"], wait=0.3)
            shell("input text 'https://mock-ai.example.invalid/v1'")
            shell("input keyevent 4")
            time.sleep(0.3)
            nodes = dump_ui()
            edits = [n for n in nodes if "EditText" in n["cls"]]
            tap(edits[1]["cx"], edits[1]["cy"], wait=0.3)
            shell("input text 'mock-model'")
            shell("input keyevent 4")
            time.sleep(0.3)
            nodes = dump_ui()
            edits = [n for n in nodes if "EditText" in n["cls"]]
            tap(edits[2]["cx"], edits[2]["cy"], wait=0.3)
            shell("input text 'sk-mock-0000-1234'")
            shell("input keyevent 4")
            time.sleep(0.3)
            tap_text("保存配置", wait=1.5)
            saved_nodes = dump_ui()
            saved_blob = " ".join(texts_of(saved_nodes))
            results["bound_key_label_visible"] = "已绑定当前地址" in saved_blob and "1234" in saved_blob and "sk-mock-0000-1234" not in saved_blob
            shot("reverify_15_ai_bound_key.png")

            # Now mutate Base URL port without entering a new key -> verify warning appears!
            edits = [n for n in saved_nodes if "EditText" in n["cls"]]
            tap(edits[0]["cx"], edits[0]["cy"], wait=0.3)
            shell("input keyevent KEYCODE_MOVE_END")
            for _ in range(40):
                shell("input keyevent 67")
            shell("input text 'https://mock-ai.example.invalid:8443/v1'")
            shell("input keyevent 4")
            time.sleep(0.6)
            warn_nodes = dump_ui()
            warn_blob = " ".join(texts_of(warn_nodes))
            results["endpoint_change_warning_visible"] = "检测到接口地址变更" in warn_blob
            shot("reverify_15b_endpoint_changed_warning.png")

            # Test connection against unsaved new port WITHOUT key -> MUST refuse to reuse old key!
            tap_text("测试连接", wait=1.5)
            test_blob = " ".join(texts_of(dump_ui()))
            results["test_conn_refuses_old_key_on_new_port"] = "不会向新地址复用旧 API Key" in test_blob

        # Reader -> switch to AI -> tap 翻译 -> verify updated consent dialog with 仅本次 / 记住并翻译 / endpoint URL
        shell("input keyevent 4")
        time.sleep(0.7)
        tap_text("收件箱", exact=True, wait=1.0)
        tap_text("ORD-2026-8812", wait=2.2)
        eng_chip = find_node(dump_ui(), "离线", exact=True)
        if eng_chip:
            tap(eng_chip["cx"], eng_chip["cy"], wait=0.6)
            tap_text("AI 在线", wait=0.7)
            tap_text("翻译", exact=True, wait=1.3)
            c_nodes = dump_ui()
            c_blob = " ".join(texts_of(c_nodes))
            print("REVERIFY_CONSENT:", c_blob[:400])
            shot("reverify_16_consent_dialog.png")
            results["consent_dialog_shows_once_and_remember"] = (
                "仅本次" in c_blob and "记住并翻译" in c_blob and
                "https://mock-ai.example.invalid/v1/chat/completions" in c_blob and
                "可见主题 + 正文纯文本" in c_blob
            )
            tap_text("取消", exact=True, wait=0.5)

        logcat_all = shell("logcat -d")
        results["crash_free"] = "FATAL EXCEPTION" not in shell("logcat -d -s AndroidRuntime:E")
        results["no_secret_in_logs"] = (
            "sk-mock-0000-1234" not in logcat_all and
            "CSS_CLASS_HIDDEN_SECRET" not in logcat_all and
            "CSS_ID_HIDDEN_SECRET" not in logcat_all and
            "INLINE_HIDDEN_SECRET" not in logcat_all
        )
    finally:
        shell("svc wifi enable")
        shell("svc data enable")
        server.shutdown()
        server.server_close()

    out_path = os.path.join(SHOT_DIR, "results_055_reverify.json")
    with open(out_path, "w", encoding="utf-8") as f:
        json.dump(results, f, ensure_ascii=False, indent=2)
    print("REVERIFY_RESULTS:", json.dumps(results, ensure_ascii=False))


if __name__ == "__main__":
    main()
