#!/usr/bin/env python3
"""Reads a uiautomator dump on stdin and names the remote keys that put focus on an entry.

  focus.py <label>

Prints one of:
  done                  focus is on the entry that shows <label>, or inside it
  missing               no entry shows <label>
  nofocus               nothing has focus
  move <holder> <keys>  the focused node, as class@bounds, and the keys that may move focus
                        towards the entry, best first

An entry is what its user would press: the nearest clickable node at or above a node whose text
or description is <label>. Unlike the launcher check's ui.py, focus on a view that only holds
the entry is not on it: Android's installer can give focus to its button bar, where OK presses
nothing and its first key only moves focus into the bar's first button.
"""
import re
import sys
import xml.etree.ElementTree as ET


def bounds(node):
    left, top, right, bottom = (int(v) for v in re.findall(r"-?\d+", node.get("bounds") or "[0,0][0,0]")[:4])
    return left, top, right, bottom


def visible(node):
    left, top, right, bottom = bounds(node)
    return right > left and bottom > top


def main():
    if len(sys.argv) != 2:
        print(__doc__)
        return 2
    label = sys.argv[1]
    try:
        root = ET.fromstring(sys.stdin.read())
    except ET.ParseError:
        print("missing")
        return 0
    parents = {child: parent for parent in root.iter() for child in parent}

    def ancestors(node):
        found = []
        node = parents.get(node)
        while node is not None:
            found.append(node)
            node = parents.get(node)
        return found

    nodes = [n for n in root.iter("node") if visible(n)]
    shown = [n for n in nodes if label in (n.get("text"), n.get("content-desc"))]
    entries = [next((a for a in [n, *ancestors(n)] if a.get("clickable") == "true"), n) for n in shown]
    if not entries:
        print("missing")
        return 0
    focused = [n for n in nodes if n.get("focused") == "true"]
    if not focused:
        print("nofocus")
        return 0
    target, holder = entries[0], focused[-1]
    if holder is target or target in ancestors(holder):
        print("done")
        return 0
    fl, ft, fr, fb = bounds(holder)
    tl, tt, tr, tb = bounds(target)
    if holder in ancestors(target):
        # A focused container: down moves focus to its first child, as a scroll view does.
        keys = ["KEYCODE_DPAD_DOWN", "KEYCODE_DPAD_RIGHT"]
    else:
        dx = (tl + tr) / 2 - (fl + fr) / 2
        dy = (tt + tb) / 2 - (ft + fb) / 2
        vertical = "KEYCODE_DPAD_DOWN" if dy > 0 else "KEYCODE_DPAD_UP"
        horizontal = "KEYCODE_DPAD_RIGHT" if dx > 0 else "KEYCODE_DPAD_LEFT"
        keys = []
        if abs(dy) > min(fb - ft, tb - tt) / 2:
            keys.append(vertical)
        if abs(dx) > min(fr - fl, tr - tl) / 2:
            keys.append(horizontal)
        keys = keys or [vertical]
    # Tab follows the focus order where a direction finds nothing.
    keys.append("KEYCODE_TAB")
    print("move", f"{holder.get('class')}@{holder.get('bounds')}", *keys)
    return 0


if __name__ == "__main__":
    sys.exit(main())
