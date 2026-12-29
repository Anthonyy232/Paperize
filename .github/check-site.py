import re
import struct
import sys
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import unquote, urlsplit


class Page(HTMLParser):
    def __init__(self, text):
        super().__init__()
        self.links = []
        self.ids = set()
        self.metadata = {}
        self.feed(text)
        self.close()

    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)
        if "id" in attrs:
            self.ids.add(attrs["id"])
        for key in ("src", "href"):
            if key in attrs:
                self.links.append(attrs[key])
        if "srcset" in attrs:
            self.links.extend(item.strip().split(" ")[0] for item in attrs["srcset"].split(","))
        if tag == "meta":
            self.metadata[attrs.get("property") or attrs.get("name")] = attrs.get("content", "").strip()
        if tag == "link":
            self.metadata[attrs.get("rel")] = attrs.get("href")


site = Path("site").resolve()
base = sys.argv[1]
pages = {path: Page(path.read_text(encoding="utf-8")) for path in site.rglob("*.html")}
errors = []


def check_link(source, link, root):
    if link.startswith(base):
        source = site / "index.html"
        link = link.removeprefix(base)
        root = site
    url = urlsplit(link)
    if url.scheme or url.netloc:
        return
    target = (source.parent / unquote(url.path)).resolve() if url.path else source
    if target.is_dir():
        target /= "index.html"
    if not target.is_relative_to(root) or not target.is_file():
        errors.append(f"{source.name}: missing local file for {link}")
    elif url.fragment and target in pages and unquote(url.fragment) not in pages[target].ids:
        errors.append(f"{source.name}: missing anchor for {link}")


if site / "index.html" not in pages:
    errors.append("Missing site/index.html")
for path, page in pages.items():
    url = base + path.relative_to(site).as_posix().removesuffix("index.html")
    expected = {
        "canonical": url,
        "icon": "logo-small.svg",
        "og:type": "website",
        "og:url": url,
        "og:image": base + "img/social.png",
        "og:image:width": "1280",
        "og:image:height": "640",
        "twitter:card": "summary_large_image",
    }
    for key in ("description", "og:title", "og:description"):
        if not page.metadata.get(key):
            errors.append(f"{path.name}: missing {key}")
    for key, value in expected.items():
        if page.metadata.get(key) != value:
            errors.append(f"{path.name}: expected {key} = {value}")
    for link in page.links:
        check_link(path, link, site)

for path in site.rglob("*.css"):
    for link in re.findall(r"""url\(\s*['"]?([^'")]+)['"]?\s*\)""", path.read_text(encoding="utf-8")):
        check_link(path, link.strip(), site)

readme = Path("README.md").resolve()
text = readme.read_text(encoding="utf-8")
for link in Page(text).links + re.findall(r"\]\(([^)\s]+)\)", text):
    check_link(readme, link, readme.parent)

image = site / "img/social.png"
header = b""
if image.is_file():
    with image.open("rb") as stream:
        header = stream.read(24)
if not header.startswith(b"\x89PNG\r\n\x1a\n") or header[16:24] != struct.pack(">II", 1280, 640):
    errors.append("Expected a 1280x640 PNG at site/img/social.png")

if errors:
    sys.exit("\n".join(errors))
