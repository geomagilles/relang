from pathlib import Path
from subprocess import CompletedProcess
import unittest
from unittest.mock import patch

from check import matches_diagnostic, run, valid


class DiagnosticTest(unittest.TestCase):
    source = Path("program.re")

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
