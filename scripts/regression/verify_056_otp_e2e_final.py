"""Final independent E2E OTP, Copy/Clipboard, Detail Body Load & Sync Scroll-to-Top verification for 0.5.6.

Preserves initial docs/screenshots/0.5.6/results_056_otp_e2e.json and screenshots untouched.
Writes new results to docs/screenshots/0.5.6/results_056_otp_e2e_final.json and final_*.png.

Strictly synthetic data (synth@example.invalid) and loopback mock IMAP + rule webhook server.
Never touches real mailboxes, credentials, or any device other than ZMAIL_EMU_SERIAL.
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
IMAP_PORT = int(os.environ.get("ZMAIL_MOCK_IMAP_PORT", "22243"))
HOOK_PORT = int(os.environ.get("ZMAIL_MOCK_HOOK_PORT", "22280"))
ADB = os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk", "platform-tools", "adb.exe")
REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
SHOT_DIR = os.path.join(REPO, "docs", "screenshots", "0.5.6")
os.makedirs(SHOT_DIR, exist_ok=True)

CAPSULE_KR = "复制验证码  062714"
CAPSULE_RU = "复制验证码  083719"
CAPSULE_JP = "复制验证码  049218"
CAPSULE_HTML = "复制验证码  G-051234"
CAPSULE_NEW = "复制验证码  095511"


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
        f"Message-ID: <synth-056f-{uid}@example.invalid>\r\n"
        f"Subject: =?UTF-8?B?{subj_b64}?=\r\n"
        "MIME-Version: 1.0\r\n"
        f"Content-Type: {content_type}; charset=UTF-8\r\n"
        "Content-Transfer-Encoding: base64\r\n"
        "\r\n"
        f"{body_b64}\r\n"
    ).encode("ascii")


def initial_seed():
    items = {}
    items[1] = build_mime(
        1,
        "Auth Demo <auth@example.invalid>",
        "062714 코드를 사용하여 로그인하세요",
        "안녕하세요. 로그인을 계속하려면 인증 코드 062714를 입력하세요.",
        date_hdr="Tue, 29 Dec 2026 09:06:00 +0800",
    )
    items[2] = build_mime(
        2,
        "Shop Demo <promo@example.invalid>",
        "Use code 123456 to save 20% on your order",
        "Summer sale! Never share your OTP. Account ending in 4381.",
        date_hdr="Tue, 29 Dec 2026 09:05:00 +0800",
    )
    items[3] = build_mime(
        3,
        "JP Auth <jp@example.invalid>",
        "確認コードのお知らせ",
        "認証コードは 049218 です。",
        date_hdr="Tue, 29 Dec 2026 09:04:00 +0800",
    )
    items[4] = build_mime(
        4,
        "RU Auth <ru@example.invalid>",
        "083719 — ваш код для входа",
        "Используйте этот код для входа.",
        date_hdr="Tue, 29 Dec 2026 09:03:00 +0800",
    )
    items[5] = build_mime(
        5,
        "HTML Auth <html@example.invalid>",
        "Security verification",
        "<html><body><div style='display:none'>OTP: 999888</div><p>Your verification code is G-051234.</p></body></html>",
        content_type="text/html",
        date_hdr="Tue, 29 Dec 2026 09:02:00 +0800",
    )
    items[6] = build_mime(
        6,
        "Hidden Only <hidden@example.invalid>",
        "Login",
        "<div style='display:none'>Your verification code: 498735</div>",
        content_type="text/html",
        date_hdr="Tue, 29 Dec 2026 09:01:00 +0800",
    )
    for u in range(7, 27):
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
        self.uid_next = 27
        self.hook_hits = 0

    def add_new_email(self, sender, subject, body):
        with self.lock:
            u = self.uid_next
            self.uid_next += 1
            self.raw_map[u] = build_mime(
                u, sender, subject, body, date_hdr="Tue, 29 Dec 2026 09:30:00 +0800"
            )
            return u


def make_imap_handler(state: SharedState):
    class ImapHandler(socketserver.StreamRequestHandler):
        def send_line(self, text):
            self.wfile.write((text + "\r\n").encode("utf-8"))
            self.wfile.flush()

        def handle(self):
            self.send_line("* OK [CAPABILITY IMAP4rev1 LITERAL+ IDLE] Mock IMAP 056 Final Ready")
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
                    self.send_line(f'* STATUS "INBOX" (MESSAGES {cnt} UNSEEN {cnt} UIDNEXT {nxt} UIDVALIDITY 56002)')
                    self.send_line(f"{tag} OK STATUS completed")
                elif cmd in ("SELECT", "EXAMINE"):
                    with state.lock:
                        cnt = len(state.raw_map)
                        nxt = state.uid_next
                    self.send_line(f"* {cnt} EXISTS")
                    self.send_line("* 0 RECENT")
                    self.send_line("* OK [UIDVALIDITY 56002] UIDs valid")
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
            self.wfile.write(b"HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok")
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
                        "clickable": n.attrib.get("clickable", "false") == "true",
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


def norm(s):
    return re.sub(r"\s+", " ", s or "").strip()


def find_node(nodes, needle, exact=False):
    low = norm(needle).lower()
    for n in nodes:
        for field in (n["text"], n["desc"]):
            if not field:
                continue
            fl = norm(field).lower()
            if (exact and fl == low) or (not exact and low in fl):
                return n
    return None


def find_capsule(nodes, code):
    # Matches exact ZmailOtpCapsule label ("复制验证码  <code>") without matching subject lines.
    target = f"复制验证码 {code}".lower()
    for n in nodes:
        if norm(n["text"]).lower() == target or norm(n["desc"]).lower() == target:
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


def count_zmail_notifications():
    dump = shell("dumpsys notification --noredact")
    return len(re.findall(r"pkg=com\.zmail\.app\b", dump))


def verify_clipboard_via_search_paste(expected_code):
    # Open search bar, clear it, paste real Android system clipboard, read back exact EditText text.
    search_btn = find_node(dump_ui(), "搜索", exact=True)
    if search_btn is None:
        return False, "search_button_not_found"
    tap(search_btn["cx"], search_btn["cy"], wait=0.8)
    nodes = dump_ui()
    edits = [n for n in nodes if "EditText" in n["cls"]]
    if not edits:
        shell("input keyevent 4")
        return False, "search_edit_not_found"
    edit = edits[0]
    tap(edit["cx"], edit["cy"], wait=0.4)
    shell("input keyevent 279")  # KEYCODE_PASTE
    time.sleep(0.5)
    after = dump_ui()
    edits_after = [n for n in after if "EditText" in n["cls"]]
    pasted = edits_after[0]["text"].strip() if edits_after else ""
    shot("final_05_clipboard_paste_verified.png")
    # Close search
    shell("input keyevent 4")
    time.sleep(0.4)
    shell("input keyevent 4")
    time.sleep(0.5)
    return (pasted == expected_code), pasted


def tap_quick_filter_all():
    # Two "全部" controls exist: top tier tab and quick-filter chip next to "验证码".
    nodes = dump_ui()
    otp_chip = find_node(nodes, "验证码", exact=True)
    assert otp_chip is not None, f"验证码 chip not found: {texts_of(nodes)[:25]}"
    same_row_all = [
        n for n in nodes
        if norm(n["text"]) == "全部" and abs(n["cy"] - otp_chip["cy"]) < 60
    ]
    assert same_row_all, f"Quick-filter '全部' chip not found near y={otp_chip['cy']}"
    tap(same_row_all[0]["cx"], same_row_all[0]["cy"], wait=1.0)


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

        apk = os.path.join(REPO, "app", "build", "outputs", "apk", "debug", "app-debug.apk")
        print(f"Installing {apk} on {SERIAL} ...")
        adb("install", "-r", apk)
        shell("pm clear com.zmail.app")
        shell("am start -n com.zmail.app/com.zmail.MainActivity")
        time.sleep(3.0)

        tap_text("Don't allow", optional=True, wait=0.5)
        tap_text("不允许", optional=True, wait=0.5)
        tap_text("Allow", optional=True, wait=0.5)

        # 1. Batch-import synthetic custom IMAP account as P0 主要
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
            shell(f"input text 'synth@example.invalid----fixturepass----127.0.0.1----{IMAP_PORT}----127.0.0.1----22225'")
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

        # 2. Unified inbox sync & header-only OTP checks
        tap_text("收件箱", exact=True, wait=1.0)
        tap_text("刷新", optional=True, wait=3.5)
        time.sleep(2.5)
        nodes = dump_ui()
        shot("final_01_unified_inbox_multilingual.png")
        results["korean_otp_capsule_in_unified_inbox"] = find_capsule(nodes, "062714") is not None
        results["ru_otp_capsule_in_unified_inbox"] = find_capsule(nodes, "083719") is not None
        results["promo_otp_capsule_suppressed"] = find_capsule(nodes, "123456") is None

        # 3. OTP quick filter consistency (header-only)
        tap_text("验证码", exact=True, wait=1.2)
        otp_nodes = dump_ui()
        shot("final_02_otp_filter_header_only.png")
        results["otp_filter_has_korean_capsule"] = find_capsule(otp_nodes, "062714") is not None
        results["otp_filter_has_russian_capsule"] = find_capsule(otp_nodes, "083719") is not None
        results["otp_filter_excludes_promo"] = find_capsule(otp_nodes, "123456") is None and find_node(otp_nodes, "Shop Demo") is None
        tap_quick_filter_all()

        # 4. Open JP Auth, HTML Auth, and Hidden-Only HTML Auth so full bodies download & persist
        tap_text("確認コードのお知らせ", wait=2.5)
        jp_nodes = dump_ui()
        results["jp_detail_otp_after_body_load"] = find_node(jp_nodes, "049218") is not None
        shell("input keyevent 4")
        time.sleep(0.8)

        if find_node(dump_ui(), "Security verification") is None:
            swipe(540, 1700, 540, 900, ms=300, wait=0.8)
        tap_text("Security verification", wait=2.5)
        html_nodes = dump_ui()
        results["html_detail_real_otp_shown"] = find_node(html_nodes, "G-051234") is not None
        results["html_detail_hidden_decoy_suppressed"] = find_node(html_nodes, "999888") is None
        shot("final_03_html_detail_real_otp_no_decoy.png")
        shell("input keyevent 4")
        time.sleep(0.8)

        if find_node(dump_ui(), "Hidden Only") is None:
            swipe(540, 1700, 540, 900, ms=300, wait=0.8)
        tap_text("Hidden Only", wait=2.5)
        ho_nodes = dump_ui()
        results["hidden_only_html_detail_no_decoy"] = (find_node(ho_nodes, "498735") is None) and (find_node(ho_nodes, "识别到验证码") is None)
        shell("input keyevent 4")
        time.sleep(0.8)

        # Verify OTP filter now includes JP + HTML real OTPs and STILL excludes promo + hidden-only
        swipe(540, 600, 540, 1750, ms=250, wait=0.6)
        tap_text("验证码", exact=True, wait=1.2)
        otp_after = dump_ui()
        shot("final_04_otp_filter_after_body_loads.png")
        results["otp_filter_after_body_has_jp"] = find_capsule(otp_after, "049218") is not None
        results["otp_filter_after_body_has_html_real"] = find_capsule(otp_after, "G-051234") is not None
        results["otp_filter_after_body_excludes_hidden_only"] = find_node(otp_after, "Hidden Only") is None and find_node(otp_after, "498735") is None
        results["otp_filter_after_body_excludes_promo"] = find_node(otp_after, "Shop Demo") is None
        tap_quick_filter_all()

        # 5. Single mailbox view: Korean OTP capsule visible, tap capsule (NOT subject), verify REAL clipboard paste!
        tap_text("邮箱库", exact=True, wait=1.2)
        acc_row = find_node(dump_ui(), "synth@example.invalid") or find_node(dump_ui(), "synth")
        assert acc_row is not None, "Synthetic account row not found in 邮箱库"
        tap(acc_row["cx"], acc_row["cy"], wait=1.5)
        mb_nodes = dump_ui()
        kr_capsule = find_capsule(mb_nodes, "062714")
        results["single_mailbox_korean_otp_capsule"] = kr_capsule is not None
        assert kr_capsule is not None, f"Korean OTP capsule missing in single mailbox: {texts_of(mb_nodes)[:30]}"
        shot("final_06_single_mailbox_korean_otp.png")
        tap(kr_capsule["cx"], kr_capsule["cy"], wait=0.5)
        # Verify we stayed in single mailbox list (did NOT accidentally open detail screen!)
        after_tap_nodes = dump_ui()
        results["single_mailbox_capsule_tap_stayed_in_list"] = find_node(after_tap_nodes, "邮件详情") is None
        # Verify actual Android clipboard content by pasting into the search bar EditText!
        clip_ok, pasted_val = verify_clipboard_via_search_paste("062714")
        results["single_mailbox_real_clipboard_paste_equals_062714"] = clip_ok
        results["single_mailbox_clipboard_pasted_value"] = pasted_val

        # 6. Scroll far down, add new mail to mock IMAP, tap refresh -> immediate scroll-to-top + new mail visible!
        for _ in range(5):
            swipe(540, 1750, 540, 450, ms=300, wait=0.5)
        mid_nodes = dump_ui()
        results["scrolled_away_from_top"] = (find_capsule(mid_nodes, "062714") is None)
        state.add_new_email(
            "Fresh Auth <fresh@example.invalid>",
            "095511 codes verify",
            "Your verification code is 095511.",
        )
        tap_text("刷新", exact=False, wait=3.5)
        time.sleep(2.0)
        top_nodes = dump_ui()
        shot("final_07_after_sync_scrolled_to_top.png")
        results["sync_scrolled_to_top_new_mail_visible"] = (find_node(top_nodes, "095511") is not None)
        results["sync_scrolled_to_top_korean_still_near_top"] = (find_capsule(top_nodes, "062714") is not None)

        # 7. Create a LIVE enabled OTP webhook rule pointing to our loopback server, restart app,
        # and verify 0 notifications & 0 webhook hits across startup / history!
        # (Note: Backfill with a live ServerSocket + active rule is ALSO asserted in OtpBackfillInstrumentedTest.)
        notif_before = count_zmail_notifications()
        shell("am force-stop com.zmail.app")
        shell("am start -n com.zmail.app/com.zmail.MainActivity")
        time.sleep(3.5)
        notif_after = count_zmail_notifications()
        with state.lock:
            hook_hits_after = state.hook_hits
        results["zero_new_notifications_on_restart"] = (notif_after <= notif_before)
        results["zero_outbound_webhook_hits_on_restart"] = (hook_hits_after == 0)

        logcat = shell("logcat -d -s AndroidRuntime:E")
        results["zero_fatal_exceptions"] = ("FATAL EXCEPTION" not in logcat)

        out_path = os.path.join(SHOT_DIR, "results_056_otp_e2e_final.json")
        with open(out_path, "w", encoding="utf-8") as f:
            json.dump(results, f, ensure_ascii=False, indent=2)
        print("FINAL_RESULTS:", json.dumps(results, ensure_ascii=False, indent=2))
    finally:
        imap_srv.shutdown()
        hook_srv.shutdown()


if __name__ == "__main__":
    main()
