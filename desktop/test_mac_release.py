"""Check release rejection paths without signing anything or calling Apple."""
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import tempfile
import unittest
import zipfile
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("release_mac", Path(__file__).with_name("release-mac.py"))
release = importlib.util.module_from_spec(spec)
spec.loader.exec_module(release)
build_spec = importlib.util.spec_from_file_location("build_mac", Path(__file__).with_name("build-mac.py"))
builder = importlib.util.module_from_spec(build_spec)
build_spec.loader.exec_module(builder)


class ReleaseGateTest(unittest.TestCase):
    def test_reused_payload_requires_matching_backend_and_ui(self):
        with tempfile.TemporaryDirectory(prefix="getjobs-mac-payload-test-") as temporary:
            payload = Path(temporary)
            ui = payload / "ui"
            ui.mkdir()
            (ui / "index.html").write_bytes(b"current UI")
            with self.assertRaisesRegex(ValueError, "missing"):
                builder.payload_paths(payload)
            with zipfile.ZipFile(payload / "getjobs.jar", "w") as archive:
                archive.writestr("BOOT-INF/classes/dist/index.html", b"current UI")
            self.assertEqual(builder.payload_paths(payload), (payload / "getjobs.jar", ui))
            (ui / "index.html").write_bytes(b"different UI")
            with self.assertRaisesRegex(ValueError, "do not match"):
                builder.payload_paths(payload)

    def test_windows_cannot_generate_native_release_or_test_package(self):
        for arguments in (["release-mac.py"], ["release-mac.py", "--test"]):
            with patch.object(release.sys, "platform", "win32"), patch.object(release.sys, "argv", arguments):
                with self.assertRaisesRegex(RuntimeError, "Requires an Apple Silicon"):
                    release.main()

    def test_rejected_notarization_never_generates_distribution(self):
        with tempfile.TemporaryDirectory(prefix="getjobs-release-gate-test-") as temporary:
            root = Path(temporary)
            desktop = root / "desktop"
            desktop.mkdir()
            candidate = desktop / "candidate.zip"
            candidate.write_bytes(b"test-only fixture")
            (desktop / "build-info.json").write_text(json.dumps({"sha256": hashlib.sha256(candidate.read_bytes()).hexdigest()}))
            steps = []

            def fake_tool(step, arguments, env=None):
                steps.append(step)
                if step == "Extract candidate":
                    (Path(arguments[-1]) / "GetJobs.app").mkdir()
                return '{"status":"Invalid"}' if step == "Submit to Apple notarization" else ""

            with patch.object(release, "ROOT", root), patch.object(release, "DESKTOP", desktop), \
                 patch.object(release.sys, "platform", "darwin"), patch.object(release.platform, "machine", return_value="arm64"), \
                 patch.object(release.sys, "argv", ["release-mac.py", str(candidate)]), \
                 patch.object(release.shutil, "which", return_value="node"), patch.object(release, "run", side_effect=fake_tool), \
                 patch.dict(os.environ, {"MAC_SIGN_IDENTITY": "Developer ID Application: Example (TEAM)", "MAC_NOTARY_PROFILE": "test"}, clear=True):
                with self.assertRaisesRegex(RuntimeError, "Apple did not accept"):
                    release.main()
            self.assertNotIn("Create final ZIP", steps)
            self.assertFalse((desktop / "release/mac-arm64-distribution").exists())


if __name__ == "__main__":
    unittest.main()
