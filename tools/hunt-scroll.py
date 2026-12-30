#!/usr/bin/env python3
"""Read a uiautomator dump and report where each scrollable container sits.

Prints one line like:

    scroll: 2138px@+0,end:no  900px@+300,end:yes

meaning: the biggest scrollable is 2138px tall and is at the top (+0 = its first child
starts where the container starts, nothing clipped above), and its content does not reach
the container's end. The second one is 900px tall, scrolled down by 300px, and is at its end.

This is what stops "it looks clipped" from being read as a layout bug: a frame taken mid
scroll says so in the manifest, in pixels read off the device.

Usage: hunt-scroll.py <ui.xml>
"""
import sys
import xml.etree.ElementTree as ET


def bounds(node):
    raw = node.get("bounds") or ""
    try:
        left, rest = raw.split(",", 1)
        top, rest2 = rest.split("][", 1)
        right, bottom = rest2.split(",", 1)
        return int(left[1:]), int(top), int(right), int(bottom[:-1])
    except Exception:
        return None


def walk(node, out):
    if node.get("scrollable") == "true":
        out.append(node)
    for child in node:
        walk(child, out)


def describe(node):
    b = bounds(node)
    if not b:
        return None
    _, top, _, bottom = b
    height = bottom - top
    kids = [bounds(c) for c in node]
    kids = [k for k in kids if k]
    if not kids:
        return "%dpx@?" % height
    first_top = min(k[1] for k in kids)
    last_bottom = max(k[3] for k in kids)
    offset = top - first_top
    if -8 <= offset <= 8:
        # a few px of container padding, not a scroll position
        pos = "+0"
    elif offset > 0:
        pos = "+%d" % offset
    else:
        pos = "%d" % offset
    at_end = "yes" if last_bottom <= bottom + 2 else "no"
    return "%dpx@%s,end:%s" % (height, pos, at_end)


def main():
    if len(sys.argv) < 2:
        print("scroll: no-dump")
        return 1
    try:
        tree = ET.parse(sys.argv[1])
    except Exception:
        print("scroll: no-dump")
        return 1
    found = []
    walk(tree.getroot(), found)
    parts = [describe(n) for n in found]
    parts = [p for p in parts if p]
    parts.sort(key=lambda p: -int(p.split("px@")[0]))
    if not parts:
        print("scroll: none")
        return 0
    print("scroll: " + " ".join(parts[:3]))
    return 0


if __name__ == "__main__":
    sys.exit(main())
