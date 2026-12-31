import re
import xml.etree.ElementTree as ET
from pathlib import Path

version = re.search(r'versionName = "([^"]+)"', Path("app/build.gradle.kts").read_text()).group(1)
strings = ET.parse("app/src/main/res/values/strings.xml")
notes = {item.get("name"): item.text.replace("\\n", "\n") for item in strings.findall("string")
         if re.fullmatch(r"release_\d+_\d+_\d+_\w+", item.get("name"))}

sections = []
for heading in ("New", "Improved", "Fixed"):
    key = f"Release_{version.replace('.', '_')}_{heading}".lower()
    if key in notes:
        changes = notes.pop(key).strip().splitlines()
        if not changes or any(not line.strip() for line in changes):
            raise SystemExit(f"Empty change in {key}")
        sections.append(f"### {heading}\n\n" + "\n".join(f"- {line}" for line in changes))

if notes or not sections:
    raise SystemExit(f"Keep only release notes for {version}. Unexpected keys: {list(notes)}")
print("\n\n".join(sections))
