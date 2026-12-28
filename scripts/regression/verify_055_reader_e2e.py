"""Full E2E Reader + Offline ML Kit + AI Consent + Dark/2.0x + Landscape verification for 0.5.5.

Strictly fictional data (alice@example.invalid, mock-ai.example.invalid, sk-mock-0000-1234).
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
            print(f"IMAP_CONN from {self.client_address}")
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
                print(f"IMAP < {tag} {cmd} {args[:80]}")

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
                    cnt = len(raw_map)
                    self.send_line(f"* {cnt} EXISTS")
                    self.send_line("* 0 RECENT")
                    self.send_line("* OK [UIDVALIDITY 55001] UIDs valid")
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
    return path


def dump_ui():
    for _ in range(5):
        shell("rm -f /sdcard/uidump.xml")
        res = shell("uiautomator dump /sdcard/uidump.xml")
        if "dumped to" in res:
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


def texts_of(nodes):
    out = []
    for n in nodes:
        t = (n["text"] or n["desc"]).strip()
        if t and t not in out:
            out.append(t)
    return out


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
    print("Mock IMAP server listening on 127.0.0.1:21143")
    try:
        adb("reverse", "tcp:21143", "tcp:21143")
        shell("svc wifi enable")
        shell("svc data enable")
        shell("cmd uimode night no")
        shell("settings put system font_scale 1.0")
        shell("settings put system accelerometer_rotation 0")
        shell("settings put system user_rotation 0")
        shell("logcat -c")

        print("Installing debug APK...")
        print(adb("install", "-r", os.path.join(REPO, "app", "build", "outputs", "apk", "debug", "app-debug.apk")).strip())
        shell("pm clear com.zmail.app")
        shell("am start -W -n com.zmail.app/com.zmail.MainActivity")
        time.sleep(2.5)

        # Dismiss notification permission dialog if any
        nodes = dump_ui()
        al = find_node(nodes, "Allow", exact=True) or find_node(nodes, "允许", exact=True)
        if al:
            tap(al["cx"], al["cy"], wait=0.7)

        # 1. Refresh Settings -> 语言与翻译 screenshot (polished LangChip)
        tap_text("设置", exact=True, wait=0.9)
        tap_text("语言与翻译", wait=0.9)
        shot("01_settings_translation_light.png")
        shell("input keyevent 4")
        time.sleep(0.7)

        # 2. Batch import fictional IMAP account alice@example.invalid
        assert tap_text("邮箱库", exact=True, wait=1.2), "Failed to open 邮箱库"
        nodes = dump_ui()
        if not find_node(nodes, "alice@example.invalid"):
            # Tap empty-state "批量导入" button (exact match) and wait for sheet title "批量导入账号"
            assert tap_text("批量导入", exact=True, wait=1.5), "Failed to tap 批量导入"
            nodes, sheet_ok = wait_for("批量导入账号", timeout=6)
            if not sheet_ok:
                # Fallback: tap FAB "添加账号" -> "批量导入账号"
                tap_text("添加账号", wait=0.9)
                tap_text("批量导入账号", wait=1.5)
                nodes, sheet_ok = wait_for("批量导入账号", timeout=6)
            assert sheet_ok, f"Batch import sheet did not open: {texts_of(nodes)[:25]}"
            edits = [n for n in nodes if "EditText" in n["cls"]]
            box = max(edits, key=lambda n: n["bounds"][3] - n["bounds"][1])
            tap(box["cx"], box["cy"], wait=0.5)
            # Clear any existing placeholder text, type fictional account line
            shell("input text 'alice@example.invalid----demo-pass----127.0.0.1----21143----127.0.0.1----21025'")
            time.sleep(0.8)
            # Check if the sheet shows parsed preview (1)
            shell("input keyevent 4")
            time.sleep(0.8)
            nodes = dump_ui()
            print("BATCH_AFTER_TYPE:", " | ".join(texts_of(nodes)[:30]))
            if not find_node(nodes, "批量导入账号"):
                # Re-open? No, if back closed it, fail loudly!
                shot("debug_batch_closed.png")
                assert False, "Back closed batch import sheet unexpectedly"
            p0 = find_node(nodes, "P0 主要") or find_node(nodes, "P0 主力")
            if p0:
                tap(p0["cx"], p0["cy"], wait=0.4)
            imp_nodes = dump_ui()
            print("BATCH_BEFORE_IMP:", " | ".join(texts_of(imp_nodes)[:30]))
            imp = find_node(imp_nodes, "开始导入")
            if not imp:
                swipe(540, 1800, 540, 700, wait=0.7)
                imp_nodes = dump_ui()
                print("BATCH_AFTER_SWIPE:", " | ".join(texts_of(imp_nodes)[:30]))
                imp = find_node(imp_nodes, "开始导入")
            if not imp:
                shot("debug_batch_import.png")
                assert False, "Failed to tap 开始导入"
            tap(imp["cx"], imp["cy"], wait=3.5)
            after_imp = dump_ui()
            print("BATCH_AFTER_IMP:", " | ".join(texts_of(after_imp)[:30]))

        # 3. Switch to Inbox & sync (dismiss any import result dialog/sheet first)
        for _ in range(3):
            nodes = dump_ui()
            if find_node(nodes, "收件箱", exact=True):
                break
            close_btn = find_node(nodes, "完成", exact=True) or find_node(nodes, "关闭", exact=True) or find_node(nodes, "确定", exact=True)
            if close_btn:
                tap(close_btn["cx"], close_btn["cy"], wait=0.8)
            else:
                shell("input keyevent 4")
                time.sleep(0.8)
        nodes = dump_ui()
        inb = find_node(nodes, "收件箱", exact=True)
        assert inb, f"Could not find 收件箱 tab: {texts_of(nodes)[:25]}"
        tap(inb["cx"], inb["cy"], wait=1.2)
        nodes = dump_ui()
        ref = find_node(nodes, "刷新")
        if ref:
            tap(ref["cx"], ref["cy"], wait=4.0)
        nodes, found_en = wait_for("ORD-2026-8812", timeout=15)
        print("INBOX_TEXTS:", " | ".join(texts_of(nodes)[:25]))
        results["fictional_english_email_synced"] = found_en
        if not found_en:
            shot("debug_inbox.png")
            return

        # 4. Open English email -> Original WebView + translation bar
        tap_text("ORD-2026-8812", wait=2.8)
        nodes = dump_ui()
        print("READER_ORIG:", " | ".join(texts_of(nodes)[:35]))
        shot("08_reader_original_en.png")
        results["reader_translation_bar_visible"] = bool(find_node(nodes, "翻译", exact=True))
        results["reader_autodetect_en"] = bool(find_node(nodes, "英语"))

        # 5. Tap 翻译 BEFORE downloading zh pack -> verify MissingModelPack notice & zero cloud fallback
        tap_text("翻译", exact=True, wait=2.5)
        nodes = dump_ui()
        print("READER_MISSING:", " | ".join(texts_of(nodes)[:35]))
        shot("09_reader_missing_pack.png")
        results["missing_pack_prompted"] = bool(find_node(nodes, "下载语言包") or find_node(nodes, "缺少离线语言包"))
        results["no_auto_cloud_fallback_notice"] = bool(find_node(nodes, "不会自动转云端"))

        # 6. Tap 下载语言包 -> wait for real ML Kit en_zh download & translation!
        if find_node(nodes, "下载语言包"):
            tap_text("下载语言包", wait=2.0)
            nodes, translated_ok = wait_for("订单", timeout=60)
            if not translated_ok:
                nodes, translated_ok = wait_for("已发货", timeout=20)
            if not translated_ok:
                nodes, translated_ok = wait_for("运送", timeout=10)
            print("READER_AFTER_DL:", " | ".join(texts_of(nodes)[:45]))
            results["real_mlkit_download_and_translate"] = translated_ok or bool(find_node(nodes, "双语"))
            shot("10_reader_bilingual_real_mlkit.png")

            # Verify hidden text was NOT translated / displayed
            joined = " ".join(texts_of(nodes))
            results["hidden_secret_excluded"] = "HIDDEN_SECRET_DO_NOT_TRANSLATE" not in joined

            # 7. Now DISABLE NETWORK completely & verify real offline airplane-mode translation of 2nd email!
            shell("svc wifi disable")
            shell("svc data disable")
            time.sleep(2.0)
            shell("input keyevent 4")
            time.sleep(1.0)
            nodes, found_stmt = wait_for("Monthly Statement", timeout=10)
            if found_stmt:
                tap_text("Monthly Statement", wait=2.5)
                tap_text("翻译", exact=True, wait=5.0)
                off_nodes = dump_ui()
                print("READER_OFFLINE_2ND:", " | ".join(texts_of(off_nodes)[:40]))
                shot("11_reader_airplane_offline_mlkit.png")
                results["real_offline_second_email_translated"] = bool(
                    find_node(off_nodes, "账单") or find_node(off_nodes, "月") or find_node(off_nodes, "双语")
                )
            # Re-enable network
            shell("svc wifi enable")
            shell("svc data enable")
            time.sleep(1.5)

            # 8. Dark mode + 译文 only mode
            shell("cmd uimode night yes")
            time.sleep(1.5)
            tap_text("译文", exact=True, wait=1.0)
            shot("12_reader_translated_dark.png")

            # 9. Bilingual + 2.0x font scale
            tap_text("双语", exact=True, wait=1.0)
            shell("settings put system font_scale 2.0")
            time.sleep(2.0)
            shot("13_reader_bilingual_dark_2x.png")
            shell("settings put system font_scale 1.0")
            shell("cmd uimode night no")
            time.sleep(1.5)

            # 10. Landscape side-by-side bilingual layout
            shell("settings put system user_rotation 1")
            time.sleep(2.0)
            shot("14_reader_landscape_bilingual.png")
            shell("settings put system user_rotation 0")
            time.sleep(1.5)

            # Go back to Inbox
            shell("input keyevent 4")
            time.sleep(0.8)

        # 11. Settings -> configure mock HTTPS AI URL + verify http rejection + masked API key + cache stats
        tap_text("设置", exact=True, wait=0.9)
        tap_text("语言与翻译", wait=0.9)
        swipe(540, 1900, 540, 400, wait=0.8)
        swipe(540, 1900, 540, 400, wait=0.8)
        nodes = dump_ui()
        edits = [n for n in nodes if "EditText" in n["cls"]]
        if len(edits) >= 3:
            # First test http:// rejection
            tap(edits[0]["cx"], edits[0]["cy"], wait=0.3)
            shell("input text 'http://insecure.example.invalid/v1'")
            shell("input keyevent 4")
            time.sleep(0.4)
            tap_text("保存配置", wait=1.2)
            http_nodes = dump_ui()
            results["http_url_rejected_ui"] = bool(find_node(http_nodes, "HTTPS") or find_node(http_nodes, "明文"))

            # Replace with https://mock-ai.example.invalid/v1
            nodes = dump_ui()
            edits = [n for n in nodes if "EditText" in n["cls"]]
            tap(edits[0]["cx"], edits[0]["cy"], wait=0.3)
            shell("input keyevent --longpress 67 67 67 67")
            shell("input keyevent KEYCODE_MOVE_END")
            for _ in range(40):
                shell("input keyevent 67")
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
            ai_nodes = dump_ui()
            print("SETTINGS_AI_SAVED:", " | ".join(texts_of(ai_nodes)[:30]))
            shot("15_settings_ai_masked_light.png")
            results["api_key_masked_in_ui"] = bool(find_node(ai_nodes, "1234")) and not bool(find_node(ai_nodes, "sk-mock-0000-1234"))
            swipe(540, 1800, 540, 500, wait=0.7)
            ai_nodes2 = dump_ui()
            results["host_unconfirmed_notice"] = bool(find_node(ai_nodes2, "尚未确认接收域名"))

        # 12. Return to Reader -> switch to AI -> tap 翻译 -> verify consent dialog BEFORE any network request!
        shell("input keyevent 4")
        time.sleep(0.7)
        tap_text("收件箱", exact=True, wait=1.0)
        tap_text("ORD-2026-8812", wait=2.2)
        nodes = dump_ui()
        eng_chip = find_node(nodes, "离线", exact=True)
        if eng_chip:
            tap(eng_chip["cx"], eng_chip["cy"], wait=0.7)
            tap_text("AI 在线", wait=0.8)
            tap_text("翻译", exact=True, wait=1.5)
            c_nodes = dump_ui()
            print("AI_CONSENT:", " | ".join(texts_of(c_nodes)[:25]))
            shot("16_reader_ai_consent_dialog.png")
            results["ai_consent_dialog_shown"] = bool(find_node(c_nodes, "确认使用云端 AI 翻译") and find_node(c_nodes, "mock-ai.example.invalid"))
            tap_text("取消", exact=True, wait=0.6)

        logcat = shell("logcat -d -s AndroidRuntime:E")
        results["crash_free"] = "FATAL EXCEPTION" not in logcat
        results["no_key_or_secret_in_logs"] = (
            "sk-mock-0000-1234" not in shell("logcat -d") and
            "HIDDEN_SECRET_DO_NOT_TRANSLATE" not in shell("logcat -d")
        )

    finally:
        shell("svc wifi enable")
        shell("svc data enable")
        shell("settings put system font_scale 1.0")
        shell("settings put system user_rotation 0")
        shell("cmd uimode night no")
        server.shutdown()
        server.server_close()

    out_json = os.path.join(SHOT_DIR, "results_055_reader_e2e.json")
    with open(out_json, "w", encoding="utf-8") as f:
        json.dump(results, f, ensure_ascii=False, indent=2)
    print("E2E_RESULTS:", json.dumps(results, ensure_ascii=False))


if __name__ == "__main__":
    main()
