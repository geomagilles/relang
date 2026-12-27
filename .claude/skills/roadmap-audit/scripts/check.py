"""Read the development tracker. Validate structure, never infer functional completion."""

import re
from pathlib import Path

STATES = {"Not started", "In progress", "Blocked", "Done"}
FILES = ("README.md", "plan.md", "verification.md")
DATE = r"\b\d{4}-\d{2}-\d{2}\b"
SECTION = re.compile(
    r"\]\([^\s)]*/specs/v0\.1/((?:relang-spec-v0\.1-canonique|relang-failures-proposal)"
    r"\.md#[^\s)]+|ReLangV01\.g4)\)"
)


def has_placeholder(evidence: str) -> bool:
    # Inspect the opening result, leaving authors free to describe an omitted check later.
    sections = re.split(r"^#{1,3} [^\n]*?" + DATE, evidence, flags=re.M)
    if len(sections) > 1:
        title, _, body = sections[-1].partition("\n")
        if re.match(r"[\s.:\-–—]*Not run\b", title, re.I):
            return True
    else:
        body = re.sub(r"^#{1,3} .*$", "", evidence, flags=re.M)
    return bool(re.match(r"\s*(?:" + DATE + r"[\s.:\-–—]*)?Not run\b", body, re.I))


def registered_scopes(root: Path) -> dict[str, set[str]]:
    register = root / "COMPLIANCE.md"
    scopes = {}
    if register.is_file():
        for line in register.read_text(encoding="utf-8").splitlines():
            cells = re.split(r"(?<!\\)\|", line.strip("|"))
            if len(cells) != 6:
                continue
            for section in SECTION.findall(cells[0]):
                scopes.setdefault(section, set()).update(
                    re.findall(r"\[\d{3}\]\(versions/[^)]+/README\.md\)", cells[3])
                )
    return scopes


def check(root: Path) -> list[str]:
    versions = root / "versions"
    roadmap = (root / "ROADMAP.md").read_text(encoding="utf-8")
    scopes = registered_scopes(root)
    errors = []
    order = {}
    folders = {}
    for folder in sorted(versions.glob("[0-9][0-9][0-9]-*")):
        key = folder.name[:3]
        if key in folders:
            errors.append(f"{key} duplicate directory")
        folders[key] = folder

    headings = []
    for line in roadmap.splitlines():
        if not line.startswith("|"):
            headings = []
            continue
        cells = [s.strip() for s in re.split(r"(?<!\\)\|", line.strip("|"))]
        if cells[0] == "ID":
            headings = cells
            continue
        if not headings or cells[0].startswith("---"):
            continue
        if len(cells) != len(headings) or not re.fullmatch(r"[0-9]{3}", cells[0]):
            errors.append(f"Malformed increment row {line[:50]}")
            continue
        row = dict(zip(headings, cells))
        key = row["ID"]
        if key in order:
            errors.append(f"{key} duplicate roadmap ID")
        state = row.get("Status")
        if state not in STATES:
            errors.append(f"{key} invalid status {state}")
        requires = row.get("Requires", "")
        deps = [] if requires == "None" else [s.strip() for s in requires.split(",")]
        if (key == "000") != (not deps) or len(deps) != len(set(deps)):
            errors.append(f"{key} invalid prerequisite list")
        # Each dependency must precede its consumer. Every cycle violates this.
        for dep in deps:
            if dep not in order:
                errors.append(f"{key} missing or later dependency {dep}")
            elif state in {"Done", "In progress"} and order[dep] != "Done":
                errors.append(f"{key} unfinished dependency {dep}")
        order[key] = state

        folder = folders.get(key)
        if folder is None:
            errors.append(f"{key} missing increment directory")
            continue
        docs = {}
        for column, name in zip(("Increment", "Plan", "Evidence"), FILES):
            path = folder / name
            if f"]({path.relative_to(root).as_posix()})" not in row.get(column, ""):
                errors.append(f"{key} wrong {column} link")
            if not path.is_file():
                errors.append(f"{key} missing {name}")
                continue
            docs[name] = path.read_text(encoding="utf-8")
            if not docs[name].strip():
                errors.append(f"{key} empty {name}")
        scope = docs.get("README.md", "")
        link = f"[{key}](versions/{folder.name}/README.md)"
        for section in sorted(set(SECTION.findall(scope))):
            if link not in scopes.get(section, set()):
                errors.append(f"{key} missing from COMPLIANCE.md for {section}")
        # The 000 template uses a table. Later scopes also use bold labels.
        match = re.search(r"^(?:\*\*Requires\*\*|\| Dependencies \|) +([^|\n]+)", scope, re.M)
        if not match or match[1].strip() != requires:
            errors.append(f"{key} scope disagrees with prerequisites")
        pin = re.search(
            r"^(?:\*\*[^\n]*specification\*\*|\| Specification revision \|) +`([a-f0-9]{40})`",
            scope, re.M,
        )
        if not pin:
            errors.append(f"{key} missing full pin")
        elif "Source" in row and pin[1] not in row["Source"]:
            errors.append(f"{key} source link disagrees with scope pin")
        evidence = docs.get("verification.md", "")
        if state == "Done":
            if not re.search(DATE, evidence):
                errors.append(f"{key} missing dated evidence for Done")
            if has_placeholder(evidence):
                errors.append(f"{key} placeholder evidence for Done")

    if "000" not in order:
        errors.append("Missing baseline 000")
    for key in sorted(folders.keys() - order.keys()):
        errors.append(f"{key} directory missing from roadmap")
    return errors


if __name__ == "__main__":
    problems = check(Path("development"))
    if problems:
        raise SystemExit("\n".join(problems))
    print("Roadmap structure passed. Check semantic dependencies and execution evidence separately.")
