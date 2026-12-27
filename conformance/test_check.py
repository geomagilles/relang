from pathlib import Path
import unittest

from check import matches_diagnostic, valid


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
