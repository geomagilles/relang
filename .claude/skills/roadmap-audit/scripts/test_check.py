"""Exercise the audit on disposable records without repository or network access."""

import tempfile
import unittest
from pathlib import Path

from check import check


class StructureTest(unittest.TestCase):
    def setUp(self):
        fixture = tempfile.TemporaryDirectory()
        self.addCleanup(fixture.cleanup)
        self.root = Path(fixture.name)
        self.tracker = self.root / "ROADMAP.md"
        self.tracker.write_text("| ID | Increment | Requires | Status | Plan | Evidence |\n")
        self.add("000", "None", "Done")
        self.add("002", "000", "Blocked")
        self.add("001", "000", "Not started")

    def add(self, key, requires, state):
        folder = self.root / "versions" / f"{key}-test"
        folder.mkdir(parents=True, exist_ok=True)
        scope = f"**Requires** {requires}\n**v0.1 specification** `{'a' * 40}`"
        (folder / "README.md").write_text(scope)
        (folder / "plan.md").write_text("Check the fixture")
        evidence = "2026-01-01 passed" if state == "Done" else "Not run."
        (folder / "verification.md").write_text(evidence)
        with self.tracker.open("a") as out:
            out.write(f"| {key} | [Scope](versions/{key}-test/README.md) | {requires} | {state} "
                      f"| [Plan](versions/{key}-test/plan.md) | [Results](versions/{key}-test/verification.md) |\n")
        return folder

    def test_reordered_ids_and_read_only(self):
        def contents():
            return {p: p.read_bytes() for p in self.root.rglob("*") if p.is_file()}
        before = contents()
        self.assertEqual(check(self.root), [])
        self.assertEqual(contents(), before)

    def test_cycle_and_missing_dependency(self):
        self.add("003", "004", "Not started")
        self.add("004", "003, 009", "Not started")
        self.assertEqual(len([s for s in check(self.root) if "later dependency" in s]), 2)

    def test_duplicates(self):
        self.add("001", "000", "Not started")
        self.assertIn("001 duplicate roadmap ID", check(self.root))

    def test_baseline_template(self):
        scope = self.root / "versions/000-test/README.md"
        scope.write_text(f"| Dependencies | None |\n| Specification revision | `{'b' * 40}` |")
        self.assertEqual(check(self.root), [])

    def test_mismatched_target(self):
        rows = self.tracker.read_text().splitlines()
        rows[0] = rows[0].replace("| Requires", "| Source | Requires")
        for i in range(1, len(rows)):
            revision = ("b" if i == 2 else "a") * 40
            rows[i] = rows[i].replace("README.md) |", f"README.md) | [Target](blob/{revision}/) |")
        self.tracker.write_text("\n".join(rows))
        self.assertEqual(check(self.root), ["002 source link disagrees with scope pin"])

    def test_unverified_completion(self):
        folder = self.add("003", "002", "Done")
        (folder / "verification.md").write_text("# Evidence\n\nNot run.")
        errors = check(self.root)
        self.assertIn("003 unfinished dependency 002", errors)
        self.assertIn("003 placeholder evidence for Done", errors)

    def test_conflicting_scope_and_missing_file(self):
        folder = self.add("003", "001", "Not started")
        (folder / "README.md").write_text("**Requires** 002\n")
        (folder / "plan.md").rename(folder / "misplaced.md")
        errors = check(self.root)
        self.assertIn("003 scope disagrees with prerequisites", errors)
        self.assertIn("003 missing full pin", errors)
        self.assertIn("003 missing plan.md", errors)

    def test_latest_dated_section(self):
        record = self.add("003", "000", "Done") / "verification.md"
        for text in ("2026-01-01. Not run.", "# 2026-01-01\n\nNot run.\n\nSee [plan](plan.md).",
                     "## 2026-01-01 — Passed\n\nOK\n\n## 2026-01-02 — Release run\n\nNot run.",
                     "## 2026-01-02 — Not run\n\nSee [plan](plan.md)."):
            record.write_text(text)
            self.assertIn("003 placeholder evidence for Done", check(self.root))
        record.write_text("Not run.\n\n## 2026-02-02 — Passed\n\nAll required checks passed.")
        self.assertEqual(check(self.root), [])

    def test_completed_run_can_document_exclusions(self):
        record = self.root / "versions/000-test/verification.md"
        record.write_text("## 2026-12-28 — Release run\n\n"
                          "All suites passed. The benchmark was not run (outside this scope).")
        self.assertEqual(check(self.root), [])

    def test_compliance_includes_every_citing_scope(self):
        source = f"https://github.com/geomagilles/relang/blob/{'a' * 40}/specs/v0.1/"
        recovery = f"[Recovery]({source}relang-spec-v0.1-canonique.md#92-recovery-by-operation)"
        failure = f"[Failure]({source}relang-failures-proposal.md#24-invariants-normative)"
        grammar = f"[Grammar]({source}ReLangV01.g4)"
        for key in ("001", "002"):
            with (self.root / f"versions/{key}-test/README.md").open("a") as out:
                out.write(f"\n{recovery} · {failure} · {grammar}\n")
        register = self.root / "COMPLIANCE.md"
        one = "[001](versions/001-test/README.md)"
        two = "[002](versions/002-test/README.md)"
        register.write_text(f"| {recovery} | SAVE | Partial | {one} | — | {two} |\n"
                            f"| {failure} · {grammar} | SRC | Planned | {one}, {two} | — | Check |\n")
        self.assertEqual(check(self.root), [
            "002 missing from COMPLIANCE.md for relang-spec-v0.1-canonique.md#92-recovery-by-operation"
        ])
        register.write_text(register.read_text().replace(f"{one} |", f"{one}, {two} |"))
        self.assertEqual(check(self.root), [])
        register.write_text(register.read_text().splitlines()[0])
        self.assertEqual(len(check(self.root)), 4)
