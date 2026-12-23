import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import panel
import research


class SavedReferenceTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        root = patch.object(panel, "ROOT", Path(directory.name))
        root.start()
        self.addCleanup(root.stop)
        key = patch.object(research, "handoff_key", return_value=b"x" * 32)
        key.start()
        self.addCleanup(key.stop)

    def envelope(self, company):
        return research.sign_handoff({
            "schemaVersion": 1, "kind": "reference", "refType": "daily",
            "role": "产品经理", "project": "模拟练习",
            "items": [], "companyContext": {"companies": [company]},
        })

    def test_multiple_references_save_independently_and_retries_are_idempotent(self):
        self.assertEqual(panel.list_saved_references(), [])
        first = {"envelope": self.envelope("A"), "jd": "JD A"}
        first_saved = panel.save_reference(first)
        second_saved = panel.save_reference({"envelope": self.envelope("B"), "jd": "JD B"})
        self.assertEqual(panel.save_reference(first), first_saved)
        self.assertNotEqual(first_saved["id"], second_saved["id"])
        self.assertEqual(panel.list_saved_references(), [second_saved, first_saved])

    def test_changed_payload_is_rejected_before_storage(self):
        forged = {**self.envelope("A"), "payload": self.envelope("B")["payload"]}
        with self.assertRaises(ValueError):
            panel.save_reference({"envelope": forged, "jd": ""})
        self.assertEqual(panel.list_saved_references(), [])


if __name__ == "__main__":
    unittest.main()
