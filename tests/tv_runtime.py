"""Exercise storage, focus, search and SMB on an isolated Android TV emulator."""

import argparse
import base64
import os
import re
import shlex
import statistics
import sys
import subprocess
import time
import traceback
import zipfile
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = "com.reiniertutoriales.vireoexplorertv"
FIXTURE_DIR = "000-Vireo-CI"
FIXTURE_FILE = "vireo-fixture.txt"


class Tv:
    def __init__(self, serial):
        self.serial = serial

    def adb(self, *args):
        return subprocess.check_output(["adb", "-s", self.serial, *args], text=True, timeout=60)

    def setup_command(self, *args, timeout=10):
        return subprocess.check_output(
            ["adb", "-s", self.serial, *args], text=True,
            stderr=subprocess.STDOUT, timeout=timeout)

    def wait_ready(self, timeout=240):
        deadline = time.monotonic() + timeout
        consecutive = 0
        last = "not ready"
        while time.monotonic() < deadline:
            try:
                if (self.setup_command("get-state").strip() == "device"
                        and self.setup_command("shell", "getprop", "sys.boot_completed").strip() == "1"
                        and self.setup_command("shell", "pm", "path", "android").strip().startswith("package:")):
                    consecutive += 1
                    if consecutive >= 2:
                        print("ADB transport, Android boot and package manager ready", flush=True)
                        return
                else:
                    consecutive = 0
            except (subprocess.CalledProcessError, subprocess.TimeoutExpired) as error:
                consecutive = 0
                last = str(error)
            time.sleep(2)
        raise TimeoutError(f"Emulator readiness deadline exceeded: {last}")

    def configure_runtime(self):
        # Apply only after Android framework services are responsive.
        self.wait_ready()
        for name in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
            self.setup_command("shell", "settings", "put", "global", name, "0")
            if float(self.setup_command("shell", "settings", "get", "global", name).strip()) != 0:
                raise AssertionError(f"Animation setting not applied: {name}")
        print("Runtime animation settings verified", flush=True)

    def install(self, apk):
        self.wait_ready()
        result = self.setup_command("install", "--no-streaming", "-r", apk, timeout=90)
        if "Success" not in result.splitlines():
            raise AssertionError(f"APK installation failed: {result}")

    def screenshot(self, path):
        data = subprocess.check_output(["adb", "-s", self.serial, "exec-out", "screencap", "-p"], timeout=60)
        if not data.startswith(b"\x89PNG\r\n\x1a\n"):
            raise AssertionError("Invalid screenshot PNG")
        path.write_bytes(data)

    def key(self, name, long=False):
        flags = ("--longpress",) if long else ()
        self.adb("shell", "input", "keyevent", *flags, f"KEYCODE_{name}")

    def storage_access(self, allowed):
        api = int(self.adb("shell", "getprop", "ro.build.version.sdk").strip())
        if api >= 30:
            self.adb("shell", "appops", "set", "--uid", PACKAGE,
                     "MANAGE_EXTERNAL_STORAGE", "allow" if allowed else "default")
        else:
            for permission in ("READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE"):
                self.adb("shell", "pm", "grant" if allowed else "revoke",
                         PACKAGE, f"android.permission.{permission}")

    def launch(self):
        self.adb("shell", "am", "force-stop", PACKAGE)
        result = self.adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
        if "Status: ok" not in result:
            raise AssertionError(result)
        match = re.search(r"^TotalTime:\s*(\d+)", result, re.MULTILINE)
        return int(match[1]) if match else None

    def tree(self):
        # Instrumentation runs in a separate package; no fixed idle wait or stale XML.
        last = ""
        dismissed_updater = False
        dismissed_promotion = False
        for _ in range(5):
            last = self.adb("shell", "am", "instrument", "-w",
                            "com.reiniertutoriales.vireotest/.Hierarchy")
            match = re.search(r"^INSTRUMENTATION_RESULT: hierarchy=([A-Za-z0-9+/=]+)$",
                              last, re.MULTILINE)
            if match and "INSTRUMENTATION_CODE: -1" in last:
                root = ET.fromstring(base64.b64decode(match[1], validate=True))
                labels = {n.get("text") for n in root.iter("node") if n.get("text")}
                if (not dismissed_updater and labels == {"ConfigUpdater has stopped", "Close app", "Send feedback"}
                        and self.adb("shell", "getprop", "ro.build.version.sdk").strip() == "24"):
                    print("API 24 emulator: dismissing ConfigUpdater crash dialog once", flush=True)
                    dismissed_updater = True
                    self.key("BACK")
                    time.sleep(0.25)
                    continue
                if not dismissed_promotion and {"Go to Shop", "Dismiss"} <= labels and len(labels) <= 4:
                    print("Emulator launcher: dismissing its Shop promotion once", flush=True)
                    dismissed_promotion = True
                    self.key("BACK")
                    time.sleep(0.25)
                    continue
                if next(root.iter("node"), None) is not None:
                    return root
            time.sleep(0.25)
        raise AssertionError(f"No fresh instrumentation hierarchy: {last}")

    def find(self, predicate, label, focused=False, timeout=None, *, whole_tree=False):
        deadline = time.monotonic() + timeout if timeout is not None else None
        for _ in range(120 if deadline is not None else 5):
            tree = self.tree()
            scopes = [node for node in tree.iter("node") if node.get("focused") == "true"] if focused else [tree]
            for scope in scopes:
                for node in ((scope,) if whole_tree else scope.iter("node")):
                    if predicate(node):
                        return node
            if deadline is not None and time.monotonic() >= deadline:
                break
            time.sleep(0.25)
        labels = [node.get("text") for node in tree.iter("node") if node.get("text")]
        raise AssertionError(f"Missing {label!r}, focused={focused}. Screen: {labels}")

    def text(self, label, focused=False):
        return self.find(lambda node: node.get("text") == label, label, focused)

    def desc(self, label, focused=False):
        # Icon-only player transport buttons expose their action as a content description.
        return self.find(lambda node: node.get("content-desc") == label, label, focused)

    def labels(self):
        return [n.get("text") or n.get("content-desc") for n in self.tree().iter("node")
                if n.get("text") or n.get("content-desc")]

    @staticmethod
    def center(node):
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds", "")))
        return (x1 + x2) // 2, (y1 + y2) // 2

    def select(self, label, long=False, strict=False, description=False):
        attribute = "content-desc" if description else "text"
        attempts = set()
        for _ in range(10):
            tree = self.tree()
            target = next((node for node in tree.iter("node") if node.get(attribute) == label), None)
            focused = next((node for node in tree.iter("node") if node.get("focused") == "true"), None)
            if target is None or focused is None:
                break
            if target in list(focused.iter("node")):
                self.key("DPAD_CENTER", long=long)
                return
            x, y = self.center(focused)
            tx, ty = self.center(target)
            directions = [("RIGHT" if tx > x else "LEFT", abs(tx - x)),
                          ("DOWN" if ty > y else "UP", abs(ty - y))]
            for direction, distance in sorted(directions, key=lambda item: -item[1]):
                attempt = (x, y, direction)
                if distance > 8 and attempt not in attempts:
                    attempts.add(attempt)
                    self.key(f"DPAD_{direction}")
                    break
            else:
                break
        if long or strict:
            raise AssertionError(f"Cannot reach {label!r} using D-pad (long={long})")
        print(f"Touch fallback for {label!r}; not a D-pad pass", flush=True)
        self.tap(self.find(lambda node: node.get(attribute) == label, label))

    def tap(self, node):
        x, y = self.center(node)
        self.adb("shell", "input", "tap", str(x), str(y))

    def dismiss_keyboard(self):
        if "mInputShown=true" in self.adb("shell", "dumpsys", "input_method"):
            self.key("BACK")

    def submit_smb(self):
        # edit() already dismisses the IME. A second Back can close the SMB dialog.
        self.text("Server host or IP")
        for direction in ("DPAD_DOWN", "DPAD_DOWN", "DPAD_DOWN", "TAB", "TAB", "TAB", "TAB"):
            self.key(direction)
            for focused in self.tree().iter("node"):
                if focused.get("focused") == "true" and any(node.get("text") == "Connect" for node in focused.iter("node")):
                    print(f"SMB Connect focused through {direction}", flush=True)
                    self.key("DPAD_CENTER")
                    return
        raise AssertionError("Cannot reach Connect from the SMB password field.")

    def edit(self, index, value):
        for _ in range(10):
            fields = [node for node in self.tree().iter("node") if node.get("class") == "android.widget.EditText"]
            if len(fields) > index and fields[index].get("focused") == "true":
                self.adb("shell", "input", "text", value)
                self.dismiss_keyboard()
                return
            self.key("TAB")
        raise AssertionError(f"Cannot focus SMB input field {index}.")


