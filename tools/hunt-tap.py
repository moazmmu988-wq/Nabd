#!/usr/bin/env python3
"""Print the centre of the node whose content-description contains the given text.

Usage: hunt-tap.py <uiautomator-dump.xml> <substring>
Prints "x y" on stdout, exits 1 when nothing matches. The innermost (smallest) match wins, so a
chip inside a card is tapped rather than the card around it.
"""
import re
import sys
import xml.etree.ElementTree as ET

path, needle = sys.argv[1], sys.argv[2]
try:
    tree = ET.parse(path)
except Exception:
    sys.exit(1)

best = None
best_area = None
for node in tree.iter('node'):
    desc = node.get('content-desc') or ''
    text = node.get('text') or ''
    hay = desc if desc else text
    if needle not in hay:
        continue
    nums = re.findall(r'-?\d+', node.get('bounds') or '')
    if len(nums) != 4:
        continue
    x1, y1, x2, y2 = (int(n) for n in nums)
    if x2 <= x1 or y2 <= y1:
        continue
    area = (x2 - x1) * (y2 - y1)
    if best_area is None or area < best_area:
        best_area = area
        best = ((x1 + x2) // 2, (y1 + y2) // 2)

if best is None:
    sys.exit(1)
print(best[0], best[1])
