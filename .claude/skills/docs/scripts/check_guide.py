"""Check Markdown guide length limits without modifying the guide."""

import argparse
from pathlib import Path


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("guide_dir")
    directory = parser.parse_args().guide_dir
    root = Path(directory)
    if not directory or not (root / "README.md").is_file():
        parser.error("Missing guide directory or README.md")
    violations = []
    for path in sorted(root.rglob("*.md")):
        limit = 100 if path.name == "README.md" else 200
        count = len(path.read_text(encoding="utf-8").splitlines())
        if count > limit:
            violations.append(f"{path} has {count} lines (limit {limit})")
    if violations:
        raise SystemExit("\n".join(violations))


if __name__ == "__main__":
    main()
