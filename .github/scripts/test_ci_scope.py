"""Guard the manual and release-only GitHub Actions policy."""

import unittest
from pathlib import Path

import yaml


class WorkflowTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        path = Path(__file__).resolve().parents[1] / "workflows/ci.yml"
        # Preserve Actions keys such as "on" instead of applying YAML 1.1 booleans.
        cls.workflow = yaml.load(path.read_text(), Loader=yaml.BaseLoader)
        cls.job = cls.workflow["jobs"]["verify"]

    def test_only_manual_and_tag_runs(self):
        events = self.workflow["on"]
        self.assertEqual(set(events), {"push", "workflow_dispatch"})
        self.assertEqual(events["push"], {"tags": ["**"]})

    def test_manual_native_is_opt_in(self):
        native = self.workflow["on"]["workflow_dispatch"]["inputs"]["native"]
        self.assertEqual(native["type"], "boolean")
        self.assertEqual(native["default"], "false")

    def test_tags_and_native_select_release(self):
        self.assertEqual(self.job["env"]["TASK"],
                         "${{ (github.event_name == 'push' || inputs.native) && 'verifyRelease' || 'verifyAll' }}")
        steps = self.job["steps"]
        graal = next(step for step in steps if "GRAALVM_HOME" in step.get("run", ""))
        self.assertEqual(graal["if"], "env.TASK == 'verifyRelease'")
        checks = next(step for step in steps if step.get("id") == "checks")
        self.assertNotIn("if", checks)
        self.assertIn('./gradlew --continue "${toolchain[@]}" "$TASK"', checks["run"])
