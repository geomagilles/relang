from pathlib import Path
from subprocess import CompletedProcess
import unittest
from unittest.mock import patch

from tempfile import TemporaryDirectory

from check import cases, matches_diagnostic, run, valid


class DiagnosticTest(unittest.TestCase):
    source = Path("program.re")

    def test_file_discovery_excludes_event_fixtures_and_their_java_adapter(self):
        with TemporaryDirectory() as work:
            root = Path(work)
            (root / "events" / "queued").mkdir(parents=True)
            (root / "src" / "com").mkdir(parents=True)
            self.assertEqual(list(cases(root)), [])
            (root / "other" / "missing").mkdir(parents=True)
            with self.assertRaises(ValueError):
                list(cases(root))

    def test_code_and_location_must_belong_to_one_error(self):
        stderr = """error[RL2001]: Wrong type
 --> program.re:1:1

error[RL2021]: Literal out of range
 --> program.re:1:12"""
        self.assertFalse(matches_diagnostic(stderr, self.source, {"diagnostic": "RL2021", "at": "1:1"}))
        self.assertTrue(matches_diagnostic(stderr, self.source, {"diagnostic": "RL2021", "at": "1:12"}))

    def test_width_checks_the_same_frame(self):
        stderr = """error[RL2021]: Literal out of range
 --> program.re:1:2
  |
1 |  153722867280913m
  |  ^^^^^^^^^^^^^^^^"""
        expected = {"diagnostic": "RL2021", "at": "1:2", "width": 16}
        self.assertTrue(matches_diagnostic(stderr, self.source, expected))
        self.assertFalse(matches_diagnostic(stderr[:-1], self.source, expected))
        self.assertFalse(matches_diagnostic(stderr + "^", self.source, expected))

    def test_width_requires_a_positive_integer_and_a_location(self):
        for width in (0, -1, True, 1.5, "1", None):
            self.assertFalse(valid({"diagnostic": "RL2021", "at": "1:1", "width": width}))
        self.assertFalse(valid({"diagnostic": "RL3003", "width": 1}))

    def test_related_sites_and_help_stay_in_order_on_one_diagnostic(self):
        expected = {"diagnostic": "RL2001", "at": "3:1", "message": "Mismatch",
                    "notes": [{"message": "First", "at": "1:2"}, {"message": "Second", "at": "2:4"}],
                    "help": "Check the declaration."}
        header = "error[RL2001]: Mismatch\n --> program.re:3:1\n"
        first = "note: First at 1:2\n"
        second = "note: Second at 2:4\n"
        help_line = "help: Check the declaration."
        self.assertTrue(valid(expected))
        self.assertTrue(matches_diagnostic(header + first + second + help_line, self.source, expected))
        for stderr in (header + second + first + help_line,
                       header + first + second.replace("2:4", "2:5") + help_line,
                       header + first + second + header + help_line,
                       header + first + second,
                       header.replace("Mismatch", "Different") + first + second + help_line):
            self.assertFalse(matches_diagnostic(stderr, self.source, expected), stderr)

    @patch("check.subprocess.run")
    def test_warning_and_result_must_both_match(self, launch):
        expected = {"result": "42", "suspensions": 0, "warnings": [
            {"diagnostic": "RL4001", "at": "1:1", "width": 2, "message": "Synthetic warning"}
        ]}
        warning = "warning[RL4001]: Synthetic warning\n --> program.re:1:1\n  |\n1 | 42\n  | ^^\n"
        self.assertTrue(valid(expected))
        launch.return_value = CompletedProcess([], 0, "Result: 42\n", warning)
        run("relang", self.source, expected, None)
        for status, output, report in [(0, "42", ""), (0, "42", warning * 2),
                                       (0, "42", warning.replace("warning[", "error[")),
                                       (0, "42", warning.replace("1:1", "1:2")),
                                       (1, "42", warning), (0, "41", warning)]:
            launch.return_value = CompletedProcess([], status, f"Result: {output}\n", report)
            with self.assertRaises(ValueError):
                run("relang", self.source, expected, None)

    @patch("check.subprocess.run")
    def test_explicit_silence_rejects_relang_warnings(self, launch):
        expected = {"result": "42", "suspensions": 0, "warnings": []}
        launch.return_value = CompletedProcess([], 0, "Result: 42\n", "WARNING: JVM restricted access\n")
        run("relang", self.source, expected, None)
        launch.return_value.stderr += "warning[RL4001]: Unexpected\n --> program.re:1:1\n"
        with self.assertRaises(ValueError):
            run("relang", self.source, expected, None)

    def test_malformed_warning_and_note_expectations_fail_validation(self):
        for warnings in (None, {}, [None], [{"diagnostic": "RL4001"}],
                         [{"diagnostic": "RL4001", "at": "1:1", "typo": 1}]):
            self.assertFalse(valid({"result": "42", "suspensions": 0, "warnings": warnings}))
        for notes in (None, {}, ["First"], [{"message": "First", "at": "0:2"}]):
            self.assertFalse(valid({"diagnostic": "RL2001", "at": "1:1", "notes": notes}))


