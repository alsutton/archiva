#!/usr/bin/env python3
"""Convert an Apache XDoc XML file to HTML.

XDocs are XML documents with a ``document`` wrapper.  The parts that
carry meaning for the rendered site are:

- ``<properties>`` — ``<title>`` and ``<author>`` child elements that
  become the page ``<title>`` and an author meta tag.
- ``<head>`` — ``<link>`` / ``<script>`` / ``<meta>`` declarations that
  are passed through verbatim (the doc-site landing page and the UI
  tour rely on the fancybox carousel css/js declared here).
- ``<body>`` — HTML-shaped markup (sections, divs, paragraphs, links,
  images, lists) that is serialised as-is.

Everything else is emitted as plain HTML with the same tag names and
attributes, so the carousel structure and relative css/js/image
references in the sources keep working at the output layout that
``xdoc_site.bzl`` produces (strip_prefix dropped, e.g.
``src/site/xdoc/index.xml`` -> ``index.html`` at the doc-site root).

Usage (matches the genrule contract in tools/bazel/xdoc_site.bzl and
tools/bazel/md_to_html.py):

    python3 tools/bazel/xdoc_to_html.py <input.xml> <output.html> <rel-path-from-doc-root>
"""

import sys
import xml.etree.ElementTree as ET
from pathlib import Path

# Elements that HTML renders without a closing tag.
VOID_ELEMENTS = frozenset(
    {"area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr"}
)


def _escape_attr(value: str) -> str:
    return (
        value.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace('"', "&quot;")
    )


def _escape_text(value: str) -> str:
    return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")


def _serialise_attrs(elem: ET.Element) -> str:
    parts = []
    for name, value in elem.attrib.items():
        parts.append(f'{name}="{_escape_attr(value)}"')
    return (" " + " ".join(parts)) if parts else ""


def _serialise(elem: ET.Element) -> str:
    """Serialise an element (and its tail-free subtree) as HTML."""
    tag = elem.tag
    if tag in VOID_ELEMENTS:
        inner = f"<{tag}{_serialise_attrs(elem)}/>"
    else:
        inner = f"<{tag}{_serialise_attrs(elem)}>"
        if elem.text:
            inner += _escape_text(elem.text)
        for child in elem:
            inner += _serialise(child)
            if child.tail:
                inner += _escape_text(child.tail)
        inner += f"</{tag}>"
    return inner


def _find_first(elem: ET.Element, path: str):
    return elem.find(path)


def _serialise_children_verbatim(container: ET.Element | None) -> str:
    """Serialise the children of a container element (head or body)."""
    if container is None:
        return ""
    parts = []
    for child in container:
        parts.append(_serialise(child))
        if child.tail:
            parts.append(_escape_text(child.tail))
    return "".join(parts)


def convert(xml_str: str) -> str:
    """Convert an XDoc XML string to a complete HTML page."""
    root = ET.fromstring(xml_str)
    if root.tag != "document":
        raise ValueError(f"expected <document> root element, got <{root.tag}>")

    title = ""
    author = ""
    properties = _find_first(root, "properties")
    if properties is not None:
        title_elem = _find_first(properties, "title")
        if title_elem is not None and title_elem.text:
            title = title_elem.text.strip()
        author_elem = _find_first(properties, "author")
        if author_elem is not None:
            author = (author_elem.text or "").strip()

    head = _serialise_children_verbatim(_find_first(root, "head"))
    body = _find_first(root, "body")
    # The page template supplies the <body> wrapper; only the source
    # body's children are serialised into it.
    body_html = _serialise_children_verbatim(body)

    parts = [
        "<!DOCTYPE html>",
        '<html lang="en">',
        "<head>",
        '<meta charset="utf-8"/>',
    ]
    if title:
        parts.append(f"<title>{_escape_text(title)}</title>")
    if author:
        parts.append(f'<meta name="author" content="{_escape_attr(author)}"/>')
    parts.append(head)
    parts.append("</head>")
    parts.append("<body>")
    parts.append(body_html)
    parts.append("</body>")
    parts.append("</html>")
    return "\n".join(parts) + "\n"


def relative_prefix(rel_path: Path) -> str:
    """Number of `../` needed for a page at rel_path to reach the doc root."""
    depth = max(len(rel_path.parts) - 1, 0)
    return "../" * depth


def main(argv: list[str]) -> int:
    if len(argv) != 4:
        print(
            f"usage: {argv[0]} <input.xml> <output.html> <rel-path-from-doc-root>",
            file=sys.stderr,
        )
        return 2
    src = Path(argv[1])
    dst = Path(argv[2])
    rel = Path(argv[3])
    try:
        html = convert(src.read_text(encoding="utf-8"))
    except (ET.ParseError, ValueError) as e:
        print(f"XDocToHtmlConverter: {src}: {e}", file=sys.stderr)
        return 1
    # The site css used by the markdown-rendered pages is prepended so the
    # xdoc pages share the same base styling; the source-declared head
    # (fancybox css/js) still follows and wins on conflicts.
    html = html.replace(
        "</head>",
        f'<link rel="stylesheet" href="{relative_prefix(rel)}css/site.css"/>\n</head>',
        1,
    )
    dst.parent.mkdir(parents=True, exist_ok=True)
    dst.write_text(html, encoding="utf-8")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))