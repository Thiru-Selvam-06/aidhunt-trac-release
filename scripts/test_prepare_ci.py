import importlib.util
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("prepare_ci", Path(__file__).with_name("prepare_ci.py"))
ci = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ci)
ROOT = Path(__file__).resolve().parents[1]


class PrepareCiTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.source = self.root / "app/src/deviceTest/google-services.json"
        self.source.parent.mkdir(parents=True)
        self.source.write_bytes((ROOT / "app/src/deviceTest/google-services.json").read_bytes())
        self.target = self.root / "app/google-services.json"
        self.env = patch.dict(os.environ, {"CI": "true"})
        self.env.start()
        self.addCleanup(self.env.stop)

    def test_repository_fixture_generates_only_demo_debug_client_idempotently(self):
        before = self.source.read_bytes()
        ci.prepare(self.root)
        ci.prepare(self.root)
        result = json.loads(self.target.read_text())
        self.assertEqual(ci.DEMO_PROJECT, result["project_info"]["project_id"])
        self.assertEqual(ci.BASE_PACKAGE, result["client"][0]["client_info"]["android_client_info"]["package_name"])
        self.assertEqual(before, self.source.read_bytes())

    def test_refuses_non_ci(self):
        with patch.dict(os.environ, {"CI": "false"}), self.assertRaises(ValueError):
            ci.prepare(self.root)
        self.assertFalse(self.target.exists())

    def test_refuses_wrong_project_package_and_ambiguous_clients(self):
        original = json.loads(self.source.read_text())
        for mutation in ("project", "package", "clients"):
            with self.subTest(mutation=mutation):
                data = json.loads(json.dumps(original))
                if mutation == "project": data["project_info"]["project_id"] = "trac-aidhunt"
                if mutation == "package": data["client"][0]["client_info"]["android_client_info"]["package_name"] = ci.BASE_PACKAGE
                if mutation == "clients": data["client"].append(data["client"][0])
                self.source.write_text(json.dumps(data))
                with self.assertRaises(ValueError): ci.prepare(self.root)
                self.assertFalse(self.target.exists())

    def test_preserves_existing_other_configuration(self):
        before = '{"project_info":{"project_id":"existing-project"}}'
        self.target.write_text(before)
        with self.assertRaises(ValueError): ci.prepare(self.root)
        self.assertEqual(before, self.target.read_text())

    def test_missing_fixture_fails_closed(self):
        self.source.unlink()
        with self.assertRaises(FileNotFoundError): ci.prepare(self.root)
        self.assertFalse(self.target.exists())
