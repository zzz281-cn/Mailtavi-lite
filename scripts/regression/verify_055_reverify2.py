"""Independent re-verification round 2 (results_055_reverify2.json) for Mailtavi lite 0.5.5.

Preserves results_055_reader_e2e.json and results_055_reverify.json untouched.
Explicitly verifies with exact=True button clicks (NO relaxed assertions):
1. Saved key bound to https://mock-ai.example.invalid/v1.
2. Mutating Base URL port to :8443 -> exact tap on "测试连接" button -> asserts click succeeded
   AND scrolls if needed to capture exact refusal message "不会向新地址复用旧 API Key" + screenshot.
3. Typing an unsaved draft key on :8443 -> changing Base URL to https://other.example.invalid/v1
   -> asserts unsaved draft key is cleared immediately and explicit notice is shown + screenshot.
"""
import json
import os
import re
import subprocess
import time
import xml.etree.ElementTree as ET

SERIAL = os.environ.get("ZMAIL_EMU_SERIAL", "emulator-5580")
ADB = os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk", "platform-tools", "adb.exe")
REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
SHOT_DIR = os.path.join(REPO, "docs", "screenshots", "0.5.5")
os.makedirs(SHOT_DIR, exist_ok=True)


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
                        "clickable": n.attrib.get("clickable", "false") == "true",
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


def tap_exact_button(label, wait=1.0):
    nodes = dump_ui()
    n = find_node(nodes, label, exact=True)
    assert n is not None, f"Exact button '{label}' not found in UI: {texts_of(nodes)[:35]}"
    tap(n["cx"], n["cy"], wait=wait)
    return n


def swipe(x1, y1, x2, y2, ms=350, wait=0.7):
    shell(f"input swipe {x1} {y1} {x2} {y2} {ms}")
    time.sleep(wait)


def clear_and_type(edit_node, text, max_backspaces=55):
    tap(edit_node["cx"], edit_node["cy"], wait=0.35)
    shell("input keyevent KEYCODE_MOVE_END")
    for _ in range(max_backspaces):
        shell("input keyevent 67")
    shell(f"input text '{text}'")
    time.sleep(0.35)
    shell("input keyevent 4")
    time.sleep(0.5)