def picker_cancellation(tv):
    tv.storage_access(False)
    tv.launch()
    tv.text("Internal", focused=True)
    tv.key("DPAD_CENTER")
    tv.text("Add a folder, or choose Allow access for shared storage and USB.")
    tv.select("Add folder")
    time.sleep(1)
    notices = ("Folder picker closed.", "Folder picker unavailable")
    resumed = tv.adb("shell", "dumpsys", "activity", "activities")
    if any(PACKAGE not in line for line in resumed.splitlines() if "topResumedActivity=" in line):
        tv.key("BACK")
    tv.find(lambda node: (node.get("text") or "").startswith(notices), "Folder picker status")
    tv.text("Add folder")
    print("PASS SAF dismissal returns to Files", flush=True)


def usb_navigation(tv, output):
    # A stock AVD cannot establish physical USB compatibility. Exercise the permission-free path.
    tv.storage_access(False)
    tv.launch()
    tv.text("Internal", focused=True)
    tv.key("DPAD_RIGHT")
    tv.text("USB", focused=True)
    tv.key("DPAD_CENTER")
    tv.text("System storage")
    tv.select("Refresh", strict=True)
    tv.text("Refresh", focused=True)
    tv.text("Add folder")
    tv.screenshot(output / "usb-storage.png")
    tv.key("BACK")
    tv.text("Internal", focused=True)
    print("PASS USB screen, refresh and Back without all-files access", flush=True)


def open_drawer_page(tv, label):
    """Opens a drawer page from a clean start using only the remote."""
    tv.launch()
    tv.text("Internal", focused=True)
    tv.key("DPAD_LEFT")
    # The drawer can initially focus the row nearest to the storage tile.
    for _ in range(7):
        if any(node.get("focused") == "true" and
               any(child.get("text") == label for child in node.iter("node"))
               for node in tv.tree().iter("node")):
            break
        tv.key("DPAD_DOWN")
    tv.text(label, focused=True)
    tv.key("DPAD_CENTER")


def reach_row(tv, label):
    """Focuses an entry of a vertical page, scrolling to it first, and returns the focused node."""
    for _ in range(24):
        tree = tv.tree()
        focused = next((node for node in tree.iter("node") if node.get("focused") == "true"), None)
        if focused is None:
            time.sleep(0.25)
            continue
        target = next((node for node in tree.iter("node") if node.get("text") == label), None)
        if target is None:
            tv.key("DPAD_DOWN")
            continue
        if target in list(focused.iter("node")):
            return focused
        x, y = tv.center(focused)
        tx, ty = tv.center(target)
        # Vertical first: Left from a full-width row would open the navigation drawer.
        if abs(ty - y) > 12:
            tv.key("DPAD_DOWN" if ty > y else "DPAD_UP")
        else:
            tv.key("DPAD_RIGHT" if tx > x else "DPAD_LEFT")
    raise AssertionError(f"Cannot focus {label!r} with the D-pad")


def choose_option(tv, label):
    reach_row(tv, label)
    tv.key("DPAD_CENTER")
    tv.find(lambda node: node.get("selected") == "true", f"{label} selected", focused=True, whole_tree=True)
    tv.text(label, focused=True)


