"""Check skill metadata, shared discovery paths and Markdown file links.

Checks single-line inline destinations and reference definitions in skill Markdown.
Does not validate heading anchors, reference labels or multiline Markdown syntax.
"""

import argparse
import re
from pathlib import Path
from urllib.parse import unquote, urlsplit

try:
    import yaml
except ImportError:
    raise SystemExit("Install PyYAML in the active Python environment to run this check.") from None


def check_markdown(path: Path, body: str) -> list[str]:
    errors = []
    fence = ""
    for line in body.splitlines():
        if fence:
            if len(line.strip()) >= len(fence) and set(line.strip()) == {fence[0]}:
                fence = ""
            continue
        opening = re.match(r"\s*(`{3,}|~{3,})", line)
        if opening:
            fence = opening[1]
            continue
        prose = re.sub(r"(?<!`)(`+)(?!`).*?(?<!`)\1(?!`)", "", line)
        # Match only the destination, leaving optional titles outside the match.
        for link in re.finditer(r"(?:\]\(\s*|^\s*\[[^]]+\]:\s*)(<[^>]+>|[^\s)]+)", prose):
            target = link[1].removeprefix("<").removesuffix(">")
            url = urlsplit(target)
            if url.scheme or url.netloc or not url.path:
                continue
            if not (path.parent / unquote(url.path)).exists():
                errors.append(f"{path} broken link {target}")
    if fence:
        errors.append(f"{path} unclosed code fence")
    return errors


def check(root: Path, name: str | None) -> list[str]:
    skills = sorted(
        p for base in (root, root / "relang-docs")
        for p in base.glob(".claude/skills/*") if p.is_dir() and not p.name.startswith(".")
    )
    selected = [p for p in skills if name is None or p.name == name]
    if not selected:
        return [f"No matching skills in {root}"]
    errors = []
    for folder in selected:
        path = folder / "SKILL.md"
        alias = folder.parents[2] / ".agents/skills" / folder.name / "SKILL.md"
        if not path.is_file():
            errors.append(f"{path} missing")
            continue
        if not alias.is_file() or not alias.samefile(path):
            errors.append(f"{alias} does not resolve to {path}")
        content = path.read_text(encoding="utf-8")
        match = re.match(r"\A---\n(.*?)\n---\n(.*)", content, re.S)
        if not match:
            errors.append(f"{path} missing frontmatter")
            continue
        try:
            meta = yaml.safe_load(match[1])
        except yaml.YAMLError as exc:
            errors.append(f"{path} invalid YAML: {exc}")
            continue
        if not isinstance(meta, dict):
            errors.append(f"{path} expected a YAML mapping")
            continue
        if (meta.get("name") != folder.name or len(folder.name) > 64
                or not re.fullmatch(r"[a-z0-9]+(?:-[a-z0-9]+)*", folder.name)):
            errors.append(f"{path} invalid or mismatched name")
        desc = meta.get("description")
        if not isinstance(desc, str) or not desc.strip() or len(desc) > 1024:
            errors.append(f"{path} invalid description")
        if not match[2].strip():
            errors.append(f"{path} empty instructions")
        for document in sorted(folder.rglob("*.md")):
            body = match[2] if document == path else document.read_text(encoding="utf-8")
            errors.extend(check_markdown(document, body))
    return errors


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("name", nargs="?")
    problems = check(Path.cwd(), parser.parse_args().name)
    if problems:
        raise SystemExit("\n".join(problems))
    print("Skill structure checks passed")
