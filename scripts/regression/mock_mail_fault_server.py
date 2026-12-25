"""Reusable local loopback IMAP/SMTP mock server with fault injection.

Binds strictly to 127.0.0.1:21143 (IMAP) and 127.0.0.1:21025 (SMTP).
Also exposes a local control HTTP endpoint on 127.0.0.1:21080 so regression
scripts can switch fault modes dynamically and inspect delivery counts.

Fictional accounts accepted:
  alice@example.invalid / demo-pass
  bob@example.invalid   / demo-pass
  carol@example.invalid / demo-pass
"""
import base64
import email
from email import policy
import http.server
import json
import os
import re
import socketserver
import threading
import time

OUT_DIR = os.environ.get("ZMAIL_MOCK_OUT_DIR", os.environ.get("TEMP", "."))
STATE_FILE = os.path.join(OUT_DIR, "zmail_mock_fault_state.json")
LOG_FILE = os.path.join(OUT_DIR, "zmail_mock_fault.log")

VALID_USERS = {
    "alice@example.invalid": "demo-pass",
    "bob@example.invalid": "demo-pass",
    "carol@example.invalid": "demo-pass",
}

lock = threading.RLock()
state = {
    "imap_mode": "ok",       # ok | drop_after_login | drop_immediately
    "smtp_mode": "ok",       # ok | drop_after_data_dot | temp_fail_451_once
    "imap_connects": 0,
    "smtp_connects": 0,
    "smtp_data_count": 0,
    "smtp_temp_fail_sent": False,
    "smtp_temp_fail_remaining": 0,
    "delivered": [],
    "flags": {},
}

SEED_MESSAGES = [
    (7, "Mock Sender <mock-sender@example.invalid>", "E2E 收信验收 030", "来自本机模拟服务器的验收正文，验证码 482910。这是一段用于大字体和深色模式阅读检查的多行中文正文，包含链接说明与段落间隔。\n\n第二段：请确认在 1.5x 与 2.0x 字体缩放下仍可完整阅读与滚动，按钮无重叠或裁切。"),
    (8, "System Notice <notice@example.invalid>", "月度账单与多账号测试通知", "用于验证多账号分组、搜索、深色模式以及横竖屏切换下的列表可读性。"),
]

def build_mime(sender, to_addr, subject, body, uid):
    subj_b64 = base64.b64encode(subject.encode("utf-8")).decode("ascii")
    body_b64 = base64.b64encode(body.encode("utf-8")).decode("ascii")
    return (
        f"From: {sender}\r\n"
        f"To: {to_addr}\r\n"
        f"Date: Wed, 23 Dec 2026 14:30:0{uid % 10} +0800\r\n"
        f"Message-ID: <seed-{uid}@example.invalid>\r\n"
        f"Subject: =?UTF-8?B?{subj_b64}?=\r\n"
        "MIME-Version: 1.0\r\n"
        "Content-Type: text/plain; charset=UTF-8\r\n"
        "Content-Transfer-Encoding: base64\r\n"
        "\r\n"
        f"{body_b64}\r\n"
    ).encode("ascii")

def log(msg):
    line = f"[{time.strftime('%H:%M:%S')}] {msg}\n"
    with lock:
        with open(LOG_FILE, "a", encoding="utf-8") as f:
            f.write(line)
    print(line, end="", flush=True)

def persist_state():
    with lock:
        with open(STATE_FILE, "w", encoding="utf-8") as f:
            json.dump(state, f, ensure_ascii=False, indent=2)

class ThreadedTCPServer(socketserver.ThreadingMixIn, socketserver.TCPServer):
    allow_reuse_address = True
    daemon_threads = True