def settings_options(tv, release, output):
    """Every Settings option must respond to the remote, keep focus, survive a restart and take effect."""
    folder = "000-Vireo-00-Options"
    tv.install(release)
    tv.adb("shell", "pm", "clear", PACKAGE)
    tv.storage_access(True)
    tv.adb("shell", f"mkdir -p /sdcard/{folder}; printf 1 > /sdcard/{folder}/a-small.txt; "
           f"printf 12345678901234567890 > /sdcard/{folder}/b-large.txt; touch /sdcard/{folder}/.vireo-hidden.txt")

    def listing():
        # Reading order: rows first, then columns.
        names = {"a-small.txt", "b-large.txt", ".vireo-hidden.txt"}
        found = [(tv.center(node)[1] // 20, tv.center(node)[0], node.get("text"))
                 for node in tv.tree().iter("node") if node.get("text") in names]
        return [name for _, _, name in sorted(found)]

    def open_folder():
        tv.launch()
        tv.text("Internal", focused=True)
        tv.key("DPAD_CENTER")
        tv.text(folder)
        tv.select(folder, strict=True)
        tv.text("a-small.txt")

    open_folder()
    if listing() != ["a-small.txt", "b-large.txt"]:
        raise AssertionError(f"Unexpected default listing: {listing()}")
    open_drawer_page(tv, "Settings")
    reach_row(tv, "Grid view")
    tv.text("Files are shown as cards", focused=True)
    tv.screenshot(output / "settings-top.png")
    tv.key("DPAD_CENTER")
    tv.text("Files are shown as rows", focused=True)
    reach_row(tv, "Hidden files")
    tv.key("DPAD_CENTER")
    tv.find(lambda node: node.get("selected") == "true", "Hidden files enabled", focused=True)
    for label in ("Name Z–A", "Smallest first", "Newest first", "Oldest first", "Name A–Z", "Largest first",
                  "CC S", "CC L", "3s", "10s"):
        choose_option(tv, label)
    print("PASS settings toggles, sort, subtitle size and slideshow with the remote", flush=True)
    reach_row(tv, "Clear playback resume history")
    tv.key("DPAD_CENTER")
    tv.text("Playback history cleared")
    tv.text("Clear playback resume history", focused=True)
    tv.screenshot(output / "settings-history-cleared.png")
    print("PASS clearing history confirms on screen and keeps focus", flush=True)

    reach_row(tv, "About VireoExplorerTV")
    tv.screenshot(output / "settings-about.png")
    tv.key("DPAD_CENTER")
    tv.text("Check for updates", focused=True)
    tv.key("BACK")
    tv.text("About VireoExplorerTV", focused=True)
    tv.key("DPAD_UP")
    tv.text("Clear playback resume history", focused=True)
    tv.key("BACK")
    tv.text("Internal", focused=True)
    print("PASS Back from updates returns to the Settings row that opened it", flush=True)

    open_drawer_page(tv, "Settings")
    tv.text("Files are shown as rows")
    for label in ("Largest first", "CC L", "10s"):
        node = reach_row(tv, label)
        if node.get("selected") != "true":
            raise AssertionError(f"{label!r} was not kept after a restart")
    open_folder()
    tv.text(".vireo-hidden.txt")
    if listing() != ["b-large.txt", "a-small.txt", ".vireo-hidden.txt"]:
        raise AssertionError(f"Settings did not reach the file list: {listing()}")
    tv.screenshot(output / "settings-applied.png")
    print("PASS settings survive a restart and change the file list", flush=True)


def check_for_update(tv, expected):
    """Runs the update check; returns False when GitHub refuses it for the runner's shared address."""
    limited = "GitHub rate limit reached. Try again in a few minutes."
    failed = "Could not check for updates. Try again later."
    for attempt in range(3):
        tv.text("Check for updates", focused=True)
        tv.key("DPAD_CENTER")
        answer = tv.find(lambda node: (node.get("text") or "").startswith((expected, limited, failed)),
                         "update check answer", timeout=30).get("text")
        if answer.startswith(expected):
            return True
        if answer == limited:
            print("SKIP update check: GitHub rate limit on this runner", flush=True)
            return False
        time.sleep(3 * (attempt + 1))
    print(tv.adb("logcat", "-d", "-s", "VireoUpdate:W"), flush=True)
    # Older Android versions trust fewer certificate authorities, so show the chain GitHub serves.
    chain = subprocess.run(["openssl", "s_client", "-connect", "api.github.com:443", "-servername", "api.github.com"],
                           stdin=subprocess.DEVNULL, capture_output=True, text=True, timeout=20, check=False).stdout
    print(chain[:chain.find("-----BEGIN")], flush=True)
    # Tell a refused connection of the emulator's network apart from a fault in the app.
    for host in ("api.github.com", "github.com"):
        print(tv.adb("shell", f"ping -c 1 -W 3 {host} 2>&1; true"), flush=True)
        resolved = subprocess.run(["getent", "ahostsv4", host], capture_output=True, text=True, timeout=10, check=False)
        print(f"Host resolves {host}: {resolved.stdout.split()[:1]}", flush=True)
    print(tv.adb("shell", "getprop | grep -E 'dns|proxy'; ip route; settings get global http_proxy; true"), flush=True)
    raise AssertionError("The update check failed three times")


def update_check(tv, release, output):
    tv.install(release)
    open_drawer_page(tv, "Support")
    # The build under test is the latest release or newer.
    if check_for_update(tv, "You have the latest version."):
        tv.screenshot(output / "support-up-to-date.png")
        print("PASS update check against the published release", flush=True)


def update_install(tv, fixture, output):
    """An old build must find, download, verify and hand the published release to the system installer."""
    api = int(tv.adb("shell", "getprop", "ro.build.version.sdk").strip())
    tv.adb("uninstall", PACKAGE)
    tv.install(fixture)
    if api < 26:
        tv.adb("shell", "settings", "put", "secure", "install_non_market_apps", "1")
    open_drawer_page(tv, "Support")
    if not check_for_update(tv, "Install version "):
        return
    tv.screenshot(output / "update-available.png")
    tv.key("DPAD_CENTER")
    if api >= 26:
        # Without the permission the app opens Android's own page and continues by itself afterwards.
        deadline = time.monotonic() + 15
        while any(PACKAGE + "/" in line for line in
                  tv.adb("shell", "dumpsys", "activity", "activities").splitlines()
                  if "topResumedActivity=" in line or "mResumedActivity" in line):
            if time.monotonic() >= deadline:
                raise AssertionError("Android's install permission page did not open")
            time.sleep(0.5)
        tv.screenshot(output / "update-permission.png")
        tv.adb("shell", "appops", "set", PACKAGE, "REQUEST_INSTALL_PACKAGES", "allow")
        tv.key("BACK")
        time.sleep(3)
        if not any(PACKAGE + "/" in line for line in
                   tv.adb("shell", "dumpsys", "activity", "activities").splitlines()
                   if "topResumedActivity=" in line or "mResumedActivity" in line):
            # Android 11 ends an app whose install permission changes. Opening it again must continue by itself.
            print("App ended by Android after the permission change; opening it again", flush=True)
            print(tv.adb("shell", f"dumpsys activity exit-info {PACKAGE} | head -20"), flush=True)
            tv.adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")

    def dialog_button(names):
        return tv.find(lambda node: (node.get("text") or "").lower() in names,
                       "system installer dialog", timeout=120).get("text")

    cancel = dialog_button({"cancel"})
    tv.screenshot(output / "update-installer.png")
    print("PASS update downloaded, verified and handed to the system installer", flush=True)
    tv.select(cancel)
    hint = "Download it from GitHub and install it on this TV."
    tv.find(lambda node: node.get("text") == hint, "update offered again after cancelling", timeout=20)
    tv.find(lambda node: (node.get("text") or "").startswith("Install version "), "install action", focused=True)
    print("PASS cancelling the installer returns to the update", flush=True)
    if api < 26:
        return
    tv.key("DPAD_CENTER")
    tv.select(dialog_button({"install", "update"}))
    # The fixture is signed with the runner's debug key, so Android must refuse the published release.
    answer = tv.find(lambda node: (node.get("text") or "").startswith(
        ("This update cannot replace", "The update could not be installed")),
        "explained installation failure", timeout=90).get("text")
    tv.screenshot(output / "update-refused.png")
    print(f"PASS refused installation is explained: {answer}", flush=True)


def support_navigation(tv, output):
    open_drawer_page(tv, "Support")
    tv.text("Check for updates", focused=True)
    tv.text("github.com/ReinierTutoriales/VireoExplorerTV/releases/latest")
    tv.screenshot(output / "support-updates.png")
    tv.key("DPAD_DOWN")
    tv.text("View releases on GitHub", focused=True)
    tv.key("DPAD_DOWN")
    tv.text("Report an issue", focused=True)
    tv.text("github.com/ReinierTutoriales/VireoExplorerTV/issues")
    tv.key("DPAD_DOWN")
    tv.text("Support the developer via PayPal", focused=True)
    tv.text("www.paypal.com/paypalme/ReinierTutoriales")
    tv.screenshot(output / "support-paypal.png")
    tv.key("BACK")
    tv.text("Internal", focused=True)
    print("PASS support links, remote focus and Back", flush=True)


def storage_and_timing(tv, output):
    tv.storage_access(True)
    tv.adb("shell", f"mkdir -p /sdcard/{FIXTURE_DIR}; touch /sdcard/{FIXTURE_DIR}/{FIXTURE_FILE}")
    starts = [tv.launch() for _ in range(5)]
    measured = [value for value in starts if value is not None]
    if measured:
        print(f"Release cold startup TotalTime ms: {measured}, median {statistics.median(measured)}", flush=True)
    (output / "release-startup.txt").write_text(f"Cold startup TotalTime samples (ms): {measured}\n")

    tv.adb("shell", "dumpsys", "gfxinfo", PACKAGE, "reset")
    tv.text("Internal", focused=True)
    tv.screenshot(output / "home-storage.png")
    tv.key("DPAD_CENTER")
    tv.text(FIXTURE_DIR, focused=True)
    tv.screenshot(output / "folder-grid.png")
    tv.key("PAGE_DOWN")
    # A page of compact folders can span more rows than a page of previews.
    for _ in range(6):
        tv.key("PAGE_UP")
        if any(n.get("focused") == "true" and any(c.get("text") == FIXTURE_DIR for c in n.iter("node"))
               for n in tv.tree().iter("node")):
            break
    tv.text(FIXTURE_DIR, focused=True)
    tv.key("DPAD_CENTER")
    tv.text(FIXTURE_FILE, focused=True)
    tv.key("DPAD_UP")
    tv.select("List view", strict=True, description=True)
    tv.text(FIXTURE_FILE, focused=True)
    tv.screenshot(output / "folder-list.png")
    tv.key("DPAD_UP")
    tv.select("Grid view", strict=True, description=True)
    tv.text(FIXTURE_FILE, focused=True)
    tv.key("DPAD_UP")
    tv.select("Properties", strict=True, description=True)
    tv.text("Properties")
    tv.key("BACK")
    tv.find(lambda node: node.get("content-desc") == "Properties", "details toggle", focused=True)
    tv.select(FIXTURE_FILE, long=True, strict=True)
    tv.text("Rename")
    tv.text("Delete")
    tv.key("BACK")
    tv.text(FIXTURE_FILE, focused=True)
    external_file = f"/sdcard/{FIXTURE_DIR}/zz-external-update.txt"
    try:
        # The writer is outside Vireo. No Refresh, Back or launch between these assertions.
        tv.adb("shell", "touch", external_file)
        tv.find(lambda n: n.get("text") == "zz-external-update.txt",
                "file added to the visible directory", timeout=8)
        tv.text(FIXTURE_FILE, focused=True)
        tv.adb("shell", "rm", external_file)
        deadline = time.monotonic() + 8
        while any(n.get("text") == "zz-external-update.txt" for n in tv.tree().iter("node")):
            if time.monotonic() >= deadline:
                raise AssertionError("Deleted file was not removed from the visible directory")
            time.sleep(0.25)
        tv.text(FIXTURE_FILE, focused=True)
    finally:
        tv.adb("shell", "rm", "-f", external_file)
    print("PASS live local folder updates from an external writer without losing D-pad focus", flush=True)
    tv.key("BACK")
    tv.text(FIXTURE_DIR, focused=True)
    output.mkdir(parents=True, exist_ok=True)
    (output / "release-framestats.txt").write_text(tv.adb("shell", "dumpsys", "gfxinfo", PACKAGE, "framestats"))
    print("PASS D-pad long press, action dialog and focus restoration", flush=True)


def storage_mutations(tv, output):
    """Exercise actual mutations, not just the availability of action buttons."""
    name = "000-Vireo-CI-mutations"
    root = f"/sdcard/{name}"
    source = "source.txt"
    renamed = "source.txt-renamed"
    payload = "Vireo mutation integrity fixture"
    tv.storage_access(True)
    # All paths are constant and restricted to this disposable emulator fixture.
    tv.adb("shell", f"rm -rf {root}; mkdir -p {root}/destination; printf '%s' '{payload}' > {root}/{source}")
    tv.launch()
    tv.select("Internal")
    tv.select(name)

    def check_file(path):
        actual = tv.adb("shell", "cat", path)
        if actual != payload:
            raise AssertionError(f"Unexpected content in {path}: {actual!r}")

    def check_absent(path):
        parent, name = path.rsplit("/", 1)
        # List the parent so a shell predicate failure cannot stand in for a
        # successful check, and a missing/unreadable directory fails the test.
        entries = tv.adb("shell", "ls", "-1a", parent).splitlines()
        if name in entries:
            raise AssertionError(f"Expected {path} to be absent; directory contains {entries!r}")

    def action(item, label):
        tv.select(item, long=True)
        tv.select(label)

    action(source, "Rename")
    field = tv.find(lambda node: node.get("class") == "android.widget.EditText", "rename field")
    if field.get("focused") != "true":
        raise AssertionError("Rename input does not have initial focus")
    tv.key("MOVE_END")
    tv.adb("shell", "input", "text", "-renamed")
    tv.dismiss_keyboard()
    tv.select("OK")
    tv.text(renamed)
    check_absent(f"{root}/{source}")
    check_file(f"{root}/{renamed}")

    action(renamed, "Copy")
    tv.select("destination")
    tv.select("Paste here")
    tv.text(renamed)
    check_file(f"{root}/{renamed}")
    check_file(f"{root}/destination/{renamed}")
    tv.key("BACK")

    action(renamed, "Create ZIP")
    tv.select("Create")
    archive = f"{renamed}.zip"
    tv.text(archive)
    local_zip = output / "mutation-fixture.zip"
    tv.adb("pull", f"{root}/{archive}", str(local_zip))
    with zipfile.ZipFile(local_zip) as zipped:
        if zipped.namelist() != [renamed] or zipped.read(renamed) != payload.encode():
            raise AssertionError("ZIP archive does not preserve source content")
    local_zip.unlink()
    check_file(f"{root}/{renamed}")

    action(renamed, "Delete")
    tv.text("Delete file?")
    tv.select("Cancel")
    check_file(f"{root}/{renamed}")
    action(renamed, "Delete")
    tv.text("Delete file?")
    tv.select("Delete")
    # Wait for the refreshed listing, then verify that only the selected file was deleted.
    for _ in range(10):
        if not any(node.get("text") == renamed for node in tv.tree().iter("node")):
            break
        time.sleep(0.25)
    check_absent(f"{root}/{renamed}")
    check_file(f"{root}/destination/{renamed}")

    action(archive, "Extract ZIP")
    tv.select("Extract")
    tv.text(renamed)
    tv.select(renamed)
    tv.text(renamed)
    check_file(f"{root}/{renamed}/{renamed}")
    tv.key("BACK")

    # Move the archive into a different folder; source must disappear and bytes remain valid.
    action(archive, "Move")
    tv.select("destination")
    tv.select("Paste here")
    tv.text(archive)
    check_absent(f"{root}/{archive}")
    tv.adb("pull", f"{root}/destination/{archive}", str(local_zip))
    with zipfile.ZipFile(local_zip) as zipped:
        if zipped.read(renamed) != payload.encode():
            raise AssertionError("Moved archive content changed")
    local_zip.unlink()
    print("PASS release rename, copy, ZIP creation/extraction, delete/cancel and move", flush=True)


def cleanup_review(tv, output):
    tv.storage_access(True)
    candidate = "/sdcard/000-vireo-review.tmp"
    protected = "/sdcard/000-vireo-keep.txt"
    aged = "/sdcard/000-vireo-aged.tmp"
    tv.adb("shell", f"printf disposable > {candidate}; printf keep > {protected}; printf old > {aged}")
    # API 24 toolbox touch rejects -t; the mtime check below then skips the deletion assertion.
    tv.adb("shell", f"touch -t 202001010000 {aged} 2>/dev/null; true")
    aged_mtime = tv.adb("shell", "stat", "-c", "%Y", aged).strip()
    aged_dated = aged_mtime.isdigit() and int(aged_mtime) < time.time() - 2 * 86400
    if not aged_dated:
        print(f"touch -t unsupported here (mtime {aged_mtime!r}); one-tap deletion not asserted", flush=True)
        # A fresh copy would stay as a second review candidate and change "Cleanup (1)".
        tv.adb("shell", "rm", "-f", aged)
    tv.launch()
    tv.text("Internal", focused=True)
    tv.key("DPAD_LEFT")
    tv.select("Cleaner", strict=True)
    tv.text("Applications", focused=True)
    tv.screenshot(output / "applications-tab.png")
    tv.select("Cleanup", strict=True)
    tv.text("Cleanup", focused=True)
    one_tap_ready = lambda: tv.find(lambda n: (n.get("text") or "").startswith("Temporary "),
                                    "one-tap cleanup scan", timeout=90)
    one_tap_ready()
    tv.key("DPAD_DOWN")
    tv.text("Clean all", focused=True)
    tv.screenshot(output / "cleanup-one-tap.png")
    tv.key("DPAD_DOWN")
    tv.text("Scan storage & clean files", focused=True)
    tv.screenshot(output / "cleanup-scan.png")
    tv.key("DPAD_DOWN")
    duplicates = "Duplicate photos, videos and music"
    tv.text(duplicates, focused=True)
    tv.key("DPAD_CENTER")
    tv.find(lambda root: duplicates in {n.get("text") for n in root.iter("node")}
            and not any(n.get("text") == "Cleanup" for n in root.iter("node")),
            "duplicate review", whole_tree=True)
    tv.screenshot(output / "media-duplicates.png")
    tv.key("BACK")
    tv.text("Cleanup", focused=True)
    one_tap_ready()
    tv.key("DPAD_DOWN")
    tv.text("Clean all", focused=True)
    tv.key("DPAD_CENTER")
    tv.text("Clean all junk?")
    tv.text("Cancel", focused=True)
    tv.key("DPAD_RIGHT")
    tv.text("Clean", focused=True)
    tv.key("DPAD_CENTER")
    deadline = time.monotonic() + 45
    while aged_dated and time.monotonic() < deadline:
        if Path(aged).name not in tv.adb("shell", "ls", "-1a", "/sdcard").splitlines():
            break
        time.sleep(0.5)
    else:
        if aged_dated:
            raise AssertionError("One-tap cleanup kept a temporary file untouched for years")
    # API 30+ shows Android's own cache confirmation, which ignores Back; decline it without clearing other apps.
    declined = False
    deadline = time.monotonic() + 40
    while True:
        labels = tv.labels()
        if "Clean all" in labels and any(label.startswith("Freed ") for label in labels):
            break
        if not declined and any(label.startswith("Clear temporary app files") for label in labels):
            negative = next(label for label in ("DENY", "Deny", "Cancel", "CANCEL") if label in labels)
            tv.select(negative)
            declined = True
            print(f"System cache confirmation declined with {negative!r}", flush=True)
        if time.monotonic() > deadline:
            raise AssertionError(f"One-tap cleanup did not report a result: {labels}")
        time.sleep(1)
    if tv.adb("shell", "cat", candidate).strip() != "disposable":
        raise AssertionError("One-tap cleanup removed a temporary file modified today")
    if tv.adb("shell", "cat", protected).strip() != "keep":
        raise AssertionError("One-tap cleanup modified an ordinary file")
    print("PASS one-tap cleanup removes only aged junk", flush=True)
    tv.select("Scan storage & clean files")
    def select_candidate():
        tv.text(Path(candidate).name)
        tv.select("Cleanup (1)", strict=True)
        tv.key("DPAD_DOWN")
        tv.text(Path(candidate).name, focused=True)
        tv.key("DPAD_CENTER")

    def open_confirmation():
        action = "Delete selected (1)"
        tv.text(action)
        tree = tv.tree()
        focused = next((node for node in tree.iter("node") if node.get("focused") == "true"), None)
        labels = {node.get("text") for node in focused.iter("node")} if focused is not None else set()
        if Path(candidate).name in labels:
            tv.key("DPAD_UP")
        elif action not in labels:
            tv.select("Cleanup (1)", strict=True)
            tv.key("DPAD_DOWN")
        tv.text(action, focused=True)
        tv.key("DPAD_CENTER")
        tv.text("Delete selected items?")
        tv.text("Cancel", focused=True)

    def confirm_with_remote():
        tv.key("DPAD_RIGHT")
        tv.text("Delete", focused=True)
        tv.key("DPAD_CENTER")

    select_candidate()
    open_confirmation()
    tv.key("DPAD_CENTER")  # The default action is Cancel.
    if tv.adb("shell", "cat", candidate).strip() != "disposable":
        raise AssertionError("Cancel changed the cleanup candidate")
    open_confirmation()
    # Replace the reviewed file after the confirmation opens, with the same name and length.
    replacement = candidate + ".replacement"
    tv.adb("shell", f"printf 'keep-new!!' > {replacement} && mv -f {replacement} {candidate}")
    tv.text("Delete selected items?")
    if tv.adb("shell", "cat", candidate).strip() != "keep-new!!":
        raise AssertionError("Replacement fixture did not reach the reviewed path")
    confirm_with_remote()
    tv.find(lambda n: "could not be deleted" in (n.get("text") or ""), "stale cleanup rejected", timeout=15)
    if tv.adb("shell", "cat", candidate).strip() != "keep-new!!":
        raise AssertionError("Cleanup deleted a replacement that was not reviewed")
    tv.find(lambda n: n.get("text") == Path(candidate).name, "replacement scanned", timeout=20)
    select_candidate()
    open_confirmation()
    confirm_with_remote()
    completed = tv.find(
        lambda node: re.fullmatch(r"Deleted size: .+ \((?:1 deleted, 1 failed|0 deleted, 2 failed)\)", node.get("text") or ""),
        "cleanup result", timeout=20,
    )
    if not (completed.get("text") or "").endswith("(1 deleted, 1 failed)"):
        tv.find(lambda n: n.get("text") == Path(candidate).name, "replacement after second rejection", timeout=20)
        reasons = [n.get("text") for n in tv.tree().iter("node") if n.get("text")]
        raise AssertionError(f"Second cleanup rejected the renewed review: {reasons}")
    if Path(candidate).name in tv.adb("shell", "ls", "-1a", "/sdcard").splitlines():
        raise AssertionError("Confirmed cleanup did not remove the selected file")
    if tv.adb("shell", "cat", protected).strip() != "keep":
        raise AssertionError("Cleanup modified an unselected file")
    print("PASS cleanup review, cancellation and confirmed deletion", flush=True)


def search_pagination(tv, output):
    tv.storage_access(True)
    tv.adb("shell", "mkdir", "-p", f"/sdcard/{FIXTURE_DIR}")
    tv.adb("shell", f"for i in $(seq 1 720); do touch /sdcard/{FIXTURE_DIR}/bulk-$i.txt; done")
    tv.launch()
    started = time.monotonic()
    tv.select("Documents")
    tv.text("Next results")
    first_page_elapsed = time.monotonic() - started
    tv.select("Next results")
    tv.find(lambda node: (node.get("text") or "").startswith("Page 2"), "second search page")
    (output / "release-search.txt").write_text(
        f"Search first-page observation including UI automation (seconds): {first_page_elapsed:.2f}\n"
    )
    print("PASS Search continues to a second page", flush=True)


def media_playback(tv, label, output):
    tv.select("vireo-playback.wav")
    pattern = re.compile(r"^(\d+):(\d{2}) / 0:40$")
    def position():
        node = tv.find(lambda n: pattern.fullmatch(n.get("text") or "") is not None,
                       "40-second audio timeline")
        m = pattern.fullmatch(node.get("text"))
        return int(m[1]) * 60 + int(m[2])
    deadline = time.monotonic() + 15
    while position() < 2:
        if time.monotonic() > deadline:
            raise AssertionError("Playback did not advance")
        time.sleep(0.5)
    tv.key("MEDIA_PLAY_PAUSE")
    tv.desc("Play")
    tv.screenshot(output / f"{label.replace(' ', '-')}-audio-paused.png")
    before = position()
    time.sleep(1.5)
    if abs(position() - before) > 1:
        raise AssertionError("Paused audio continued advancing")
    tv.key("MEDIA_FAST_FORWARD")
    if position() < before + 8:
        raise AssertionError("Audio seek did not advance by approximately ten seconds")
    # The focused bar moves a target with each D-pad press and seeks once, on key release.
    before_bar = position()
    tv.key("DPAD_UP")
    tv.key("DPAD_RIGHT")
    deadline = time.monotonic() + 10
    while position() < before_bar + 8:
        if time.monotonic() > deadline:
            raise AssertionError("Seek bar did not move playback by approximately ten seconds")
        time.sleep(0.5)
    tv.key("DPAD_DOWN")
    print(f"PASS {label} seek bar commits on release", flush=True)
    tv.key("MEDIA_PLAY_PAUSE")
    tv.desc("Pause")
    # One player serves the folder: the remote's Next key moves to the following file in place.
    def position_label():
        # The next file can be a video whose controls auto-hide after four seconds, which a slow
        # emulator's hierarchy dump can outlast. D-pad Up only reveals hidden controls.
        try:
            return tv.find(lambda n: re.fullmatch(r"\d+ of \d+", n.get("text") or "") is not None,
                           "playlist position").get("text")
        except AssertionError:
            tv.key("DPAD_UP")
            return tv.find(lambda n: re.fullmatch(r"\d+ of \d+", n.get("text") or "") is not None,
                           "playlist position").get("text")
    first = position_label()
    tv.key("MEDIA_NEXT")
    deadline = time.monotonic() + 15
    while position_label() == first:
        if time.monotonic() > deadline:
            raise AssertionError(f"Next did not leave playlist position {first}")
        time.sleep(0.5)
    print(f"PASS {label} playlist next from {first}", flush=True)
    for _ in range(3):
        tv.key("BACK")
        if "vireo-playback.wav" in tv.labels():
            break
    tv.text("vireo-playback.wav")
    print(f"PASS {label} audio playback, pause, seek, resume and exit", flush=True)


def report_playback_numbers(tv, label):
    # Diagnostics only: record measured numbers from the open Info panel and the app's memory.
    time.sleep(1.5)
    labels = tv.labels()
    numbers = [text for text in labels if text.startswith(("First frame after", "Read speed:", "Buffer:", "Dropped frames:", "Video "))]
    memory = tv.adb("shell", "dumpsys", "meminfo", PACKAGE)
    total = next((line.strip() for line in memory.splitlines() if line.strip().startswith(("TOTAL PSS:", "TOTAL:"))), "TOTAL n/a")
    print(f"METRICS {label}: {' | '.join(numbers) or 'no Info numbers'} | {' '.join(total.split()[:3])}", flush=True)


def video_playback(tv, label, output):
    tv.select("vireo-video.mp4", strict=True)
    # The first hierarchy dump can finish after the four-second auto-hide.
    # Pause is idempotent and reveals controls even when the surface has focus.
    deadline = time.monotonic() + 15
    while True:
        tv.key("MEDIA_PAUSE")
        labels = tv.labels()
        if any(text.startswith("ERROR_CODE_") for text in labels):
            raise AssertionError(f"{label} playback error before pause: {labels}")
        if "Play" in labels and "Info" in labels and "Fit" in labels:
            break
        if time.monotonic() >= deadline:
            raise AssertionError(f"{label} could not pause and reveal video controls: {labels}")
        time.sleep(0.25)
    tv.select("Info", strict=True, description=True)
    started = time.monotonic()
    deadline = started + 30
    while True:
        labels = [n.get("text") for n in tv.tree().iter("node") if n.get("text")]
        if "Video rendered" in labels:
            break
        if any(text.startswith("ERROR_CODE_") for text in labels):
            raise AssertionError(f"{label} playback error: {labels}")
        if time.monotonic() >= deadline:
            raise AssertionError(f"{label} first frame exceeded 30s: {labels}")
        time.sleep(0.25)
    print(f"{label} first frame observation after opening Info: {time.monotonic() - started:.2f}s", flush=True)
    report_playback_numbers(tv, label)
    tv.select("Info", strict=True, description=True)
    tv.select("Subtitles", strict=True, description=True)
    tv.text("Subtitles off", focused=True)
    tv.key("DPAD_DOWN")
    tv.find(lambda n: "vireo-video.srt" in (n.get("text") or ""),
            "focused sidecar subtitle track", focused=True)
    tv.key("DPAD_CENTER")
    # Closing the panel returns focus to the button that opened it.
    tv.desc("Subtitles", focused=True)
    tv.select("Info", strict=True, description=True)
    tv.find(lambda n: n.get("content-desc") == "Selected", "selected track icon")
    tv.find(lambda n: (n.get("text") or "").startswith("application/x-media3-cues"),
            "selected subtitle track")
    tv.key("MEDIA_PLAY")
    tv.text("Subtitle cue active")
    tv.key("MEDIA_PAUSE")
    tv.screenshot(output / f"{label.replace(' ', '-')}-video-subtitle.png")
    tv.desc("Play")
    tv.select("Info", strict=True, description=True)
    tv.select("Fit", strict=True, description=True)
    tv.desc("Zoom")
    tv.select("Zoom", strict=True, description=True)
    tv.desc("Stretch")
    tv.select("Stretch", strict=True, description=True)
    tv.desc("Fit")
    tv.key("MEDIA_PLAY")
    # OK must pause after the overlay hides, even if a hierarchy capture
    # would miss the brief visible playback controls.
    time.sleep(5)
    if any(n.get("content-desc") == "Pause" for n in tv.tree().iter("node")):
        raise AssertionError("Video overlay did not hide")
    tv.key("DPAD_CENTER")
    tv.desc("Play")
    tv.key("BACK")
    tv.text("vireo-video.mp4")
    print(f"PASS {label} video rendered, subtitle cue, aspect modes, auto-hide and OK pause", flush=True)


def multitrack_playback(tv, label, output):
    tv.select("vireo-multitrack.mkv", strict=True)
    deadline = time.monotonic() + 30
    while True:
        tv.key("MEDIA_PAUSE")
        labels = tv.labels()
        if any(text.startswith("ERROR_CODE_") for text in labels):
            raise AssertionError(f"{label} MKV playback error: {labels}")
        if "Play" in labels and "Info" in labels:
            break
        if time.monotonic() >= deadline:
            raise AssertionError(f"{label} MKV controls unavailable: {labels}")
        time.sleep(0.25)
    tv.select("Info", strict=True, description=True)
    deadline = time.monotonic() + 30
    while True:
        tree = tv.tree()
        labels = [n.get("text") for n in tree.iter("node") if n.get("text")]
        descs = [n.get("content-desc") for n in tree.iter("node") if n.get("content-desc")]
        if any(text.startswith("ERROR_CODE_") for text in labels):
            raise AssertionError(f"{label} MKV decode error: {labels}")
        if "Video rendered" in labels and "Selected" in descs and any(text.startswith("audio/mp4a-latm") for text in labels):
            break
        if time.monotonic() >= deadline:
            raise AssertionError(f"{label} MKV H264/AAC not ready: {labels}")
        time.sleep(0.25)
    tv.select("Info", strict=True, description=True)
    tv.select("Subtitles", strict=True, description=True)
    tv.text("Subtitles off", focused=True)
    tv.key("DPAD_DOWN")
    tv.find(lambda n: bool(n.get("text")) and n.get("text") != "Subtitles off",
            "focused embedded subtitle", focused=True)
    tv.key("DPAD_CENTER")
    # Closing the panel returns focus to the button that opened it.
    tv.desc("Subtitles", focused=True)
    tv.select("Info", strict=True, description=True)
    tv.key("MEDIA_PLAY")
    tv.text("Subtitle cue active")
    tv.key("MEDIA_PAUSE")
    tv.screenshot(output / f"{label.replace(' ', '-')}-mkv-embedded.png")
    tv.select("Info", strict=True, description=True)
    tv.key("BACK")
    tv.text("vireo-multitrack.mkv")
    print(f"PASS {label} Matroska H264/AAC and embedded subtitle cue", flush=True)


def image_viewing(tv, label, output, after_smb_idle=False):
    name = "vireo-image.png"
    if after_smb_idle:
        # Leave the connection idle longer than the old ten-second socket timeout.
        time.sleep(12)
    tv.select(name)
    started = time.monotonic()
    deadline = 8 if after_smb_idle else 30
    tv.find(lambda node: node.get("content-desc") == name, "decoded image", timeout=deadline)
    elapsed = time.monotonic() - started
    if after_smb_idle and elapsed >= deadline:
        raise AssertionError(f"Image after idle SMB connection took {elapsed:.2f}s")
    print(f"{label} image observed after {elapsed:.2f}s including automation", flush=True)
    tv.select("Zoom +", description=True)
    tv.desc("Pan")
    tv.select("Rotate", description=True)
    tv.screenshot(output / f"{label.replace(' ', '-')}-image.png")
    tv.select("Back", description=True)
    tv.text(name)
    print(f"PASS {label} image decode, zoom and return", flush=True)


def verify_large_image(tv, output, label, *, remote=False):
    image = "vireo-large-image.png"
    tv.select(image, strict=True)
    started = time.monotonic()
    deadline = started + 60
    previous = None
    while True:
        nodes = list(tv.tree().iter("node"))
        if any(n.get("content-desc") == image for n in nodes):
            break
        labels = [n.get("text") for n in nodes if n.get("text")]
        phase = next((value for value in labels if value.startswith((
            "Reading network image", "Decoding image", "Loading image", "Could not read",
            "Not enough free space"))), None)
        if phase and phase != previous:
            print(f"{label} at {time.monotonic() - started:.1f}s: {phase}", flush=True)
            previous = phase
        if phase and phase.startswith(("Could not read", "Not enough free space")):
            raise AssertionError(f"{label}: {phase}")
        if time.monotonic() >= deadline:
            raise AssertionError(f"{label}: no decoded PNG after 60s; last phase={previous!r}")
        time.sleep(0.5)
    print(f"PASS {label} PNG larger than 32 MiB ({time.monotonic() - started:.1f}s)", flush=True)
    tv.screenshot(output / ("release-smb-large-image.png" if remote else "release-local-large-image.png"))
    tv.select("Back", strict=True, description=True)
    tv.text(image)


def large_local_image(tv, fixture, output):
    tv.storage_access(True)
    folder = "/sdcard/000-Vireo-large-image"
    image = Path(fixture).parent / "vireo-large-image.png"
    tv.adb("shell", "mkdir", "-p", folder)
    tv.adb("push", str(image), f"{folder}/{image.name}")
    tv.launch()
    tv.select("Internal")
    tv.select("000-Vireo-large-image", strict=True)
    verify_large_image(tv, output, "release local")


def large_smb_image(tv, output):
    verify_large_image(tv, output, "release SMB", remote=True)

# Software-emulated decoding of the >32 MiB PNG took 55 s on API 36 (run 50887882602) and 99 s on
# run 50895725451: the bound catches hangs, not emulator speed.
PNG_PROBE_TIMEOUT_S = 300


def probe_native_png_decoders(tv, fixture):
    """Measure APIs separately without using the app's image viewer or SMB."""
    test_package = "com.reiniertutoriales.vireotest"
    fixture_dir = Path(fixture).parent
    names = (("vireo-image.png", "png-probe-small.png"),
             ("vireo-large-image.png", "png-probe-large.png"))
    adb = ["adb", "-s", tv.serial]
    for source, private_name in names:
        command = f"run-as {test_package} sh -c 'mkdir -p files && cat > files/{private_name}'"
        with (fixture_dir / source).open("rb") as stream:
            subprocess.run([*adb, "shell", "-T", command], stdin=stream, check=True, timeout=45)

    failures = []
    for decoder in ("factory", "region"):
        try:
            result = tv.setup_command("shell", "am", "instrument", "-w", "-e", "decoder", decoder,
                                      f"{test_package}/.PngDecodeProbe", timeout=PNG_PROBE_TIMEOUT_S)
        except subprocess.TimeoutExpired:
            failures.append(f"{decoder} exceeded {PNG_PROBE_TIMEOUT_S}s")
            tv.adb("shell", "am", "force-stop", test_package)
            continue
        if (f"png_probe={decoder} pixels=320x180 identical=true ms=" not in result
                or "INSTRUMENTATION_CODE: -1" not in result):
            failures.append(f"{decoder}: {result.strip()}")
        else:
            print(result.strip(), flush=True)
    if failures:
        raise AssertionError("; ".join(failures))


def large_smb_video(tv, output):
    video = "vireo-large-video.mp4"
    tv.select(video, strict=True)
    tv.key("MEDIA_PAUSE")
    tv.find(lambda node: node.get("content-desc") == "Play", "large video paused", timeout=40)
    tv.select("Info", strict=True, description=True)
    tv.find(lambda node: node.get("text") == "Video rendered", "large video rendered", timeout=30)
    report_playback_numbers(tv, "release SMB large video")
    tv.select("Info", strict=True, description=True)
    tv.key("MEDIA_FAST_FORWARD")
    tv.key("MEDIA_FAST_FORWARD")

    def position(node):
        match = re.fullmatch(r"0:(\d\d) / 0:40", node.get("text") or "")
        return int(match[1]) if match else -1

    seeked = position(tv.find(lambda node: 20 <= position(node) <= 35,
                              "seek inside media above the 5 GiB offset", timeout=30))
    tv.key("MEDIA_PLAY")
    time.sleep(3)
    tv.key("MEDIA_PAUSE")
    tv.find(lambda node: position(node) > seeked, "playback advances after large-file seek", timeout=30)
    tv.screenshot(output / "release-smb-large-video.png")
    tv.key("BACK")
    tv.text(video)
    print("PASS release SMB MP4 with video samples beyond 5 GiB, including seek", flush=True)


def local_media(tv, fixture, output):
    tv.storage_access(True)
    tv.adb("shell", "mkdir", "-p", "/sdcard/000-Vireo-media")
    tv.adb("push", fixture, "/sdcard/000-Vireo-media/vireo-playback.wav")
    for name in ("vireo-video.mp4", "vireo-video.srt", "vireo-multitrack.mkv", "vireo-image.png"):
        tv.adb("push", str(Path(fixture).parent / name), f"/sdcard/000-Vireo-media/{name}")
    tv.launch()
    tv.select("Internal")
    tv.select("000-Vireo-media")
    tv.text("vireo-video.mp4")
    tv.screenshot(output / "local-media-grid.png")
    media_playback(tv, "local release", output)
    video_playback(tv, "local release", output)
    multitrack_playback(tv, "local release", output)
    image_viewing(tv, "local release", output)


def open_smb_fixtures(tv, user, password, *, without_all_files=False):
    """Connect to the read-only share from a clean app state."""
    tv.adb("shell", "pm", "clear", PACKAGE)
    api = int(tv.adb("shell", "getprop", "ro.build.version.sdk").strip())
    if api >= 37:
        tv.adb("shell", "pm", "grant", PACKAGE, "android.permission.ACCESS_LOCAL_NETWORK")
    if without_all_files and api >= 30:
        # Android can kill the package when this AppOp changes. Prepare the
        # denied state before launch so the D-pad sequence stays in the app.
        tv.storage_access(False)
    tv.launch()
    tv.select("Local network")
    tv.select("Manual SMB connection")
    tv.text("Server host or IP")
    # The release build leaves the share blank and picks it from the server's list.
    fields = [(0, "10.0.2.2"), (1, "vireoci"), (2, user), (4, password)]
    for index, value in fields:
        if index != 1 or not without_all_files:
            tv.edit(index, value)
    tv.submit_smb()
    if without_all_files:
        tv.text("Choose a shared folder")
        tv.select("vireoci", strict=True)
    tv.text("vireo-smb-fixture.txt")
    return api


def smb(tv, fixture, variant, user, password, output):
    tv.install(fixture)
    api = open_smb_fixtures(tv, user, password, without_all_files=variant == "release")
    check_download = variant == "release" and api >= 30
    print(f"PASS {variant} authenticated SMB directory listing", flush=True)
    tv.screenshot(output / f"{variant}-smb-grid.png")
    tv.select("vireo-smb-fixture.txt")
    tv.text("Vireo SMB fixture")
    tv.key("BACK")
    tv.text("vireo-smb-fixture.txt", focused=True)
    print(f"PASS {variant} SMB text viewer streaming", flush=True)
    if check_download:
        tv.select("vireo-smb-fixture.txt", long=True, strict=True)
        tv.select("Save to Downloads", strict=True)
        saved = tv.find(lambda node: (node.get("text") or "").startswith("Saved & verified in Downloads: "),
                        "verified MediaStore download", timeout=20).get("text").split(": ", 1)[1]
        if not re.fullmatch(r"vireo-smb-fixture(?: \(\d+\))?\.txt", saved):
            raise AssertionError(f"Unexpected published filename: {saved!r}")
        actual = tv.adb("shell", "cat " + shlex.quote("/sdcard/Download/" + saved))
        if actual != "Vireo SMB fixture\n":
            raise AssertionError("Published MediaStore download differs from the source")
        print("PASS release SMB download without all-files access", flush=True)
    media_playback(tv, f"{variant} SMB", output)
    video_playback(tv, f"{variant} SMB", output)
    multitrack_playback(tv, f"{variant} SMB", output)
    image_viewing(tv, f"{variant} SMB", output, after_smb_idle=True)
    if variant == "release":
        # A process restart exercises the encrypted saved profile, not the active SMB session.
        tv.select("Folder tools", strict=True, description=True)
        tv.select("Save connection", strict=True)
        tv.text("Connection saved encrypted")
        tv.launch()
        tv.select("Local network", strict=True)
        tv.find(lambda node: (node.get("text") or "").startswith("Saved SMB shares ("),
                "saved SMB profiles after restart", timeout=15)
        tv.select("Reconnect saved share", strict=True)
        tv.text("vireo-smb-fixture.txt")
        tv.select("vireo-smb-fixture.txt", strict=True)
        tv.text("Vireo SMB fixture")
        tv.key("BACK")
        print("PASS release saved manual SMB reconnect after process restart", flush=True)


def smb_lan_discovery(tv, output):
    """The subnet scan must list a server that does not announce _smb._tcp (the host Samba has no Avahi)."""
    route = tv.adb("shell", "ip", "route", "get", "10.0.2.2")
    if " via " in route:
        # API 30+ emulators reach the host through a router; 10.0.2.2 is outside the TV's own subnet.
        print(f"SKIP SMB LAN discovery: 10.0.2.2 is routed ({route.strip()})", flush=True)
        return
    tv.adb("shell", "pm", "clear", PACKAGE)
    if int(tv.adb("shell", "getprop", "ro.build.version.sdk").strip()) >= 37:
        tv.adb("shell", "pm", "grant", PACKAGE, "android.permission.ACCESS_LOCAL_NETWORK")
    tv.launch()
    tv.select("Local network")
    tv.select("Scan local network")
    tv.find(lambda node: (node.get("text") or "").startswith("Discovered SMB servers ("),
            "discovered SMB server list", timeout=45)
    # The result list sits below the scan card; reach the host with the D-pad as a viewer would.
    for _ in range(12):
        if any(node.get("text") == "10.0.2.2"
               for focused in tv.tree().iter("node") if focused.get("focused") == "true"
               for node in focused.iter("node")):
            break
        tv.key("DPAD_DOWN")
    else:
        raise AssertionError(f"Scanned SMB host 10.0.2.2 not reachable: {tv.labels()}")
    tv.screenshot(output / "smb-lan-discovery.png")
    tv.key("DPAD_CENTER")
    tv.find(lambda node: node.get("class") == "android.widget.EditText" and node.get("text") == "10.0.2.2",
            "connection dialog prefilled with the scanned host", timeout=15)
    tv.key("BACK")
    print("PASS SMB LAN discovery without mDNS", flush=True)


def run_large_smb_case(tv, user, password, output, check):
    # Runs before debug is installed. Do not depend on the preceding case's UI.
    open_smb_fixtures(tv, user, password, without_all_files=True)
    check(tv, output)


def return_from_local_copy(tv, folder, filename):
    def has_label(root, value):
        return any(n.get("text") == value for n in root.iter("node"))

    tv.find(lambda n: n.get("text") == f"Copy: {filename}", "copy queued and action dialog closed", timeout=10)
    tv.key("BACK")
    tv.find(lambda root: has_label(root, folder) and not has_label(root, filename),
            "returned to internal root", timeout=15, whole_tree=True)
    tv.key("BACK")
    tv.find(lambda n: n.get("text") == "Local network", "returned to explorer home", timeout=15)


def smb_write_from_clipboard(tv, fixture, user, password, server_dir):
    """Copy a local fixture through the app, then verify the actual bytes on Samba."""
    tv.install(fixture)
    tv.adb("shell", "pm", "clear", PACKAGE)
    tv.storage_access(True)
    api = int(tv.adb("shell", "getprop", "ro.build.version.sdk").strip())
    if api >= 37:
        tv.adb("shell", "pm", "grant", PACKAGE, "android.permission.ACCESS_LOCAL_NETWORK")
    folder = "000-Vireo-CI-smb-write"
    name = "vireo-smb-write.txt"
    body = "Vireo writable SMB fixture"
    remote = server_dir / name
    if remote.exists():
        raise AssertionError("Writable SMB fixture must start without the destination")
    tv.adb("shell", f"mkdir -p /sdcard/{folder}; printf '%s' '{body}' > /sdcard/{folder}/{name}")
    tv.launch()
    tv.select("Internal")
    tv.select(folder)
    tv.select(name, long=True)
    tv.select("Copy", strict=True)
    return_from_local_copy(tv, folder, name)
    tv.select("Local network", strict=True)
    tv.select("Manual SMB connection")
    tv.text("Server host or IP")
    for index, value in [(0, "10.0.2.2"), (1, "vireowrite"), (2, user), (4, password)]:
        tv.edit(index, value)
    tv.submit_smb()
    tv.find(lambda node: (node.get("text") or "").startswith("Paste from clipboard"),
            "clipboard transfer available", timeout=15)
    tv.select("Paste from clipboard (1)")
    tv.find(lambda node: node.get("text") == "Uploaded and verified 1 file (SHA-256)",
            "verified SMB upload", timeout=30)
    if remote.read_bytes() != body.encode():
        raise AssertionError("Published SMB upload differs from the source")
    if tv.adb("shell", "cat", f"/sdcard/{folder}/{name}").strip() != body:
        raise AssertionError("SMB paste changed or removed the local source")
    if any((n.get("text") or "").startswith("Paste from clipboard") for n in tv.tree().iter("node")):
        raise AssertionError("Verified copy is still offered for upload")
    leftovers = list(server_dir.glob(".vireo-*.part"))
    if leftovers:
        raise AssertionError("Successful upload left a temporary file")
    print("PASS release SMB upload from clipboard with verified final bytes", flush=True)


def install_hierarchy_fixture(tv, apk):
    # Google Play verification can stall an ADB install on this disposable image.
    # Scope the override to the read-only instrumentation APK and restore it
    # before installing either application variant.
    setting = "verifier_verify_adb_installs"
    command = ("shell", "settings")
    previous = tv.setup_command(*command, "get", "global", setting).strip()
    try:
        tv.setup_command(*command, "put", "global", setting, "0")
        if tv.setup_command(*command, "get", "global", setting).strip() != "0":
            raise AssertionError("Could not isolate the hierarchy fixture verifier")
        tv.install(apk)
    finally:
        if previous == "null":
            tv.setup_command(*command, "delete", "global", setting)
        else:
            tv.setup_command(*command, "put", "global", setting, previous)
        if tv.setup_command(*command, "get", "global", setting).strip() != previous:
            raise AssertionError("Could not restore the original ADB verifier setting")
    print("Hierarchy fixture installed and ADB verifier restored", flush=True)


def initial_install(tv, hierarchy, release, isolate_verifier=False):
    try:
        if isolate_verifier:
            install_hierarchy_fixture(tv, hierarchy)
        else:
            tv.install(hierarchy)
        tv.install(release)
    except subprocess.TimeoutExpired as error:
        # The device may still be committing the session. The CI launcher
        # can retry setup on a clean guest using this dedicated exit status.
        raise SystemExit(75) from error


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", default="emulator-5554")
    parser.add_argument("--release", required=True)
    parser.add_argument("--debug", required=True)
    parser.add_argument("--hierarchy", required=True)
    parser.add_argument("--update-fixture", required=True)
    parser.add_argument("--media-fixture", required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--smb-user", required=True)
    args = parser.parse_args()
    if not re.fullmatch(r"emulator-\d+", args.serial):
        parser.error("A disposable Android TV emulator is required.")
    tv = Tv(args.serial)
    password = os.environ["VIREO_TEST_SMB_PASSWORD"]
    args.output.mkdir(parents=True, exist_ok=True)
    try:
        tv.configure_runtime()
        ci_api = os.environ.get("TV_API")
        isolate_verifier = (os.environ.get("GITHUB_ACTIONS") == "true"
                            and ci_api in {"30", "36"}
                            and tv.setup_command("shell", "getprop", "ro.build.version.sdk").strip() == ci_api)
        initial_install(tv, args.hierarchy, args.release, isolate_verifier=isolate_verifier)
    except (Exception, SystemExit):
        trace = traceback.format_exc()
        (args.output / "setup-failure.txt").write_text(trace)
        print(trace, file=sys.stderr, flush=True)
        for name, command in [
            ("adb-devices", ["adb", "devices", "-l"]),
            ("boot-state", ["adb", "-s", args.serial, "shell", "getprop", "sys.boot_completed"]),
            ("package-manager", ["adb", "-s", args.serial, "shell", "pm", "path", "android"]),
            ("setup-logcat", ["adb", "-s", args.serial, "logcat", "-b", "all", "-d"]),
            ("disk-space", ["adb", "-s", args.serial, "shell", "df", "-h", "/data"]),
            ("installer-state", ["adb", "-s", args.serial, "shell", "dumpsys", "package", "installs"]),
        ]:
            try:
                result = subprocess.run(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                        text=True, timeout=10, check=False)
                (args.output / f"{name}.txt").write_text(result.stdout)
            except (OSError, subprocess.SubprocessError) as error:
                (args.output / f"{name}.txt").write_text(str(error))
        raise
    failures = []
    checks = [
        ("picker", lambda: picker_cancellation(tv)),
        ("support", lambda: support_navigation(tv, args.output)),
        ("usb", lambda: usb_navigation(tv, args.output)),
        ("storage", lambda: storage_and_timing(tv, args.output)),
        ("search", lambda: search_pagination(tv, args.output)),
        ("cleanup review", lambda: cleanup_review(tv, args.output)),
        ("storage mutations", lambda: storage_mutations(tv, args.output)),
        ("local media", lambda: local_media(tv, args.media_fixture, args.output)),
        ("release SMB", lambda: smb(tv, args.release, "release", args.smb_user, password, args.output)),
        ("SMB LAN discovery", lambda: smb_lan_discovery(tv, args.output)),
    ]
    if int(tv.adb("shell", "getprop", "ro.build.version.sdk").strip()) == 36:
        checks.append(("release local large image", lambda: large_local_image(tv, args.media_fixture, args.output)))
        checks.extend(
            (label, lambda check=check: run_large_smb_case(tv, args.smb_user, password, args.output, check))
            for label, check in (("release SMB large image", large_smb_image), ("release SMB large video", large_smb_video))
        )
    checks.append(("debug SMB", lambda: smb(tv, args.debug, "debug", args.smb_user, password, args.output)))
    if server_dir := os.environ.get("VIREO_SMB_WRITE_DIR"):
        checks.append(("release SMB write", lambda: smb_write_from_clipboard(
            tv, args.release, args.smb_user, password, Path(server_dir))))
    if int(tv.adb("shell", "getprop", "ro.build.version.sdk").strip()) == 36:
        checks.append(("native PNG decoders", lambda: probe_native_png_decoders(tv, args.media_fixture)))
    checks.append(("settings options", lambda: settings_options(tv, args.release, args.output)))
    checks.append(("update check", lambda: update_check(tv, args.release, args.output)))
    # Last: it replaces the application with an older build.
    checks.append(("update install", lambda: update_install(tv, args.update_fixture, args.output)))
    for label, check in checks:
        try:
            check()
            tv.screenshot(args.output / f"{label.replace(' ', '-')}-success.png")
        except Exception:
            failures.append(label)
            trace = traceback.format_exc()
            (args.output / f"{label.replace(' ', '-')}-failure.txt").write_text(trace)
            print(f"FAIL {label}\n{trace}", file=sys.stderr, flush=True)
            try:
                (args.output / f"{label.replace(' ', '-')}-window.xml").write_text(ET.tostring(tv.tree(), encoding="unicode"))
            except (OSError, subprocess.SubprocessError, ET.ParseError, AssertionError) as evidence_error:
                print(f"Hierarchy capture failed for {label}: {evidence_error}", file=sys.stderr, flush=True)
            try:
                (args.output / f"{label.replace(' ', '-')}-logcat.txt").write_text(tv.adb("logcat", "-d", "-t", "1500"))
                (args.output / f"{label.replace(' ', '-')}-window-state.txt").write_text(tv.adb("shell", "dumpsys", "window"))
            except (OSError, subprocess.SubprocessError) as evidence_error:
                print(f"Diagnostic capture failed for {label}: {evidence_error}", file=sys.stderr, flush=True)
    if failures:
        raise SystemExit(f"Failed checks: {', '.join(failures)}")
