#!/usr/bin/env python3
"""Reads a uiautomator dump on stdin and answers what the launcher check asks of it.

  ui.py [--within <ids>] find <label>    centre and bounds of the entry that shows <label>:
                                         x y left top right bottom
  ui.py [--within <ids>] count <label>   how many entries show <label>
  ui.py --within <ids> free              a free place for one more icon in that grid: x y
  ui.py has <ids>                        exit status 0 when one of those views is on screen
  ui.py at <ids>                         the centre of the first of those views on screen: x y
  ui.py step <label>     the remote key that moves focus towards that entry, or one of
                         done, missing (the label is not on screen), nofocus (nothing has focus)
  ui.py focused          class, bounds and texts of the focused node
  ui.py texts            the texts on screen, one per line

<ids> is a comma-separated list of view ids without their package, such as
apps_list_view,apps_view: the first of them that is on screen is used. --within looks only
inside that view, and finds nothing when none of them is on screen.

A node shows a label when its text or its description is exactly the label and it has no
description that says something else: a launcher's suggestion, described as "Predicted app:
<label>", is not the app's entry. An entry is what its user would press: the nearest clickable
node at or above a node that shows the label, so a tile and the caption under it are one entry.
"""
import re
import sys
import xml.etree.ElementTree as ET


def bounds(node):
    left, top, right, bottom = (int(v) for v in re.findall(r"-?\d+", node.get("bounds") or "[0,0][0,0]")[:4])
    return left, top, right, bottom


def shows(node, label):
    text, described = node.get("text"), node.get("content-desc")
    return label in (text, described) and described in ("", None, label)


def visible(node):
    left, top, right, bottom = bounds(node)
    return right > left and bottom > top


def has_id(node, name):
    return (node.get("resource-id") or "").endswith(":id/" + name)


def overlaps(a, b):
    return a[0] < b[2] and b[0] < a[2] and a[1] < b[3] and b[1] < a[3]


def centre(box):
    return (box[0] + box[2]) // 2, (box[1] + box[3]) // 2


def free_place(scope, nodes, ancestors):
    """The centre of a free cell beside the icons of the grid's lowest row. A grid without
    such a row gives the middle of its tallest empty band instead."""
    leaves = [n for n in nodes if not list(n) and scope in ancestors(n)]
    # An icon is pressed to start its app and held to move it; a widget's text is not held.
    icons = [n for n in leaves if n.get("text") and n.get("clickable") == "true" and n.get("long-clickable") == "true"]
    grid = scope
    if icons:
        # The grid is the innermost view that holds every icon.
        grid = next((a for a in ancestors(icons[0]) if all(a in ancestors(icon) for icon in icons)), scope)
    area = bounds(grid)
    taken = [bounds(n) for n in leaves]
    if icons:
        lowest = max(bounds(icon)[1] for icon in icons)
        row = sorted(bounds(icon) for icon in icons if bounds(icon)[1] == lowest)
        if len(row) >= 2:
            pitch = min(b[0] - a[0] for a, b in zip(row, row[1:]))
            width = row[0][2] - row[0][0]
            lefts = [row[0][0] + k * pitch for k in range(-12, 13)]
            # Beside the row's own icons first.
            lefts.sort(key=lambda left: min(abs(left - icon[0]) for icon in row))
            for left in lefts:
                cell = (left, row[0][1], left + width, row[0][3])
                if cell[0] >= area[0] and cell[2] <= area[2] and not any(overlaps(cell, other) for other in taken):
                    return centre(cell)
    gaps, floor = [], area[1]
    for top, bottom in sorted((box[1], box[3]) for box in taken if overlaps(box, area)):
        if top > floor:
            gaps.append((floor, top))
        floor = max(floor, bottom)
    if area[3] > floor:
        gaps.append((floor, area[3]))
    band = max(gaps, key=lambda gap: gap[1] - gap[0]) if gaps else (area[1], area[3])
    return (area[0] + area[2]) // 2, (band[0] + band[1]) // 2


def main():
    args = sys.argv[1:]
    within = None
    if args[:1] == ["--within"] and len(args) > 1:
        within, args = args[1].split(","), args[2:]
    command = args[0] if args else ""
    label = args[1] if len(args) > 1 else None
    try:
        root = ET.fromstring(sys.stdin.read())
    except ET.ParseError:
        print("unreadable")
        return 2
    parents = {child: parent for parent in root.iter() for child in parent}

    def ancestors(node):
        found = []
        node = parents.get(node)
        while node is not None:
            found.append(node)
            node = parents.get(node)
        return found

    nodes = [n for n in root.iter("node") if visible(n)]

    def view(names):
        return next((n for name in names for n in nodes if has_id(n, name)), None)

    if command in ("has", "at"):
        found = view(label.split(",")) if label else None
        if found is None:
            return 1
        if command == "at":
            print(*centre(bounds(found)))
        return 0

    scope = view(within) if within else None
    if within and scope is None:
        if command == "count":
            print(0)
            return 0
        return 1

    if command == "free":
        if scope is None:
            print(__doc__)
            return 2
        print(*free_place(scope, nodes, ancestors))
        return 0

    def entry(node):
        return next((n for n in [node, *ancestors(node)] if n.get("clickable") == "true"), node)

    matches = [n for n in nodes if label is not None and shows(n, label)]
    if scope is not None:
        matches = [n for n in matches if scope in ancestors(n)]
    entries = list(dict.fromkeys(entry(n) for n in matches))

    if command == "texts":
        seen = []
        for n in nodes:
            for value in (n.get("text"), n.get("content-desc")):
                if value and value not in seen:
                    seen.append(value)
        print("\n".join(seen))
        return 0

    if command == "count":
        print(len(entries))
        return 0

    if command == "find":
        if not entries:
            return 1
        left, top, right, bottom = bounds(entries[0])
        print((left + right) // 2, (top + bottom) // 2, left, top, right, bottom)
        return 0

    focused = [n for n in nodes if n.get("focused") == "true"]

    if command == "focused":
        if not focused:
            print("nothing focused")
            return 1
        node = focused[-1]
        texts = [v for n in node.iter("node") for v in (n.get("text"), n.get("content-desc")) if v]
        print(node.get("class"), node.get("bounds"), " / ".join(dict.fromkeys(texts))[:160])
        return 0

    if command == "step":
        if not entries:
            print("missing")
            return 0
        if not focused:
            print("nofocus")
            return 0
        target, holder = entries[0], focused[-1]
        # Focus is on the tile when the focused node is the entry, holds it, or sits in it.
        near = [target, *ancestors(target)[:3]]
        if holder in near or target in ancestors(holder)[:3]:
            print("done")
            return 0
        fl, ft, fr, fb = bounds(holder)
        tl, tt, tr, tb = bounds(target)
        dx = (tl + tr) / 2 - (fl + fr) / 2
        dy = (tt + tb) / 2 - (ft + fb) / 2
        if abs(dy) > min(fb - ft, tb - tt) / 2:
            print("KEYCODE_DPAD_DOWN" if dy > 0 else "KEYCODE_DPAD_UP")
        elif abs(dx) > 1:
            print("KEYCODE_DPAD_RIGHT" if dx > 0 else "KEYCODE_DPAD_LEFT")
        else:
            print("done")
        return 0

    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(main())
