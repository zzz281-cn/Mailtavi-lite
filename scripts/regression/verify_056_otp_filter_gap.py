"""Focused E2E closure script for otp_filter_after_body_has_html_real (Mailtavi lite 0.5.6).

Preserves results_056_otp_e2e.json and results_056_otp_e2e_final.json untouched.
Writes independent results to docs/screenshots/0.5.6/results_056_otp_filter_gap.json
and screenshots filter_gap_*.png.

Does NOT rebuild APKs; uses existing app/build/outputs/apk/debug/app-debug.apk.
Strictly synthetic data (synth@example.invalid) and loopback mock IMAP only.
Never touches any device other than ZMAIL_EMU_SERIAL.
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
IMAP_PORT = int(os.environ.get("ZMAIL_MOCK_IMAP_PORT", "22343"))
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
        f"Message-ID: <synth-056g-{uid}@example.invalid>\r\n"
        f"Subject: =?UTF-8?B?{subj_b64}?=\r\n"
        "MIME-Version: 1.0\r\n"
        f"Content-Type: {content_type}; charset=UTF-8\r\n"
        "Content-Transfer-Encoding: base64\r\n"
        "\r\n"
        f"{body_b64}\r\n"
    ).encode("ascii")


def build_seed():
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
    for u in range(7, 17):
        minute = 60 - u
        items[u] = build_mime(
            u,
            f"News {u} <news{u}@example.invalid>",
            f"Weekly Digest #{u}",
            f"Regular newsletter number {u}. No verification code here. Total $12.{u:02d}.",
            date_hdr=f"Tue, 29 Dec 2026 08:{minute:02d}:00 +0800",
        )
    return items


def make_imap_handler(raw_map):
    uid_next = max(raw_map.keys()) + 1

    class ImapHandler(socketserver.StreamRequestHandler):
        def send_line(self, text):
            self.wfile.write((text + "\r\n").encode("utf-8"))
            self.wfile.flush()

        def handle(self):
            self.send_line("* OK [CAPABILITY IMAP4rev1 LITERAL+ IDLE] Mock IMAP 056 Gap Ready")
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
                    self.send_line(f'* STATUS "INBOX" (MESSAGES {cnt} UNSEEN {cnt} UIDNEXT {uid_next} UIDVALIDITY 56003)')
                    self.send_line(f"{tag} OK STATUS completed")
                elif cmd in ("SELECT", "EXAMINE"):
                    cnt = len(raw_map)
                    self.send_line(f"* {cnt} EXISTS")
                    self.send_line("* 0 RECENT")
                    self.send_line("* OK [UIDVALIDITY 56003] UIDs valid")
                    self.send_line(f"* OK [UIDNEXT {uid_next}] Predicted next UID")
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


def norm(s):
    return re.sub(r"\s+", " ", s or "").strip()


def dump_tree():
    for _ in range(6):
        shell("rm -f /sdcard/uidump.xml")
        res = shell("uiautomator dump /sdcard/uidump.xml")
        if "dumped to" in res:
            xml_text = shell("cat /sdcard/uidump.xml")
            if xml_text.strip().startswith("<"):
                return ET.fromstring(xml_text)
        time.sleep(0.5)
    raise RuntimeError("Failed to dump UI XML")


def flatten(root):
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


def texts_of(nodes):
    out = []
    for n in nodes:
        t = (n["text"] or n["desc"]).strip()
        if t and t not in out:
            out.append(t)
    return out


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


def extract_cards(root):
    """Collect visible mail-card containers (each clickable container holding sender + OTP capsule)."""
    cards = []
    for el in root.iter("node"):
        if el.attrib.get("clickable") != "true":
            continue
        sub_texts = []
        for sub in el.iter("node"):
            t = norm(sub.attrib.get("text", ""))
            d = norm(sub.attrib.get("content-desc", ""))
            if t:
                sub_texts.append(t)
            if d and d != t:
                sub_texts.append(d)
        # Filter to actual message cards (exclude tiny chips / bottom tabs / icon buttons).
        m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", el.attrib.get("bounds", ""))
        if not m:
            continue
        x1, y1, x2, y2 = map(int, m.groups())
        width = x2 - x1
        height = y2 - y1
        if width >= 800 and 180 <= height <= 700:
            joined = " | ".join(dict.fromkeys(sub_texts))
            if "synth@example.invalid" in joined:
                cards.append({
                    "bounds": [x1, y1, x2, y2],
                    "texts": list(dict.fromkeys(sub_texts)),
                })
    return cards


def tap(x, y, wait=0.8):
    shell(f"input tap {x} {y}")
    time.sleep(wait)


def tap_text(needle, exact=False, wait=1.0, optional=False):
    nodes = flatten(dump_tree())
    n = find_node(nodes, needle, exact=exact)
    if n is None:
        if optional:
            return None
        raise AssertionError(f"Node '{needle}' not found: {texts_of(nodes)[:35]}")
    tap(n["cx"], n["cy"], wait=wait)
    return n


def swipe(x1, y1, x2, y2, ms=350, wait=0.8):
    shell(f"input swipe {x1} {y1} {x2} {y2} {ms}")
    time.sleep(wait)


def main():
    imap_srv = ThreadedTCPServer(("127.0.0.1", IMAP_PORT), make_imap_handler(build_seed()))
    threading.Thread(target=imap_srv.serve_forever, daemon=True).start()

    assertions = {}
    meta = {}
    try:
        adb("reverse", f"tcp:{IMAP_PORT}", f"tcp:{IMAP_PORT}")
        shell("logcat -c")

        apk = os.path.join(REPO, "app", "build", "outputs", "apk", "debug", "app-debug.apk")
        adb("install", "-r", apk)
        shell("pm clear com.zmail.app")
        shell("am start -n com.zmail.app/com.zmail.MainActivity")
        time.sleep(3.0)

        tap_text("Don't allow", optional=True, wait=0.5)
        tap_text("不允许", optional=True, wait=0.5)
        tap_text("Allow", optional=True, wait=0.5)

        # Import synthetic P0 account
        tap_text("邮箱库", exact=True, wait=1.2)
        if tap_text("批量导入", exact=True, wait=1.2, optional=True) is None:
            tap_text("添加账号", wait=0.8)
            tap_text("批量导入账号", wait=1.2)
        nodes = flatten(dump_tree())
        edits = [n for n in nodes if "EditText" in n["cls"]]
        box = max(edits, key=lambda n: n["bounds"][3] - n["bounds"][1])
        tap(box["cx"], box["cy"], wait=0.4)
        shell(f"input text 'synth@example.invalid----fixturepass----127.0.0.1----{IMAP_PORT}----127.0.0.1----22325'")
        time.sleep(0.6)
        shell("input keyevent 4")
        time.sleep(0.6)
        p0 = find_node(flatten(dump_tree()), "P0 主要") or find_node(flatten(dump_tree()), "P0")
        if p0:
            tap(p0["cx"], p0["cy"], wait=0.4)
        imp = find_node(flatten(dump_tree()), "开始导入")
        if not imp:
            swipe(540, 1800, 540, 700, wait=0.6)
            imp = find_node(flatten(dump_tree()), "开始导入")
        assert imp is not None, "开始导入 not found"
        tap(imp["cx"], imp["cy"], wait=3.0)
        for _ in range(3):
            nodes = flatten(dump_tree())
            if find_node(nodes, "收件箱", exact=True):
                break
            close_btn = find_node(nodes, "完成", exact=True) or find_node(nodes, "关闭", exact=True) or find_node(nodes, "确定", exact=True)
            if close_btn:
                tap(close_btn["cx"], close_btn["cy"], wait=0.7)
            else:
                shell("input keyevent 4")
                time.sleep(0.7)

        # Sync inbox
        tap_text("收件箱", exact=True, wait=1.0)
        tap_text("刷新", optional=True, wait=3.5)
        time.sleep(2.0)

        # Open JP Auth, HTML Auth, and Hidden Only so all 3 full bodies download & update stored OTP
        tap_text("確認コードのお知らせ", wait=2.5)
        jp_nodes = flatten(dump_tree())
        assertions["jp_detail_otp_after_body_load"] = find_node(jp_nodes, "049218") is not None
        shell("input keyevent 4")
        time.sleep(0.8)

        if find_node(flatten(dump_tree()), "Security verification") is None:
            swipe(540, 1700, 540, 900, ms=300, wait=0.8)
        tap_text("Security verification", wait=2.5)
        html_detail_nodes = flatten(dump_tree())
        assertions["html_detail_real_otp_G_051234_loaded"] = find_node(html_detail_nodes, "G-051234") is not None
        assertions["html_detail_decoy_999888_suppressed"] = find_node(html_detail_nodes, "999888") is None
        shot("filter_gap_00_html_detail.png")
        shell("input keyevent 4")
        time.sleep(0.8)

        if find_node(flatten(dump_tree()), "Hidden Only") is None:
            swipe(540, 1700, 540, 900, ms=300, wait=0.8)
        tap_text("Hidden Only", wait=2.5)
        ho_nodes = flatten(dump_tree())
        assertions["hidden_only_detail_no_decoy_498735"] = (
            find_node(ho_nodes, "498735") is None and find_node(ho_nodes, "识别到验证码") is None
        )
        shell("input keyevent 4")
        time.sleep(0.8)

        # Scroll back to top and enter 验证码 quick filter
        swipe(540, 600, 540, 1750, ms=250, wait=0.7)
        tap_text("验证码", exact=True, wait=1.2)

        # Scroll step-by-step all the way to the bottom, recording every unique card and screen text!
        seen_cards = {}
        all_screen_texts = set()
        pages_scanned = 0
        previous_sig = None

        for step in range(8):
            root = dump_tree()
            nodes = flatten(root)
            if step == 0:
                shot("filter_gap_01_top.png")
            for t in texts_of(nodes):
                all_screen_texts.add(norm(t))
            cards = extract_cards(root)
            sig = tuple(tuple(c["texts"]) for c in cards)
            for c in cards:
                key = tuple(t for t in c["texts"] if t not in ("加星标", "取消星标", "synth@example.invalid"))
                seen_cards[key] = c["texts"]
            pages_scanned += 1
            if step > 0 and sig == previous_sig:
                # Reached end of filtered list (no further scroll movement).
                shot("filter_gap_02_scrolled_bottom.png")
                break
            previous_sig = sig
            swipe(540, 1750, 540, 700, ms=350, wait=0.9)
        else:
            shot("filter_gap_02_scrolled_bottom.png")

        # Helper to check SAME card contains both sender and exact copy capsule
        def has_card(sender, capsule_code):
            expected_cap = f"复制验证码 {capsule_code}".lower()
            for texts in seen_cards.values():
                low = [norm(t).lower() for t in texts]
                if any(sender.lower() == t for t in low) and any(expected_cap == t for t in low):
                    return True
            return False

        assertions["otp_filter_same_card_html_auth_and_G_051234_capsule"] = has_card("HTML Auth", "G-051234")
        assertions["otp_filter_same_card_korean_auth_and_062714_capsule"] = has_card("Auth Demo", "062714")
        assertions["otp_filter_same_card_jp_auth_and_049218_capsule"] = has_card("JP Auth", "049218")
        assertions["otp_filter_same_card_ru_auth_and_083719_capsule"] = has_card("RU Auth", "083719")

        joined_all = " | ".join(all_screen_texts)
        assertions["otp_filter_full_list_excludes_hidden_only_sender"] = "Hidden Only" not in joined_all
        assertions["otp_filter_full_list_excludes_hidden_decoy_498735"] = "498735" not in joined_all
        assertions["otp_filter_full_list_excludes_html_decoy_999888"] = "999888" not in joined_all
        assertions["otp_filter_full_list_excludes_promo_sender"] = "Shop Demo" not in joined_all
        assertions["otp_filter_full_list_excludes_promo_123456"] = "123456" not in joined_all
        assertions["otp_filter_exact_card_count_is_4"] = len(seen_cards) == 4

        logcat = shell("logcat -d -s AndroidRuntime:E")
        assertions["zero_fatal_exceptions"] = ("FATAL EXCEPTION" not in logcat)

        meta = {
            "pages_scanned": pages_scanned,
            "unique_cards_count": len(seen_cards),
            "unique_cards": [list(v) for v in seen_cards.values()],
            "boolean_assertions_total": len(assertions),
            "boolean_assertions_passed": sum(1 for v in assertions.values() if v is True),
            "boolean_assertions_failed": sum(1 for v in assertions.values() if v is False),
        }
        payload = {"assertions": assertions, "metrics": meta}
        out_path = os.path.join(SHOT_DIR, "results_056_otp_filter_gap.json")
        with open(out_path, "w", encoding="utf-8") as f:
            json.dump(payload, f, ensure_ascii=False, indent=2)
        print("GAP_RESULTS:", json.dumps(payload, ensure_ascii=False, indent=2))
    finally:
        imap_srv.shutdown()


if __name__ == "__main__":
    main()