def main():
    results = {}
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

    tap_exact_button("设置", wait=1.0)
    n_trans = find_node(dump_ui(), "语言与翻译")
    assert n_trans is not None, "语言与翻译 row not found"
    tap(n_trans["cx"], n_trans["cy"], wait=1.0)

    # Scroll to AI section
    swipe(540, 1900, 540, 400, wait=0.7)
    swipe(540, 1900, 540, 400, wait=0.7)
    nodes = dump_ui()
    edits = [n for n in nodes if "EditText" in n["cls"]]
    assert len(edits) >= 3, f"Expected 3 AI EditTexts, got {len(edits)}: {texts_of(nodes)[:30]}"

    # 1. Save initial endpoint + model + key
    clear_and_type(edits[0], "https://mock-ai.example.invalid/v1", max_backspaces=5)
    edits = [n for n in dump_ui() if "EditText" in n["cls"]]
    clear_and_type(edits[1], "mock-model", max_backspaces=5)
    edits = [n for n in dump_ui() if "EditText" in n["cls"]]
    clear_and_type(edits[2], "sk-mock-0000-1234", max_backspaces=5)
    tap_exact_button("保存配置", wait=1.6)

    saved_nodes = dump_ui()
    saved_blob = " ".join(texts_of(saved_nodes))
    results["saved_key_bound_to_initial_endpoint"] = (
        "已绑定当前地址" in saved_blob and "1234" in saved_blob and "sk-mock-0000-1234" not in saved_blob
    )
    assert results["saved_key_bound_to_initial_endpoint"], f"Saved key binding missing: {saved_blob[:400]}"

    # 2. Mutate ONLY port to :8443 without typing a new key, click exact "测试连接" button
    edits = [n for n in dump_ui() if "EditText" in n["cls"]]
    clear_and_type(edits[0], "https://mock-ai.example.invalid:8443/v1", max_backspaces=50)
    warn_nodes = dump_ui()
    warn_blob = " ".join(texts_of(warn_nodes))
    results["endpoint_changed_warning_shown"] = "检测到接口地址变更" in warn_blob

    # Exact click on the button itself (never matches warning text!)
    btn = tap_exact_button("测试连接", wait=1.8)
    results["exact_test_button_clicked"] = True
    print(f"CLICKED exact '测试连接' button at ({btn['cx']}, {btn['cy']})")

    refused_nodes = dump_ui()
    refused_blob = " ".join(texts_of(refused_nodes))
    if "不会向新地址复用旧 API Key" not in refused_blob:
        swipe(540, 1700, 540, 900, wait=0.7)
        refused_nodes = dump_ui()
        refused_blob = " ".join(texts_of(refused_nodes))
    print("AFTER_EXACT_TEST_CONN:", refused_blob[:500])
    shot("reverify2_15c_test_conn_refused.png")
    results["test_conn_refuses_old_key_on_new_port"] = "不会向新地址复用旧 API Key" in refused_blob
    assert results["test_conn_refuses_old_key_on_new_port"], f"Refusal notice missing: {refused_blob[:500]}"

    # 3. Scroll slightly back up if needed, type UNSAVED draft key on :8443, then change URL to other host!
    edits = [n for n in dump_ui() if "EditText" in n["cls"]]
    if len(edits) < 3:
        swipe(540, 700, 540, 1600, wait=0.7)
        edits = [n for n in dump_ui() if "EditText" in n["cls"]]
    assert len(edits) >= 3, f"Expected 3 AI EditTexts for draft test, got {len(edits)}"
    clear_and_type(edits[2], "sk-unsaved-draft-9999", max_backspaces=5)
    # Change URL to a different host -> draft key MUST be cleared immediately!
    edits = [n for n in dump_ui() if "EditText" in n["cls"]]
    clear_and_type(edits[0], "https://other.example.invalid/v1", max_backspaces=55)
    draft_nodes = dump_ui()
    draft_blob = " ".join(texts_of(draft_nodes))
    print("AFTER_DRAFT_HOST_CHANGE:", draft_blob[:500])
    shot("reverify2_15d_draft_key_cleared.png")
    results["draft_key_cleared_notice_shown"] = "已清除刚才输入的未保存 API Key" in draft_blob
    results["draft_key_not_leaked_in_ui"] = "sk-unsaved-draft-9999" not in draft_blob
    assert results["draft_key_cleared_notice_shown"], f"Draft key cleared notice missing: {draft_blob[:500]}"

    # 4. Click exact "测试连接" now -> must STILL refuse saved old key (never sent to other host!)
    tap_exact_button("测试连接", wait=1.5)
    after_other_blob = " ".join(texts_of(dump_ui()))
    results["other_host_still_refuses_old_key"] = "不会向新地址复用旧 API Key" in after_other_blob
    assert results["other_host_still_refuses_old_key"], f"Other host refusal missing: {after_other_blob[:500]}"

    # Check logs for zero crashes and zero key leaks
    logcat_all = shell("logcat -d")
    results["crash_free"] = "FATAL EXCEPTION" not in shell("logcat -d -s AndroidRuntime:E")
    results["no_keys_in_logs"] = (
        "sk-mock-0000-1234" not in logcat_all and "sk-unsaved-draft-9999" not in logcat_all
    )

    out_path = os.path.join(SHOT_DIR, "results_055_reverify2.json")
    with open(out_path, "w", encoding="utf-8") as f:
        json.dump(results, f, ensure_ascii=False, indent=2)
    print("REVERIFY2_RESULTS:", json.dumps(results, ensure_ascii=False))


if __name__ == "__main__":
    main()
