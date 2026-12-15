#!/usr/bin/env python3
"""Says whether a screenshot shows a text where the UI hierarchy places it.

  drawn.py <screenshot.png> <ui-dump.xml> <text>

The showcase photographs states that last only seconds, such as the banner. The hierarchy is
read at another moment than the picture is taken, so a dump that holds the banner's text does
not prove that the picture holds the banner: a picture taken an instant too early shows the
video alone. So the picture itself is asked. In this app a text over the picture is light
strokes on a dark ground; live video, a banner still fading in and an empty screen are not.

Exit status:
  0  the picture shows the text in the rectangle of a node whose text holds <text>
  1  the dump holds the text and the picture does not show it
  2  no node's text holds <text>: the dump missed the state, or <text> names something else
     than a text (the intro's mark is named by its description)
  3  the picture or the dump cannot be read, or Pillow is not installed

Needs Pillow.
"""
import re
import sys
import xml.etree.ElementTree as ET

try:
    from PIL import Image, ImageChops
except ImportError:
    Image = None

# A ground pixel has no channel above this: the panels are near black, and at their 96 % the
# brightest video behind them adds about ten levels.
DARK_MAX = 80
# A stroke pixel has a channel at or above this: white, rose gold, blush and the grey of
# secondary text all do.
LIGHT_MIN = 160
# Of a text's rectangle, at least this much is ground and at least this much is strokes. A title
# measured on the emulator is about 60 % ground and 19 % strokes; video behind no banner is
# under 10 % ground, and a black screen has no strokes.
GROUND_SHARE = 0.40
STROKE_SHARE = 0.02


def bounds(node):
    numbers = [int(v) for v in re.findall(r"-?\d+", node.get("bounds") or "")[:4]]
    return tuple(numbers) if len(numbers) == 4 else None


def shows_text(image, box):
    left, top, right, bottom = (max(0, box[0]), max(0, box[1]), min(image.width, box[2]), min(image.height, box[3]))
    if right <= left or bottom <= top:
        return False
    # Each pixel's lightest channel, counted from its histogram.
    red, green, blue = image.crop((left, top, right, bottom)).split()
    brightest = ImageChops.lighter(ImageChops.lighter(red, green), blue).histogram()
    total = (right - left) * (bottom - top)
    ground = sum(brightest[: DARK_MAX + 1]) / total
    strokes = sum(brightest[LIGHT_MIN:]) / total
    return ground >= GROUND_SHARE and strokes >= STROKE_SHARE


def main():
    if len(sys.argv) != 4:
        print(__doc__)
        return 3
    picture, dump, text = sys.argv[1:]
    if Image is None:
        print("Pillow is not installed")
        return 3
    try:
        image = Image.open(picture).convert("RGB")
        root = ET.parse(dump).getroot()
    except (OSError, SyntaxError, ValueError, ET.ParseError) as error:  # a cut-off picture, an empty dump
        print(f"cannot read: {error}")
        return 3
    boxes = [bounds(node) for node in root.iter("node") if text in (node.get("text") or "")]
    boxes = [box for box in boxes if box]
    if not boxes:
        print("no text node holds it")
        return 2
    if any(shows_text(image, box) for box in boxes):
        print("drawn")
        return 0
    print("not drawn")
    return 1


if __name__ == "__main__":
    sys.exit(main())
