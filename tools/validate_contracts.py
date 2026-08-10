#!/usr/bin/env python3

from __future__ import annotations

import json
import re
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
    elif path.parent.name == "rules":
        descriptors = document if isinstance(document, list) else [document]
        if not descriptors:
            errors.append(f"{path.relative_to(ROOT)}: rule catalog array must not be empty")
        for index, descriptor in enumerate(descriptors):
            errors.extend(validate_rule_descriptor(path, descriptor, index if isinstance(document, list) else None))
    elif "$schema" not in document:
        errors.append(f"{path.relative_to(ROOT)}: JSON Schema must declare $schema")

    return errors


def validate_rule_descriptor(path: Path, document: Any, index: int | None = None) -> list[str]:
    schema_path = path.parent.parent / "rule-descriptor.schema.json"
    schema = json.loads(schema_path.read_text(encoding="utf-8"))
    label = str(path.relative_to(ROOT)) + (f"[{index}]" if index is not None else "")
    if not isinstance(document, dict):
        return [f"{label}: rule descriptor must be an object"]

    errors: list[str] = []
    required = set(schema["required"])
    properties = schema["properties"]
    for name in sorted(required - document.keys()):
        errors.append(f"{label}: missing required property {name}")
    for name in sorted(document.keys() - properties.keys()):
        errors.append(f"{label}: unknown property {name}")

    for name, value in document.items():
        rules = properties.get(name, {})
        expected_type = rules.get("type")
        if expected_type == "string" and not isinstance(value, str):
            errors.append(f"{label}: {name} must be a string")
            continue
        if expected_type == "array" and not isinstance(value, list):
            errors.append(f"{label}: {name} must be an array")
            continue
        if "enum" in rules and value not in rules["enum"]:
            errors.append(f"{label}: {name} has unsupported value {value}")
        if isinstance(value, str) and "pattern" in rules and not re.fullmatch(rules["pattern"], value):
            errors.append(f"{label}: {name} does not match its required pattern")
        if isinstance(value, list):
            if rules.get("uniqueItems") and len(value) != len(set(value)):
                errors.append(f"{label}: {name} must contain unique values")
            if any(not isinstance(item, str) for item in value):
                errors.append(f"{label}: {name} may contain only strings")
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