class ImapHandler(socketserver.StreamRequestHandler):
    def send_line(self, line: str):
        self.wfile.write((line + "\r\n").encode("iso-8859-1"))
        self.wfile.flush()

    def handle(self):
        with lock:
            state["imap_connects"] += 1
            mode = state["imap_mode"]
        log(f"IMAP connect mode={mode} from {self.client_address}")
        if mode == "drop_immediately":
            log("IMAP fault: dropping immediately")
            return
        user = None
        self.send_line("* OK [CAPABILITY IMAP4rev1 AUTH=PLAIN] Local mock IMAP ready")
        while True:
            raw_line = self.rfile.readline()
            if not raw_line:
                break
            line = raw_line.decode("iso-8859-1", errors="replace").rstrip("\r\n")
            if not line:
                continue
            parts = line.split(" ", 1)
            tag = parts[0]
            cmd = parts[1] if len(parts) > 1 else ""
            upper = cmd.upper()
            log(f"IMAP < {tag} {cmd[:100]}")
            if upper == "CAPABILITY":
                self.send_line("* CAPABILITY IMAP4rev1 AUTH=PLAIN")
                self.send_line(f"{tag} OK CAPABILITY completed")
            elif upper.startswith("LOGIN "):
                matched_user = None
                for u, p in VALID_USERS.items():
                    if f'"{u}" "{p}"' in cmd or f"{u} {p}" in cmd:
                        matched_user = u
                        break
                if matched_user:
                    user = matched_user
                    if mode == "drop_after_login":
                        log("IMAP fault: dropping right after LOGIN")
                        return
                    self.send_line(f"{tag} OK LOGIN completed")
                else:
                    self.send_line(f"{tag} NO bad credentials")
            elif upper == "LOGOUT":
                self.send_line("* BYE mock logout")
                self.send_line(f"{tag} OK LOGOUT completed")
                break
            elif upper == "NOOP":
                self.send_line(f"{tag} OK NOOP completed")
            elif not user:
                self.send_line(f"{tag} NO login required")
            elif upper.startswith("LIST "):
                self.send_line('* LIST (\\HasNoChildren) "/" "INBOX"')
                self.send_line('* LIST (\\HasNoChildren \\Sent) "/" "Sent"')
                self.send_line('* LIST (\\HasNoChildren \\Trash) "/" "Trash"')
                self.send_line(f"{tag} OK LIST completed")
            elif upper.startswith("STATUS "):
                with lock:
                    unseen = sum(1 for uid, *_ in SEED_MESSAGES if "\\Seen" not in state["flags"].get(f"{user}:{uid}", []))
                self.send_line(f"* STATUS INBOX (MESSAGES {len(SEED_MESSAGES)} UNSEEN {unseen} UIDVALIDITY 42 UIDNEXT 9)")
                self.send_line(f"{tag} OK STATUS completed")
            elif upper.startswith("EXAMINE ") or upper.startswith("SELECT "):
                self.send_line(f"* {len(SEED_MESSAGES)} EXISTS")
                self.send_line("* 0 RECENT")
                self.send_line("* OK [UIDVALIDITY 42] valid")
                self.send_line("* OK [UIDNEXT 9] next")
                self.send_line(f"{tag} OK [READ-WRITE] selected")
            elif upper.startswith("UID SEARCH"):
                self.send_line("* SEARCH " + " ".join(str(u) for u, *_ in SEED_MESSAGES))
                self.send_line(f"{tag} OK UID SEARCH completed")
            elif upper.startswith("UID STORE "):
                m_uid = re.match(r"UID STORE (\d+)", cmd, re.IGNORECASE)
                m_fl = re.search(r"(\+FLAGS|-FLAGS).*?\(([^)]*)\)", cmd, re.IGNORECASE)
                uid = int(m_uid.group(1)) if m_uid else 7
                key = f"{user}:{uid}"
                with lock:
                    cur = set(state["flags"].get(key, []))
                    if m_fl:
                        op, fl = m_fl.group(1).upper(), m_fl.group(2).split()
                        if op == "+FLAGS":
                            cur.update(fl)
                        else:
                            cur.difference_update(fl)
                    state["flags"][key] = sorted(cur)
                fl_str = " ".join(sorted(cur))
                self.send_line(f"* 1 FETCH (UID {uid} FLAGS ({fl_str}))")
                self.send_line(f"{tag} OK UID STORE completed")
            elif upper.startswith("UID FETCH "):
                m_range = re.match(r"UID FETCH ([\d:,]+)", cmd, re.IGNORECASE)
                target_uids = []
                if m_range:
                    spec = m_range.group(1)
                    for part in spec.split(","):
                        if ":" in part:
                            a, b = part.split(":", 1)
                            lo = int(a)
                            hi = 999 if b == "*" else int(b)
                            target_uids.extend(u for u, *_ in SEED_MESSAGES if lo <= u <= hi)
                        else:
                            target_uids.append(int(part))
                else:
                    target_uids = [u for u, *_ in SEED_MESSAGES]
                for idx, (uid, sender, subject, body) in enumerate(SEED_MESSAGES, 1):
                    if uid not in target_uids:
                        continue
                    mime = build_mime(sender, user, subject, body, uid)
                    with lock:
                        fl_str = " ".join(state["flags"].get(f"{user}:{uid}", []))
                    if "HEADER.FIELDS" in upper:
                        hdr = mime.split(b"\r\n\r\n", 1)[0] + b"\r\n\r\n"
                        section = "HEADER.FIELDS (DATE FROM TO SUBJECT MESSAGE-ID CONTENT-TYPE)"
                        self.send_line(f"* {idx} FETCH (UID {uid} FLAGS ({fl_str}) RFC822.SIZE {len(mime)} BODY[{section}] {{{len(hdr)}}}")
                        self.wfile.write(hdr + b")\r\n")
                        self.wfile.flush()
                    elif "BODY.PEEK[]<0.16384>" in upper:
                        chunk = mime[:16384]
                        self.send_line(f"* {idx} FETCH (UID {uid} FLAGS ({fl_str}) RFC822.SIZE {len(mime)} BODY[]<0> {{{len(chunk)}}}")
                        self.wfile.write(chunk + b")\r\n")
                        self.wfile.flush()
                    elif "BODY.PEEK[]" in upper or "BODY[]" in upper or "RFC822" in upper:
                        self.send_line(f"* {idx} FETCH (UID {uid} FLAGS ({fl_str}) RFC822.SIZE {len(mime)} BODY[] {{{len(mime)}}}")
                        self.wfile.write(mime + b")\r\n")
                        self.wfile.flush()
                    else:
                        self.send_line(f"* {idx} FETCH (UID {uid} FLAGS ({fl_str}) RFC822.SIZE {len(mime)})")
                self.send_line(f"{tag} OK UID FETCH completed")
            else:
                self.send_line(f"{tag} OK ignored")

