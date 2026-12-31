import re
import xml.etree.ElementTree as ET
from pathlib import Path

version = re.search(r'versionName = "([^"]+)"', Path("app/build.gradle.kts").read_text()).group(1)
resources = ET.parse("app/src/main/res/values/strings.xml")
strings = {item.get("name"): item.text or "" for item in resources.findall("string")}
notes = {key: value for key, value in strings.items() if re.fullmatch(r"release_\d+_\d+_\d+_\w+", key)}

sections = []
for heading in ("New", "Improved", "Fixed"):
    key = f"Release_{version.replace('.', '_')}_{heading}".lower()
    alias = f"highlights_{heading.lower()}"
    if strings[alias] != (f"@string/{key}" if key in notes else ""):
        raise SystemExit(f"{alias} must reference {key} or be empty when the section is omitted")
    if key in notes:
        changes = notes.pop(key).replace("\\n", "\n").strip().splitlines()
        if not changes or any(not line.strip() for line in changes):
            raise SystemExit(f"Empty change in {key}")
        sections.append(f"### {heading}\n\n" + "\n".join(f"- {line}" for line in changes))

if notes or not sections:
    raise SystemExit(f"Keep only release notes for {version}. Unexpected keys: {list(notes)}")
print("\n\n".join(sections))
