"""Apply matching pending translations after integrating their English resources.

Run python3 docs/scripts/locales/apply.py from the repository root, then
cargo entiny check-translations. The catalog is outside Android resources
so unmerged features do not add orphan strings to the app.
"""

import json
from pathlib import Path
import re
import xml.etree.ElementTree as ET
from xml.sax.saxutils import escape


def read_strings(xml):
    items = ET.fromstring(xml).findall("string")
    values = {item.attrib["name"]: item.text for item in items}
    if len(values) != len(items):
        raise ValueError("Duplicate string names")
    return values


def apply(root):
    res = root / "src/res"
    english = read_strings((res / "values/strings_inu.xml").read_text(encoding="utf-8"))
    catalog = json.loads(Path(__file__).with_name("pending.json").read_text(encoding="utf-8"))
    edits = {}
    for pr, group in catalog.items():
        for key, entry in group["strings"].items():
            if english.get(key) != entry["en"]:
                continue
            for lang, text in entry["translations"].items():
                path = res / f"values-{lang}/strings_inu.xml"
                edits.setdefault(path, []).append((key, text, entry.get("previous", {}).get(lang), pr))

    output = {}
    for path, rows in edits.items():
        original = xml = path.read_text(encoding="utf-8")
        existing = read_strings(xml)
        additions = []
        for key, text, previous, pr in rows:
            value = text.replace("'", "\\'").replace('"', '\\"')
            if existing.get(key) == value:
                continue
            if key in existing and existing[key] != previous:
                print(f"#{pr}: keeping edited translation for {key} in {path.parent.name}")
                continue
            tag = f'<string name="{key}">{escape(value)}</string>'
            if key in existing:
                pattern = rf'<string name="{re.escape(key)}">.*?</string>'
                xml, count = re.subn(pattern, lambda _: tag, xml, flags=re.S)
                if count != 1:
                    raise ValueError(f"Unexpected markup for {key} in {path}")
            else:
                additions.append("    " + tag)
        if additions:
            pos = xml.rindex("</resources>")
            xml = xml[:pos] + "\n".join(additions) + "\n" + xml[pos:]
        if xml != original:
            read_strings(xml)
            output[path] = xml

    for path, xml in output.items():
        path.write_text(xml, encoding="utf-8")
    print(f"Updated {len(output)} resource files")


if __name__ == "__main__":
    apply(Path.cwd())
