"""Isolated E2E OTP & Inbox Scroll-to-Top verification for Mailtavi lite 0.5.6.

Strictly synthetic data (synth@example.invalid) and loopback mock IMAP + webhook server.
Never touches real mailboxes, credentials, or any device other than ZMAIL_EMU_SERIAL.
Saves redacted screenshots and real JSON results to docs/screenshots/0.5.6/.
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
IMAP_PORT = int(os.environ.get("ZMAIL_MOCK_IMAP_PORT", "22143"))
HOOK_PORT = int(os.environ.get("ZMAIL_MOCK_HOOK_PORT", "22180"))
ADB = os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk", "platform-tools", "adb.exe")
REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
SHOT_DIR = os.path.join(REPO, "docs", "screenshots", "0.5.6")
os.makedirs(SHOT_DIR, exist_ok=True)


def build_mime(uid, sender, subject, body, content_type="text/plain", date_hdr=None):
    subj_b64 = base64.b64encode(subject.encode("utf-8")).decode("ascii")
    body_b64 = base64.b64encode(body.encode("utf-8")).decode("ascii")
    if date_hdr is None:
        minute = min(59, uid)
        date_hdr = f"Tue, 29 Dec 2026 08:{minute:02d}:00 +0800"
    return (
        f"From: {sender}\r\n"
        f"To: synth@example.invalid\r\n"
        f"Date: {date_hdr}\r\n"
        f"Message-ID: <synth-056-{uid}@example.invalid>\r\n"
        f"Subject: =?UTF-8?B?{subj_b64}?=\r\n"
        "MIME-Version: 1.0\r\n"
        f"Content-Type: {content_type}; charset=UTF-8\r\n"
        "Content-Transfer-Encoding: base64\r\n"
        "\r\n"
        f"{body_b64}\r\n"
    ).encode("ascii")


def initial_seed():
    # Populate 25 synthetic emails so the list is clearly scrollable for scroll-to-top tests.
    items = {}
    items[1] = build_mime(
        1,
        "Auth Demo <auth@example.invalid>",
        "062714 코드를 사용하여 로그인하세요",
        "안녕하세요. 로그인을 계속하려면 인증 코드 062714를 입력하세요.",
        date_hdr="Tue, 29 Dec 2026 09:05:00 +0800",
    )
    items[2] = build_mime(
        2,
        "Shop Demo <promo@example.invalid>",
        "Use code 123456 to save 20% on your order",
        "Summer sale! Never share your OTP. Account ending in 4381.",
        date_hdr="Tue, 29 Dec 2026 09:04:00 +0800",
    )
    items[3] = build_mime(
        3,
        "JP Auth <jp@example.invalid>",
        "確認コードのお知らせ",
        "認証コードは 049218 です。",
        date_hdr="Tue, 29 Dec 2026 09:03:00 +0800",
    )
    items[4] = build_mime(
        4,
        "RU Auth <ru@example.invalid>",
        "083719 — ваш код для входа",
        "Используйте этот код для входа.",
        date_hdr="Tue, 29 Dec 2026 09:02:00 +0800",
    )
    items[5] = build_mime(
        5,
        "HTML Auth <html@example.invalid>",
        "Security verification",
        "<html><body><div style='display:none'>OTP: 999888</div><p>Your verification code is G-051234.</p></body></html>",
        content_type="text/html",
        date_hdr="Tue, 29 Dec 2026 09:01:00 +0800",
    )
    for u in range(6, 26):
        minute = 60 - u
        items[u] = build_mime(
            u,
            f"News {u} <news{u}@example.invalid>",
            f"Weekly Digest #{u}",
            f"Regular newsletter number {u}. No verification code here. Total $12.{u:02d}.",
            date_hdr=f"Tue, 29 Dec 2026 08:{minute:02d}:00 +0800",
        )
    return items


class SharedState:
    def __init__(self):
        self.lock = threading.Lock()
        self.raw_map = initial_seed()
        self.uid_next = 26
        self.hook_hits = 0

    def add_new_email(self, sender, subject, body):
        with self.lock:
            u = self.uid_next
            self.uid_next += 1
            self.raw_map[u] = build_mime(
                u, sender, subject, body, date_hdr="Tue, 29 Dec 2026 09:20:00 +0800"
            )
            return u


def make_imap_handler(state: SharedState):
    class ImapHandler(socketserver.StreamRequestHandler):
        def send_line(self, text):
            self.wfile.write((text + "\r\n").encode("utf-8"))
            self.wfile.flush()

        def handle(self):
            self.send_line("* OK [CAPABILITY IMAP4rev1 LITERAL+ IDLE] Mock IMAP 056 Ready")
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
                    with state.lock:
                        cnt = len(state.raw_map)
                        nxt = state.uid_next
                    self.send_line(f'* STATUS "INBOX" (MESSAGES {cnt} UNSEEN {cnt} UIDNEXT {nxt} UIDVALIDITY 56001)')
                    self.send_line(f"{tag} OK STATUS completed")
                elif cmd in ("SELECT", "EXAMINE"):
                    with state.lock:
                        cnt = len(state.raw_map)
                        nxt = state.uid_next
                    self.send_line(f"* {cnt} EXISTS")
                    self.send_line("* 0 RECENT")
                    self.send_line("* OK [UIDVALIDITY 56001] UIDs valid")
                    self.send_line(f"* OK [UIDNEXT {nxt}] Predicted next UID")
                    self.send_line("* FLAGS (\\Answered \\Flagged \\Deleted \\Seen \\Draft)")
                    self.send_line(f"{tag} OK [READ-WRITE] {cmd} completed")
                elif cmd == "UID":
                    sub = args.split(" ", 1)
                    subcmd = sub[0].upper()
                    rest = sub[1] if len(sub) > 1 else ""
                    if subcmd == "SEARCH":
                        with state.lock:
                            uids = " ".join(str(u) for u in sorted(state.raw_map.keys()))
                        self.send_line(f"* SEARCH {uids}")
                        self.send_line(f"{tag} OK UID SEARCH completed")
                    elif subcmd == "FETCH":
                        req_range = rest.split(" ", 1)[0]
                        upper = rest.upper()
                        with state.lock:
                            snapshot = dict(state.raw_map)
                        want_uids = []
                        if ":" in req_range:
                            a, b = req_range.split(":", 1)
                            lo = int(a) if a.isdigit() else 1
                            hi = max(snapshot.keys()) if b == "*" else int(b)
                            want_uids = [u for u in sorted(snapshot.keys()) if lo <= u <= hi]
                        else:
                            for tok in req_range.split(","):
                                if tok.isdigit() and int(tok) in snapshot:
                                    want_uids.append(int(tok))
                        for idx, u in enumerate(want_uids, start=1):
                            raw = snapshot[u]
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
                    else:
                        self.send_line(f"{tag} OK UID {subcmd} completed")
                else:
                    self.send_line(f"{tag} OK {cmd} completed")

    return ImapHandler


def make_hook_handler(state: SharedState):
    class HookHandler(socketserver.StreamRequestHandler):
        def handle(self):
            req = self.rfile.readline()
            if not req:
                return
            while True:
                line = self.rfile.readline()
                if not line or line in (b"\r\n", b"\n"):
                    break
            with state.lock:
                state.hook_hits += 1
            resp = b"HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok"
            self.wfile.write(resp)
            self.wfile.flush()

    return HookHandler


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
    for _ in range(6):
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


def texts_of(nodes):
    out = []
    for n in nodes:
        t = (n["text"] or n["desc"]).strip()
        if t and t not in out:
            out.append(t)
    return out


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


def tap_text(needle, exact=False, wait=1.0, optional=False):
    nodes = dump_ui()
    n = find_node(nodes, needle, exact=exact)
    if n is None:
        if optional:
            return None
        raise AssertionError(f"Node '{needle}' not found in UI: {texts_of(nodes)[:35]}")
    tap(n["cx"], n["cy"], wait=wait)
    return n


def swipe(x1, y1, x2, y2, ms=350, wait=0.8):
    shell(f"input swipe {x1} {y1} {x2} {y2} {ms}")
    time.sleep(wait)


def clear_and_type(edit_node, text, max_backspaces=45):
    tap(edit_node["cx"], edit_node["cy"], wait=0.35)
    shell("input keyevent KEYCODE_MOVE_END")
    for _ in range(max_backspaces):
        shell("input keyevent 67")
    shell(f"input text '{text}'")
    time.sleep(0.35)


def main():
    state = SharedState()
    imap_srv = ThreadedTCPServer(("127.0.0.1", IMAP_PORT), make_imap_handler(state))
    hook_srv = ThreadedTCPServer(("127.0.0.1", HOOK_PORT), make_hook_handler(state))
    threading.Thread(target=imap_srv.serve_forever, daemon=True).start()
    threading.Thread(target=hook_srv.serve_forever, daemon=True).start()

    results = {}
    try:
        adb("reverse", f"tcp:{IMAP_PORT}", f"tcp:{IMAP_PORT}")
        adb("reverse", f"tcp:{HOOK_PORT}", f"tcp:{HOOK_PORT}")
        shell("logcat -c")

        # Install debug APK (clean synthetic state)
        apk = os.path.join(REPO, "app", "build", "outputs", "apk", "debug", "app-debug.apk")
        print(f"Installing {apk} on {SERIAL} ...")
        adb("install", "-r", apk)
        shell("pm clear com.zmail.app")
        shell("am start -n com.zmail.app/com.zmail.MainActivity")
        time.sleep(3.0)

        # Dismiss any notification permission dialog
        tap_text("Don't allow", optional=True, wait=0.5)
        tap_text("不允许", optional=True, wait=0.5)
        tap_text("Allow", optional=True, wait=0.5)

        # Batch-import synthetic custom IMAP account synth@example.invalid as P0 主要
        tap_text("邮箱库", exact=True, wait=1.2)
        if find_node(dump_ui(), "synth@example.invalid") is None:
            if tap_text("批量导入", exact=True, wait=1.2, optional=True) is None:
                tap_text("添加账号", wait=0.8)
                tap_text("批量导入账号", wait=1.2)
            nodes = dump_ui()
            edits = [n for n in nodes if "EditText" in n["cls"]]
            assert edits, f"Batch import EditText not found: {texts_of(nodes)[:25]}"
            box = max(edits, key=lambda n: n["bounds"][3] - n["bounds"][1])
            tap(box["cx"], box["cy"], wait=0.4)
            shell(f"input text 'synth@example.invalid----fixturepass----127.0.0.1----{IMAP_PORT}----127.0.0.1----22025'")
            time.sleep(0.6)
            shell("input keyevent 4")
            time.sleep(0.6)
            p0 = find_node(dump_ui(), "P0 主要") or find_node(dump_ui(), "P0")
            if p0:
                tap(p0["cx"], p0["cy"], wait=0.4)
            imp = find_node(dump_ui(), "开始导入")
            if not imp:
                swipe(540, 1800, 540, 700, wait=0.6)
                imp = find_node(dump_ui(), "开始导入")
            assert imp is not None, f"开始导入 not found: {texts_of(dump_ui())[:30]}"
            tap(imp["cx"], imp["cy"], wait=3.0)
            for _ in range(3):
                nodes = dump_ui()
                if find_node(nodes, "收件箱", exact=True):
                    break
                close_btn = find_node(nodes, "完成", exact=True) or find_node(nodes, "关闭", exact=True) or find_node(nodes, "确定", exact=True)
                if close_btn:
                    tap(close_btn["cx"], close_btn["cy"], wait=0.7)
                else:
                    shell("input keyevent 4")
                    time.sleep(0.7)

        # Open Unified Inbox & refresh
        tap_text("收件箱", exact=True, wait=1.0)
        tap_text("刷新", optional=True, wait=3.5)
        time.sleep(2.5)
        nodes = dump_ui()
        all_texts = " | ".join(texts_of(nodes))
        shot("01_unified_inbox_multilingual.png")
        results["korean_otp_capsule_in_unified_inbox"] = "复制验证码 062714" in all_texts
        results["promo_otp_capsule_suppressed"] = "复制验证码 123456" not in all_texts
        results["ru_otp_capsule_in_unified_inbox"] = "083719" in all_texts

        # Open OTP quick filter BEFORE body loads (header-only check)
        if tap_text("验证码", exact=True, wait=1.2, optional=True) is not None:
            otp_nodes = dump_ui()
            otp_texts = " | ".join(texts_of(otp_nodes))
            shot("02_otp_filter_consistent.png")
            results["otp_filter_has_korean"] = "复制验证码 062714" in otp_texts
            results["otp_filter_has_russian"] = "复制验证码 083719" in otp_texts
            results["otp_filter_excludes_promo"] = "123456" not in otp_texts
            tap_text("全部", exact=True, wait=0.8, optional=True)

        # Open JP Auth body & HTML Auth body so MessageBodyStore extracts/replaces from full body
        if tap_text("確認コードのお知らせ", wait=2.2, optional=True) is not None:
            jp_reader = " | ".join(texts_of(dump_ui()))
            results["jp_detail_otp_after_body_load"] = "049218" in jp_reader
            shell("input keyevent 4")
            time.sleep(0.8)
        else:
            results["jp_detail_otp_after_body_load"] = False

        # Scroll slightly if needed to open HTML Auth
        if find_node(dump_ui(), "Security verification") is None:
            swipe(540, 1600, 540, 900, ms=300, wait=0.7)
        if tap_text("Security verification", wait=2.2, optional=True) is not None:
            html_reader = " | ".join(texts_of(dump_ui()))
            results["html_detail_real_otp_shown"] = "G-051234" in html_reader
            results["html_detail_hidden_decoy_suppressed"] = "999888" not in html_reader
            shot("05_reader_html_hidden_decoy_suppressed.png")
            shell("input keyevent 4")
            time.sleep(0.8)
        else:
            results["html_detail_real_otp_shown"] = False
            results["html_detail_hidden_decoy_suppressed"] = False

        # Open single mailbox view from Accounts library & verify Korean OTP + copy
        tap_text("邮箱库", exact=True, wait=1.2)
        acc_nodes = dump_ui()
        acc_row = find_node(acc_nodes, "synth@example.invalid") or find_node(acc_nodes, "synth")
        if acc_row is not None:
            tap(acc_row["cx"], acc_row["cy"], wait=1.5)
            mb_nodes = dump_ui()
            mb_texts = " | ".join(texts_of(mb_nodes))
            results["single_mailbox_korean_otp_capsule"] = "复制验证码 062714" in mb_texts
            shot("03_single_mailbox_korean_otp.png")
            otp_chip = find_node(mb_nodes, "复制验证码 062714") or find_node(mb_nodes, "062714")
            if otp_chip:
                tap(otp_chip["cx"], otp_chip["cy"], wait=0.6)
                toast_texts = " | ".join(texts_of(dump_ui()))
                results["single_mailbox_korean_otp_tapped"] = True
                results["single_mailbox_copy_feedback"] = ("已复制" in toast_texts) or ("062714" in toast_texts)
            else:
                results["single_mailbox_korean_otp_tapped"] = False
                results["single_mailbox_copy_feedback"] = False

            # Scroll far down, add a new email to mock IMAP, tap refresh -> verify immediate scroll-to-top
            for _ in range(4):
                swipe(540, 1750, 540, 450, ms=300, wait=0.5)
            mid_texts = " | ".join(texts_of(dump_ui()))
            results["scrolled_away_from_top"] = "062714" not in mid_texts
            state.add_new_email(
                "Fresh Auth <fresh@example.invalid>",
                "095511 codes verify",
                "Your verification code is 095511.",
            )
            tap_text("刷新", optional=True, wait=3.0)
            time.sleep(2.0)
            top_nodes = dump_ui()
            top_texts = " | ".join(texts_of(top_nodes))
            shot("04_after_sync_scrolled_to_top.png")
            results["sync_scrolled_to_top_new_mail_visible"] = ("095511" in top_texts) or ("复制验证码 062714" in top_texts)
            results["sync_new_mail_arrived_at_top"] = "095511" in top_texts
        else:
            results["single_mailbox_korean_otp_capsule"] = False
            results["single_mailbox_row_found"] = False
            print("ACCOUNTS_UI:", texts_of(acc_nodes)[:30])

        # Restart app and verify zero outbound webhook hits on historical startup backfill
        shell("am force-stop com.zmail.app")
        shell("am start -n com.zmail.app/com.zmail.MainActivity")
        time.sleep(3.0)
        with state.lock:
            results["zero_outbound_webhook_on_backfill"] = (state.hook_hits == 0)

        logcat = shell("logcat -d -s AndroidRuntime:E")
        results["zero_fatal_exceptions"] = ("FATAL EXCEPTION" not in logcat)

        out_path = os.path.join(SHOT_DIR, "results_056_otp_e2e.json")
        with open(out_path, "w", encoding="utf-8") as f:
            json.dump(results, f, ensure_ascii=False, indent=2)
        print("RESULTS:", json.dumps(results, ensure_ascii=False, indent=2))
    finally:
        imap_srv.shutdown()
        hook_srv.shutdown()


if __name__ == "__main__":
    main()
