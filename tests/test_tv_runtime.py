from pathlib import Path
import base64
import subprocess
import unittest
from xml.etree import ElementTree as ET
from unittest.mock import Mock, call, create_autospec, patch
from tv_runtime import Tv, cleanup_review, initial_install, return_from_local_copy, smb


class SetupTests(unittest.TestCase):
    def test_only_api24_configupdater_is_dismissed_once(self):
        def hierarchy(title):
            xml = f'<root><node text="{title}"/><node text="Close app"/><node text="Send feedback"/></root>'
            return "INSTRUMENTATION_RESULT: hierarchy=" + base64.b64encode(xml.encode()).decode() + "\nINSTRUMENTATION_CODE: -1"

        tv = Tv("emulator-5554")
        updater = hierarchy("ConfigUpdater has stopped")
        crash = hierarchy("VireoExplorerTV has stopped")
        with patch.object(tv, "adb", side_effect=[updater, "24", updater, crash, updater, "30"]), \
                patch.object(tv, "key") as key, patch("tv_runtime.time.sleep"):
            self.assertEqual(tv.tree()[0].get("text"), "ConfigUpdater has stopped")
            self.assertEqual(tv.tree()[0].get("text"), "VireoExplorerTV has stopped")
            self.assertEqual(tv.tree()[0].get("text"), "ConfigUpdater has stopped")
            key.assert_called_once_with("BACK")

    def test_launcher_promotion_is_dismissed_once(self):
        def hierarchy(*labels):
            xml = "<root>" + "".join(f'<node text="{label}"/>' for label in labels) + "</root>"
            return "INSTRUMENTATION_RESULT: hierarchy=" + base64.b64encode(xml.encode()).decode() + "\nINSTRUMENTATION_CODE: -1"

        tv = Tv("emulator-5554")
        promotion = hierarchy("Buy and rent movies on your TV", "Go to Shop", "Dismiss")
        with patch.object(tv, "adb", side_effect=[promotion, hierarchy("Internal"), promotion, promotion]), \
                patch.object(tv, "key") as key, patch("tv_runtime.time.sleep"):
            self.assertEqual(tv.tree()[0].get("text"), "Internal")
            key.assert_called_once_with("BACK")
            self.assertEqual(len(tv.tree()), 3)
            self.assertEqual(key.call_count, 2)

    def test_readiness_requires_package_manager_and_two_good_probes(self):
        tv = Tv("emulator-5554")
        responses = ["device", "1", "", "device", "1", "package:/system/framework/framework-res.apk",
                     "device", "1", "package:/system/framework/framework-res.apk"]
        with patch.object(tv, "setup_command", side_effect=responses) as command, patch("tv_runtime.time.sleep"):
            tv.wait_ready()
        self.assertEqual(command.call_count, 9)

    def test_install_success(self):
        tv = Tv("emulator-5554")
        with patch.object(tv, "wait_ready"), patch.object(tv, "setup_command", return_value="Success\n") as command:
            tv.install("fixture.apk")
        command.assert_called_once_with("install", "--no-streaming", "-r", "fixture.apk", timeout=90)

    def test_install_timeout_propagates_without_replay(self):
        tv = Tv("emulator-5554")
        with patch.object(tv, "wait_ready"), patch.object(
                tv, "setup_command", side_effect=subprocess.TimeoutExpired("adb", 90)) as command:
            with self.assertRaises(subprocess.TimeoutExpired):
                tv.install("fixture.apk")
        command.assert_called_once()

    def test_deterministic_install_error_not_retried(self):
        tv = Tv("emulator-5554")
        error = subprocess.CalledProcessError(1, "adb", output="Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]")
        with patch.object(tv, "wait_ready"), patch.object(tv, "setup_command", side_effect=error) as command:
            with self.assertRaises(subprocess.CalledProcessError):
                tv.install("fixture.apk")
        command.assert_called_once()

    def test_runtime_configuration_after_readiness(self):
        tv = Tv("emulator-5554")
        with patch.object(tv, "wait_ready") as ready, patch.object(
                tv, "setup_command", side_effect=["", "0.0", "", "0.0", "", "0.0"]) as command:
            tv.configure_runtime()
        ready.assert_called_once()
        self.assertEqual(command.call_count, 6)

    def test_runtime_configuration_rejects_unapplied_setting(self):
        tv = Tv("emulator-5554")
        with patch.object(tv, "wait_ready"), patch.object(
                tv, "setup_command", side_effect=["", "1.0"]):
            with self.assertRaises(AssertionError):
                tv.configure_runtime()

    def test_initial_install_timeout_is_reported_for_clean_boot_retry(self):
        tv = Tv("emulator-5554")
        with patch.object(tv, "install", side_effect=subprocess.TimeoutExpired("adb", 90)):
            with self.assertRaises(SystemExit) as result:
                initial_install(tv, "hierarchy.apk", "release.apk")
        self.assertEqual(result.exception.code, 75)

    def test_initial_install_deterministic_failure_propagates(self):
        tv = Tv("emulator-5554")
        error = subprocess.CalledProcessError(1, "adb", output="INSTALL_FAILED_UPDATE_INCOMPATIBLE")
        with patch.object(tv, "install", side_effect=error):
            with self.assertRaises(subprocess.CalledProcessError):
                initial_install(tv, "hierarchy.apk", "release.apk")

    def test_hierarchy_install_restores_verifier_before_release(self):
        tv = Tv("emulator-5554")
        events = []

        def command(*args):
            events.append(args)
            return next(readbacks) if args[2] == "get" else ""

        readbacks = iter(("1", "0", "1"))
        with patch.object(tv, "setup_command", side_effect=command), patch.object(
                tv, "install", side_effect=lambda apk: events.append(apk)):
            initial_install(tv, "hierarchy.apk", "release.apk", isolate_verifier=True)
        self.assertEqual(events, [
            ("shell", "settings", "get", "global", "verifier_verify_adb_installs"),
            ("shell", "settings", "put", "global", "verifier_verify_adb_installs", "0"),
            ("shell", "settings", "get", "global", "verifier_verify_adb_installs"),
            "hierarchy.apk",
            ("shell", "settings", "put", "global", "verifier_verify_adb_installs", "1"),
            ("shell", "settings", "get", "global", "verifier_verify_adb_installs"),
            "release.apk",
        ])

    def test_hierarchy_timeout_restores_unset_verifier(self):
        tv = Tv("emulator-5554")
        with patch.object(tv, "setup_command", side_effect=["null", "", "0", "", "null"]) as command, patch.object(
                tv, "install", side_effect=subprocess.TimeoutExpired("adb", 90)) as install:
            with self.assertRaises(SystemExit) as result:
                initial_install(tv, "hierarchy.apk", "release.apk", isolate_verifier=True)
        self.assertEqual(result.exception.code, 75)
        install.assert_called_once_with("hierarchy.apk")
        command.assert_any_call("shell", "settings", "delete", "global", "verifier_verify_adb_installs")

    def test_cleanup_review_reopens_confirmation_with_remote_after_rescan(self):
        tv = create_autospec(Tv, instance=True)
        tv.tree.return_value = ET.fromstring(
            '<hierarchy><node focused="true"><node text="000-vireo-review.tmp"/></node></hierarchy>'
        )
        tv.adb.side_effect = ["", "", "1577836800", "000-vireo-keep.txt", "disposable", "keep",
                              "disposable", "", "keep-new!!", "keep-new!!",
                              "000-vireo-keep.txt", "keep"]
        tv.labels.side_effect = [["Clear temporary app files?", "DENY", "ALLOW"], ["Clean all", "Freed 3 B"]]

        def find(predicate, label, **kwargs):
            if label != "cleanup result":
                return
            earlier = ET.Element("node", text="Deleted size: 0 B (0 deleted, 1 failed)")
            completed = ET.Element("node", text="Deleted size: 10 B (1 deleted, 1 failed)")
            self.assertFalse(predicate(earlier), "The initial rejection is not the second outcome")
            self.assertTrue(predicate(completed), "The fresh deletion summary must be accepted")
            return completed

        tv.find.side_effect = find
        cleanup_review(tv, Path("evidence"))

        tv.text.assert_any_call("Applications", focused=True)
        tv.select.assert_any_call("Cleanup", strict=True)
        tv.text.assert_any_call("Duplicate photos, videos and music", focused=True)
        self.assertEqual(tv.text.call_args_list.count(call("Cleanup", focused=True)), 2)
        self.assertEqual(tv.text.call_args_list.count(call("Scan storage & clean files", focused=True)), 1)
        self.assertEqual(tv.text.call_args_list.count(call("Clean all", focused=True)), 2)
        self.assertEqual(tv.text.call_args_list.count(call("Clean", focused=True)), 1)
        tv.select.assert_any_call("Scan storage & clean files")
        self.assertIn(call("shell", "touch -t 202001010000 /sdcard/000-vireo-aged.tmp 2>/dev/null; true"),
                      tv.adb.call_args_list)
        tv.select.assert_any_call("DENY")
        self.assertEqual(tv.text.call_args_list.count(call("Cancel", focused=True)), 4)
        self.assertEqual(tv.text.call_args_list.count(call("Delete", focused=True)), 2)
        self.assertEqual(tv.key.call_args_list.count(call("DPAD_RIGHT")), 3)
        self.assertEqual(tv.select.call_args_list.count(call("Cleanup (1)", strict=True)), 2)
        self.assertEqual(tv.adb.call_args_list[-2:], [
            call("shell", "ls", "-1a", "/sdcard"),
            call("shell", "cat", "/sdcard/000-vireo-keep.txt"),
        ])

    def test_smb_clipboard_waits_for_each_screen_after_back(self):
        def screen(*labels):
            root = ET.Element("hierarchy")
            for label in labels:
                ET.SubElement(root, "node", text=label)
            return root

        tv = Tv("emulator-5554")
        screens = iter((
            screen("Copy"),
            screen("write-fixtures", "clip.txt", "Copy: clip.txt"),
            screen("write-fixtures", "clip.txt", "Copy: clip.txt"),
            screen("Internal", "write-fixtures", "Copy: clip.txt"),
            screen("Internal", "write-fixtures", "Copy: clip.txt"),
            screen("Local network"),
        ))
        with patch.object(tv, "tree", side_effect=screens) as tree, patch.object(tv, "key") as key, \
                patch("tv_runtime.time.sleep"):
            return_from_local_copy(tv, "write-fixtures", "clip.txt")
        self.assertEqual(tree.call_count, 6)
        self.assertEqual([call.args for call in key.call_args_list], [("BACK",), ("BACK",)])

    def test_smb_download_revokes_all_files_before_android_launch(self):
        tv = Mock(spec=Tv)
        tv.adb.side_effect = ["Success", "36", "Vireo SMB fixture\n"]
        tv.find.return_value = {"text": "Saved & verified in Downloads: vireo-smb-fixture.txt"}

        def set_access(allowed):
            self.assertFalse(allowed)
            self.assertFalse(tv.launch.called, "Changing all-files access while running kills the app")

        tv.storage_access.side_effect = set_access
        with patch.multiple("tv_runtime", media_playback=Mock(), video_playback=Mock(),
                            multitrack_playback=Mock(), image_viewing=Mock()):
            smb(tv, "release.apk", "release", "test-user", "test-password", Path("."))
        tv.storage_access.assert_called_once_with(False)
        tv.select.assert_any_call("vireo-smb-fixture.txt", long=True, strict=True)
        tv.select.assert_any_call("Save to Downloads", strict=True)
