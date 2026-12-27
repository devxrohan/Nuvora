#!/usr/bin/env python3
"""Validate Android translations and exchange reviewed resource files."""
import argparse
from check_text_encoding import check_source_encoding
import copy
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "app/src/main/res"
STAGING = ROOT / "build/localization"
LANGUAGE_SOURCE = ROOT / "app/src/main/java/com/devxrohan/nuvora/AppLanguage.kt"
FORMAT = re.compile(r"%(?:\d+\$)?(?:[-#+0,(<]*\d*(?:\.\d+)?)?[dsf]|%%")
MARKERS = re.compile(r"ZXPH\d+HPXZ|ZXQ\d+QXZ|\ufffd")
PLURAL_FORMS = {"zero", "one", "two", "few", "many", "other"}


def resource_files(folder):
    return sorted(folder.glob("*.xml"))


def load(folder):
    entries = {}
    for path in resource_files(folder):
        tree = ET.parse(path)
        for node in tree.getroot():
            if node.tag not in {"string", "plurals"}:
                continue
            key = node.attrib["name"]
            if key in entries:
                raise ValueError(f"{folder.name}: duplicate resource {key}")
            entries[key] = (node, path, tree)
    return entries


def locales():
    text = LANGUAGE_SOURCE.read_text(encoding="utf-8")
    match = re.search(r"appLanguageTags\s*=\s*listOf\((.*?)\)", text, re.S)
    if not match:
        raise ValueError("Cannot read supported app languages")
    return [tag for tag in re.findall(r'"([^"]+)"', match.group(1)) if tag != "en"]


def locale_folder(tag):
    return RES / ("values-b+" + tag.replace("-", "+"))


def translatable_base():
    return {key: entry for key, entry in load(RES / "values").items()
            if entry[0].get("translatable") != "false"}


def text_of(node):
    return "".join(node.itertext()).strip().strip('"')


def format_args(text):
    return sorted(FORMAT.findall(text))


def check_text(source, target):
    if not target.strip():
        return "empty translation"
    if MARKERS.search(target):
        return "broken translation marker or encoding"
    if format_args(source) != format_args(target):
        return "format arguments differ"
    if ("\\n" in target or "\n" in target) and "\\n" not in source and "\n" not in source:
        return "unexpected line break"
    return None


def check_resource(source, target):
    if source.tag != target.tag:
        return "resource type differs"
    if source.tag == "string":
        return check_text(text_of(source), text_of(target))
    quantities = [item.get("quantity") for item in target]
    if "other" not in quantities or len(set(quantities)) != len(quantities) or set(quantities) - PLURAL_FORMS:
        return "invalid plural quantities"
    originals = {item.get("quantity"): item for item in source}
    for item in target:
        original = originals.get(item.get("quantity"), originals["other"])
        error = check_text(text_of(original), text_of(item))
        if error:
            return f"plural {item.get('quantity')}: {error}"
    return None


def validate(base, tags, details=False):
    failures = []
    for tag in tags:
        folder = locale_folder(tag)
        if not folder.is_dir():
            failures.append(f"{tag}: missing locale directory")
            continue
        try:
            translations = load(folder)
        except (ValueError, ET.ParseError) as error:
            failures.append(str(error))
            continue
        missing = base.keys() - translations.keys()
        for key in sorted(base.keys() & translations.keys()):
            error = check_resource(base[key][0], translations[key][0])
            if error:
                failures.append(f"{tag}/{key}: {error}")
        percent = 100 * (len(base) - len(missing)) / len(base)
        print(f"{tag:9} {percent:6.2f}%  {len(base) - len(missing)}/{len(base)}")
        if details:
            for key in sorted(missing):
                print(f"  English fallback: {key}")
    for failure in failures:
        print(f"ERROR: {failure}", file=sys.stderr)
    return not failures


def report(base, tags):
    print("| Locale | Localized resources | Coverage | English fallbacks |")
    print("| --- | ---: | ---: | ---: |")
    print(f"| en | {len(base)}/{len(base)} | 100.00% | 0 |")
    for tag in tags:
        entries = load(locale_folder(tag))
        present = sum(
            key in entries and not check_resource(source[0], entries[key][0])
            for key, source in base.items()
        )
        print(f"| {tag} | {present}/{len(base)} | {100 * present / len(base):.2f}% | {len(base) - present} |")


def write_tree(path, tree):
    path.parent.mkdir(parents=True, exist_ok=True)
    ET.indent(tree, space="    ")
    tree.write(path, encoding="utf-8", xml_declaration=True)


def export(base, tags):
    for tag in ["en", *tags]:
        entries = base if tag == "en" else load(locale_folder(tag))
        root = ET.Element("resources")
        for key in sorted(base.keys() & entries.keys()):
            root.append(copy.deepcopy(entries[key][0]))
        folder = "values" if tag == "en" else "values-b+" + tag.replace("-", "+")
        write_tree(STAGING / folder / "strings.xml", ET.ElementTree(root))
    print(f"Exported {len(tags)} existing translations and English to {STAGING}")


def import_reviewed(base, tag, source_path):
    folder = locale_folder(tag)
    current = load(folder)
    incoming = ET.parse(source_path).getroot()
    if incoming.tag != "resources":
        raise ValueError("Expected Android resources XML")
    accepted = {}
    for node in incoming:
        if node.tag not in {"string", "plurals"}:
            continue
        key = node.attrib["name"]
        if key in accepted:
            raise ValueError(f"Duplicate imported key: {key}")
        if key not in base:
            raise ValueError(f"Unknown imported key: {key}")
        error = check_resource(base[key][0], node)
        if error:
            raise ValueError(f"{key}: {error}")
        accepted[key] = node
    modified = {}
    new_path = folder / "community_strings.xml"
    new_tree = next((tree for _, path, tree in current.values() if path == new_path), None)
    if new_tree is None:
        new_tree = ET.parse(new_path) if new_path.exists() else ET.ElementTree(ET.Element("resources"))
    for key, node in accepted.items():
        if key in current:
            existing, path, tree = current[key]
            if ET.tostring(existing).strip() == ET.tostring(node).strip():
                continue
            existing.text = node.text
            existing[:] = copy.deepcopy(list(node))
            modified[path] = tree
        else:
            new_tree.getroot().append(copy.deepcopy(node))
            modified[new_path] = new_tree
    for path, tree in modified.items():
        write_tree(path, tree)
    print(f"Imported reviewed resources into {len(modified)} file(s) for {tag}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    checking = commands.add_parser("check")
    checking.add_argument("--details", action="store_true", help="List every English fallback")
    commands.add_parser("report")
    commands.add_parser("export")
    importing = commands.add_parser("import-reviewed")
    importing.add_argument("language")
    importing.add_argument("file", type=Path)
    args = parser.parse_args()
    try:
        base = translatable_base()
        tags = locales()
        if args.command == "check":
            encoding_ok = check_source_encoding()
            return 0 if validate(base, tags, args.details) and encoding_ok else 1
        if args.command == "report":
            report(base, tags)
            return 0
        if args.command == "export":
            if not validate(base, tags):
                return 1
            export(base, tags)
        else:
            if args.language not in tags:
                raise ValueError(f"Unsupported language: {args.language}")
            import_reviewed(base, args.language, args.file)
            return 0 if validate(base, [args.language]) else 1
    except (ValueError, ET.ParseError, OSError) as error:
        print(f"ERROR: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
