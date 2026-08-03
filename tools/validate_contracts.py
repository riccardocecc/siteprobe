#!/usr/bin/env python3

from __future__ import annotations

import json
import sys
from pathlib import Path
from typing import Any


ROOT = Path(__file__).resolve().parents[1]
CONTRACT_ROOT = ROOT / "packages"


def json_pointer(document: Any, reference: str) -> Any:
    current = document
    for raw_part in reference.removeprefix("#/").split("/"):
        part = raw_part.replace("~1", "/").replace("~0", "~")
        if isinstance(current, list):
            current = current[int(part)]
        else:
            current = current[part]
    return current


def walk(node: Any):
    yield node
    if isinstance(node, dict):
        for value in node.values():
            yield from walk(value)
    elif isinstance(node, list):
        for value in node:
            yield from walk(value)


def validate_file(path: Path) -> list[str]:
    errors: list[str] = []
    try:
        document = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as error:
        return [f"{path.relative_to(ROOT)}: {error}"]

    for node in walk(document):
        if not isinstance(node, dict):
            continue
        reference = node.get("$ref")
        if isinstance(reference, str) and reference.startswith("#/"):
            try:
                json_pointer(document, reference)
            except (KeyError, IndexError, ValueError) as error:
                errors.append(
                    f"{path.relative_to(ROOT)}: unresolved reference {reference}: {error}"
                )

    if path.name == "openapi.json":
        if not str(document.get("openapi", "")).startswith("3.1."):
            errors.append(f"{path.relative_to(ROOT)}: OpenAPI 3.1 is required")
        for required_key in ("info", "paths", "components"):
            if required_key not in document:
                errors.append(
                    f"{path.relative_to(ROOT)}: missing top-level {required_key}"
                )
    elif "$schema" not in document:
        errors.append(f"{path.relative_to(ROOT)}: JSON Schema must declare $schema")

    return errors


def main() -> int:
    files = sorted(CONTRACT_ROOT.rglob("*.json"))
    if not files:
        print("No contract files found", file=sys.stderr)
        return 1

    errors = [error for path in files for error in validate_file(path)]
    if errors:
        print("\n".join(errors), file=sys.stderr)
        return 1

    print(f"Validated {len(files)} contract files")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