class ModuleTest(unittest.TestCase):
    def test_module_notes_use_their_own_file_or_the_entry(self):
        note = {"message": "Parameter declared here", "at": "1:10", "file": "shop/items.relang"}
        expected = {"diagnostic": "RL2001", "at": "2:24", "notes": [note]}
        self.assertTrue(valid(expected, module=True))
        self.assertFalse(valid(expected))
        for filename in ("", "items.re", "../shop/items.relang", None):
            note["file"] = filename
            self.assertFalse(valid(expected, module=True))
        note["file"] = "shop/items.relang"
        source = Path("orders.relang")
        stderr = ("error[RL2001]: Wrong type\n --> orders.relang:2:24\n"
                  "note: Parameter declared here at shop/items.relang:1:10")
        self.assertTrue(matches_diagnostic(stderr, source, expected))
        self.assertFalse(matches_diagnostic(stderr.replace("shop/", ""), source, expected))
        del note["file"]
        self.assertFalse(matches_diagnostic(stderr, source, expected))
        self.assertTrue(matches_diagnostic(stderr.replace("shop/items", "orders"), source, expected))

    def test_dependency_diagnostic_must_match_the_relative_file(self):
        expected = {"file": "shop/items.relang", "diagnostic": "RL2001", "at": "1:19"}
        self.assertTrue(valid(expected, module=True))
        self.assertFalse(valid(expected))
        for filename in ("", "items.re", "x/items.relang/..", "../items.relang", None):
            self.assertFalse(valid(dict(expected, file=filename), module=True))
        stderr = "error[RL2001]: Wrong type\n --> shop/items.relang:1:19"
        source = Path("orders.relang")
        self.assertTrue(matches_diagnostic(stderr, source, expected))
        self.assertFalse(matches_diagnostic(stderr.replace("shop/", ""), source, expected))
        self.assertFalse(matches_diagnostic(stderr.replace("shop/items", "orders"), source, expected))

    def test_multi_file_case_requires_an_unambiguous_root_module(self):
        with TemporaryDirectory() as work:
            folder = Path(work, "modules", "linked")
            (folder / "shop").mkdir(parents=True)
            source = folder / "orders.relang"
            source.touch()
            (folder / "catalog.relang").touch()
            (folder / "shop" / "items.relang").touch()
            spec = folder / "expected.json"
            spec.write_text('{"result":"3","suspensions":0}')
            with self.assertRaises(ValueError):
                list(cases(Path(work)))
            for entry in ("", "missing.main", "../orders.main", "orders"):
                spec.write_text('{"entry":"' + entry + '","result":"3","suspensions":0}')
                with self.assertRaises(ValueError):
                    list(cases(Path(work)))
            spec.write_text('{"entry":"orders.main","result":"3","suspensions":0}')
            self.assertEqual(source, next(cases(Path(work)))[0])
            (folder / "program.re").touch()
            with self.assertRaises(ValueError):
                list(cases(Path(work)))

    def test_module_discovery_and_exclusive_sources(self):
        with TemporaryDirectory() as work:
            folder = Path(work, "modules", "named")
            folder.mkdir(parents=True)
            source = folder / "orders.relang"
            source.touch()
            (folder / "expected.json").write_text('{"entry":"orders.total","args":[42.0],"result":"3","suspensions":0}')
            [(found, spec)] = cases(Path(work))
            self.assertEqual(source, found)
            self.assertIsInstance(spec["args"][0], float)
            self.assertFalse(valid(spec))
            self.assertFalse(valid(dict(spec, args="[]"), module=True))
            (folder / "program.re").touch()
            with self.assertRaises(ValueError):
                list(cases(Path(work)))

    @patch("check.subprocess.run")
    def test_rejected_launch_must_not_publish_state(self, launch):
        launch.return_value = CompletedProcess([], 1, "", "Error: Argument 1 requires Int\n")
        expected = {"args": [42.0], "launchError": "Argument 1 requires Int"}
        with TemporaryDirectory() as work:
            state = Path(work, "state.pb")
            run("relang", Path("orders.relang"), expected, state)
            self.assertIn("[42.0]", launch.call_args.args[0])
            state.touch()
            with self.assertRaises(ValueError):
                run("relang", Path("orders.relang"), expected, state)