class SmtpHandler(socketserver.StreamRequestHandler):
    def send_line(self, line: str):
        self.wfile.write((line + "\r\n").encode("iso-8859-1"))
        self.wfile.flush()

    def handle(self):
        with lock:
            state["smtp_connects"] += 1
            mode = state["smtp_mode"]
        log(f"SMTP connect mode={mode} from {self.client_address}")
        authed_user = None
        mail_from = ""
        rcpt_to = []
        self.send_line("220 localhost ESMTP mock ready")
        while True:
            raw_line = self.rfile.readline()
            if not raw_line:
                break
            line = raw_line.decode("iso-8859-1", errors="replace").rstrip("\r\n")
            upper = line.upper()
            log(f"SMTP < {line[:100]}")
            if upper.startswith("EHLO ") or upper.startswith("HELO "):
                self.send_line("250-localhost")
                self.send_line("250 AUTH PLAIN LOGIN")
            elif upper.startswith("AUTH PLAIN "):
                tok = line.split(" ", 2)[2].strip()
                try:
                    decoded = base64.b64decode(tok).decode("utf-8")
                    _, u, p = decoded.split("\x00")
                    if VALID_USERS.get(u) == p:
                        authed_user = u
                        self.send_line("235 Authentication successful")
                    else:
                        self.send_line("535 Authentication failed")
                except Exception:
                    self.send_line("535 Bad auth")
            elif upper == "QUIT":
                self.send_line("221 Bye")
                break
            elif not authed_user:
                self.send_line("530 Authentication required")
            elif upper.startswith("MAIL FROM:"):
                mail_from = line[10:].strip()
                rcpt_to = []
                self.send_line("250 OK")
            elif upper.startswith("RCPT TO:"):
                rcpt_to.append(line[8:].strip())
                self.send_line("250 OK")
            elif upper == "DATA":
                self.send_line("354 End data with <CR><LF>.<CR><LF>")
                raw_chunks = []
                while True:
                    dline = self.rfile.readline()
                    if not dline:
                        break
                    if dline in (b".\r\n", b".\n"):
                        break
                    if dline.startswith(b".."):
                        dline = dline[1:]
                    raw_chunks.append(dline)
                raw_mime = b"".join(raw_chunks)
                parsed = email.message_from_bytes(raw_mime, policy=policy.default)
                body_part = parsed.get_body(preferencelist=("plain", "html"))
                body_text = body_part.get_content() if body_part else ""
                with lock:
                    cur_mode = state["smtp_mode"]
                    state["smtp_data_count"] += 1
                    rec = {
                        "mode": cur_mode,
                        "mail_from": mail_from,
                        "rcpt_to": rcpt_to,
                        "subject": str(parsed.get("Subject", "")),
                        "body": body_text.strip(),
                        "ts": time.strftime("%H:%M:%S"),
                    }
                    if cur_mode == "temp_fail_451_once" and not state["smtp_temp_fail_sent"]:
                        state["smtp_temp_fail_sent"] = True
                        persist_state()
                        log(f"SMTP fault: returning 451 temporary failure for {rec['subject']}")
                        self.send_line("451 4.3.0 Temporary server error")
                        continue
                    if cur_mode == "temp_fail_451_n" and state.get("smtp_temp_fail_remaining", 0) > 0:
                        state["smtp_temp_fail_remaining"] -= 1
                        state["smtp_temp_fail_sent"] = True
                        rem = state["smtp_temp_fail_remaining"]
                        persist_state()
                        log(f"SMTP fault: returning 451 temporary failure (remaining={rem}) for {rec['subject']}")
                        self.send_line("451 4.3.0 Temporary server error")
                        continue
                    state["delivered"].append(rec)
                persist_state()
                if cur_mode == "drop_after_data_dot":
                    log(f"SMTP fault: ACCEPTED then DROPPING after dot before 250! subject={rec['subject']}")
                    return
                log(f"SMTP DELIVERED: {json.dumps(rec, ensure_ascii=False)}")
                self.send_line("250 2.0.0 Queued by mock SMTP")
            else:
                self.send_line("250 OK")

