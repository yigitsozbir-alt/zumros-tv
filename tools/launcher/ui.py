#!/usr/bin/env python3
"""Reads a uiautomator dump on stdin and answers what the launcher check asks of it.

  ui.py find <label>    centre and bounds of the node that shows <label>: x y left top right bottom
  ui.py count <label>   how many launcher entries show <label>
  ui.py step <label>    the remote key that moves focus towards that node, or one of
                        done, missing (the label is not on screen), nofocus (nothing has focus)
  ui.py focused         class, bounds and texts of the focused node
  ui.py texts           the texts on screen, one per line

A label matches a node whose text or content description is exactly the label.
"""
import re
import sys
import xml.etree.ElementTree as ET


def bounds(node):
    left, top, right, bottom = (int(v) for v in re.findall(r"-?\d+", node.get("bounds") or "[0,0][0,0]")[:4])
    return left, top, right, bottom


def shows(node, label):
    return label in (node.get("text"), node.get("content-desc"))


def visible(node):
    left, top, right, bottom = bounds(node)
    return right > left and bottom > top


def main():
    command = sys.argv[1]
    label = sys.argv[2] if len(sys.argv) > 2 else None
    try:
        root = ET.fromstring(sys.stdin.read())
    except ET.ParseError:
        print("unreadable")
        return 2
    parents = {child: parent for parent in root.iter() for child in parent}

    def ancestors(node):
        node = parents.get(node)
        while node is not None:
            yield node
            node = parents.get(node)

    nodes = [n for n in root.iter("node") if visible(n)]
    matches = [n for n in nodes if label is not None and shows(n, label)]
    # A tile and the caption inside it can both carry the label: that is one entry.
    entries = [n for n in matches if not any(shows(a, label) for a in ancestors(n))]
    # A phone's drawer can repeat an app in a row of suggestions above its list of all apps:
    # where the launcher names that list, only the list counts.
    listed = [n for n in entries if any((a.get("resource-id") or "").endswith(":id/apps_list_view") for a in ancestors(n))]
    if listed:
        entries = listed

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
        # Focus is on the tile when the focused node is the labelled node, holds it, or sits in it.
        near = [target, *list(ancestors(target))[:3]]
        if holder in near or target in list(ancestors(holder))[:3]:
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
