#!/usr/bin/env python3
"""Builds contact-sheet.png from the screenshots listed in <dir>/manifest.tsv.

  python3 tools/showcase/contact-sheet.py <dir> [--subtitle TEXT]

Needs Pillow. The screenshots are only scaled down; nothing in them is edited.
"""

import argparse
import os

from PIL import Image, ImageDraw, ImageFont

COLUMNS = 4
TILE_W = 440
GAP = 28
MARGIN = 48
LABEL_LINES = 2
# The app's own colours (ui/theme): background, surfaceRaised, the texts, accent, error.
BACKGROUND = "#170F19"
TILE_BORDER = "#2E2233"
TEXT = "#FFFFFF"
TEXT_SECONDARY = "#C8B9C2"
ACCENT = "#E9B1A8"
ERROR = "#FF6B6B"
FONT_FILES = (
    "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
    "/usr/share/fonts/dejavu/DejaVuSans.ttf",
)


def font(size):
    for path in FONT_FILES:
        if os.path.exists(path):
            return ImageFont.truetype(path, size)
    return ImageFont.load_default(size)


def wrap(draw, text, face, width, max_lines):
    lines, line = [], ""
    for word in text.split():
        candidate = f"{line} {word}".strip()
        if draw.textlength(candidate, font=face) <= width:
            line = candidate
        else:
            lines.append(line)
            line = word
    lines.append(line)
    if len(lines) > max_lines:
        lines = lines[:max_lines]
        while draw.textlength(lines[-1] + "…", font=face) > width:
            lines[-1] = lines[-1][:-1]
        lines[-1] += "…"
    return lines


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("dir")
    parser.add_argument("--subtitle", default="")
    parser.add_argument("--output", default="contact-sheet.png")
    args = parser.parse_args()

    with open(os.path.join(args.dir, "manifest.tsv"), encoding="utf-8") as f:
        shots = [line.rstrip("\n").split("\t") for line in f if line.strip()]
    if not shots:
        raise SystemExit("no screenshots in manifest.tsv")

    title_face, subtitle_face = font(40), font(22)
    number_face, label_face, status_face = font(22), font(20), font(17)
    first = Image.open(os.path.join(args.dir, shots[0][0]))
    tile_h = round(TILE_W * first.height / first.width)
    line_h = 26
    cell_h = tile_h + 14 + line_h * (LABEL_LINES + 1)
    rows = -(-len(shots) // COLUMNS)
    header_h = 130
    width = MARGIN * 2 + COLUMNS * TILE_W + (COLUMNS - 1) * GAP
    height = header_h + MARGIN + rows * cell_h + (rows - 1) * GAP

    sheet = Image.new("RGB", (width, height), BACKGROUND)
    draw = ImageDraw.Draw(sheet)
    draw.text((MARGIN, MARGIN - 8), "ZUMROS TV · UI showcase", font=title_face, fill=TEXT)
    if args.subtitle:
        draw.text((MARGIN, MARGIN + 46), args.subtitle, font=subtitle_face, fill=TEXT_SECONDARY)

    for i, (file, title, status) in enumerate(shots):
        x = MARGIN + (i % COLUMNS) * (TILE_W + GAP)
        y = header_h + (i // COLUMNS) * (cell_h + GAP)
        image = Image.open(os.path.join(args.dir, file)).convert("RGB")
        sheet.paste(image.resize((TILE_W, tile_h), Image.LANCZOS), (x, y))
        draw.rectangle((x - 1, y - 1, x + TILE_W, y + tile_h), outline=TILE_BORDER)
        number = file.split("-", 1)[0]
        draw.text((x, y + tile_h + 10), number, font=number_face, fill=ACCENT)
        number_w = draw.textlength(number + "  ", font=number_face)
        for j, line in enumerate(wrap(draw, title, label_face, TILE_W - number_w, LABEL_LINES)):
            draw.text((x + number_w, y + tile_h + 12 + j * line_h), line, font=label_face, fill=TEXT)
        if status != "ok":
            draw.text((x + number_w, y + tile_h + 12 + LABEL_LINES * line_h), status, font=status_face, fill=ERROR)

    sheet.save(os.path.join(args.dir, args.output), optimize=True)
    print(f"{args.output}: {len(shots)} screenshots, {width}×{height}")


if __name__ == "__main__":
    main()