class ControlHandler(http.server.BaseHTTPRequestHandler):
    def log_message(self, format, *args):
        pass

    def do_GET(self):
        with lock:
            body = json.dumps(state, ensure_ascii=False).encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_POST(self):
        length = int(self.headers.get("Content-Length", "0"))
        raw = self.rfile.read(length).decode("utf-8") if length else "{}"
        data = json.loads(raw)
        with lock:
            if "imap_mode" in data:
                state["imap_mode"] = data["imap_mode"]
            if "smtp_mode" in data:
                state["smtp_mode"] = data["smtp_mode"]
            if "smtp_temp_fail_remaining" in data:
                state["smtp_temp_fail_remaining"] = int(data["smtp_temp_fail_remaining"])
            if data.get("reset_delivered"):
                state["delivered"] = []
                state["smtp_data_count"] = 0
                state["smtp_temp_fail_sent"] = False
            body = json.dumps(state, ensure_ascii=False).encode("utf-8")
        persist_state()
        log(f"CONTROL update: {data}")
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

def main():
    if os.path.exists(LOG_FILE):
        os.remove(LOG_FILE)
    persist_state()
    imap_srv = ThreadedTCPServer(("127.0.0.1", 21143), ImapHandler)
    smtp_srv = ThreadedTCPServer(("127.0.0.1", 21025), SmtpHandler)
    ctrl_srv = http.server.ThreadingHTTPServer(("127.0.0.1", 21080), ControlHandler)
    threading.Thread(target=imap_srv.serve_forever, daemon=True).start()
    threading.Thread(target=smtp_srv.serve_forever, daemon=True).start()
    threading.Thread(target=ctrl_srv.serve_forever, daemon=True).start()
    log("MOCK_FAULT_SERVERS_READY imap=127.0.0.1:21143 smtp=127.0.0.1:21025 ctrl=127.0.0.1:21080")
    try:
        while True:
            time.sleep(0.5)
    except KeyboardInterrupt:
        pass
    finally:
        imap_srv.shutdown()
        smtp_srv.shutdown()
        ctrl_srv.shutdown()

if __name__ == "__main__":
    main()
