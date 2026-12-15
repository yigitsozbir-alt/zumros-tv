#!/usr/bin/env python3
"""Tests drawn.py on stand-in pictures: a banner over video, video alone, a banner that is
still fading in, an empty screen. Needs Pillow.

  python3 tools/showcase/drawn_test.py
"""
import os
import subprocess
import sys
import tempfile
import unittest

from PIL import Image, ImageDraw

HERE = os.path.dirname(os.path.abspath(__file__))
SIZE = (1920, 1080)
TITLE = (336, 890, 954, 950)
PANEL = (23, 15, 25)


def video():
    image = Image.new("RGB", SIZE)
    draw = ImageDraw.Draw(image)
    bars = [(255, 255, 3), (3, 255, 255), (3, 255, 6), (255, 0, 255), (255, 0, 0), (0, 0, 255)]
    for index, colour in enumerate(bars):
        draw.rectangle((index * SIZE[0] // 6, 0, (index + 1) * SIZE[0] // 6, SIZE[1]), fill=colour)
    return image


def with_banner(base, opacity=0.96):
    """A panel at the bottom with white strokes where the title is, at that opacity."""
    shape = Image.new("L", SIZE, 0)
    ImageDraw.Draw(shape).rounded_rectangle((96, 860, 1824, 990), radius=24, fill=int(255 * opacity))
    image = Image.composite(Image.new("RGB", SIZE, PANEL), base, shape)
    strokes = Image.new("L", SIZE, 0)
    draw = ImageDraw.Draw(strokes)
    for x in range(TITLE[0] + 6, TITLE[2] - 6, 24):
        draw.rectangle((x, TITLE[1] + 12, x + 5, TITLE[3] - 12), fill=int(255 * opacity))
    return Image.composite(Image.new("RGB", SIZE, (255, 255, 255)), image, strokes)


def dump(nodes):
    return '<?xml version="1.0" encoding="UTF-8"?><hierarchy rotation="0">' + "".join(nodes) + "</hierarchy>"


TITLE_NODE = '<node text="Test pattern 720p (MPEG-TS)" content-desc="" bounds="[336,890][954,950]"/>'


class DrawnTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.dir = tempfile.TemporaryDirectory()
        cls.pictures = {
            "banner": with_banner(video()),
            "video": video(),
            "fading": with_banner(video(), 0.4),
            "black": Image.new("RGB", SIZE),
            "banner-on-black": with_banner(Image.new("RGB", SIZE)),
        }
        for name, picture in cls.pictures.items():
            picture.save(cls.path(name + ".png"))
        with open(cls.path("broken.png"), "wb") as file:
            file.write(b"\x89PNG not a picture")

    @classmethod
    def tearDownClass(cls):
        cls.dir.cleanup()

    @classmethod
    def path(cls, name):
        return os.path.join(cls.dir.name, name)

    def status(self, picture, nodes, text="Test pattern 720p", python=(sys.executable,)):
        with open(self.path("ui.xml"), "w", encoding="utf-8") as file:
            file.write(dump(nodes))
        command = [*python, os.path.join(HERE, "drawn.py"), self.path(picture + ".png"), self.path("ui.xml"), text]
        return subprocess.run(command, capture_output=True, check=False).returncode

    def test_a_banner_over_video_shows_its_title(self):
        self.assertEqual(0, self.status("banner", [TITLE_NODE]))

    def test_a_banner_over_a_black_picture_shows_its_title(self):
        self.assertEqual(0, self.status("banner-on-black", [TITLE_NODE]))

    def test_video_alone_does_not_show_the_title_the_dump_holds(self):
        self.assertEqual(1, self.status("video", [TITLE_NODE]))

    def test_a_banner_still_fading_in_does_not_count(self):
        self.assertEqual(1, self.status("fading", [TITLE_NODE]))

    def test_an_empty_screen_is_not_a_text(self):
        self.assertEqual(1, self.status("black", [TITLE_NODE]))

    def test_one_drawn_node_among_several_is_enough(self):
        elsewhere = '<node text="Test pattern 720p (MPEG-TS)" bounds="[100,100][700,160]"/>'
        self.assertEqual(0, self.status("banner", [elsewhere, TITLE_NODE]))

    def test_a_dump_without_the_text_is_told_apart(self):
        self.assertEqual(2, self.status("banner", ['<node text="Kanal listesi" bounds="[336,890][954,950]"/>']))

    def test_a_description_is_not_a_text(self):
        mark = '<node text="" content-desc="ZUMROS TV" bounds="[336,890][954,950]"/>'
        self.assertEqual(2, self.status("banner", [mark], text='content-desc="ZUMROS TV"'))

    def test_a_node_without_bounds_is_no_place_to_look(self):
        self.assertEqual(2, self.status("banner", ['<node text="Test pattern 720p (MPEG-TS)"/>']))

    def test_a_node_outside_the_picture_shows_nothing(self):
        outside = '<node text="Test pattern 720p (MPEG-TS)" bounds="[2000,890][2600,950]"/>'
        self.assertEqual(1, self.status("banner", [outside]))

    def test_a_picture_that_cannot_be_read(self):
        self.assertEqual(3, self.status("broken", [TITLE_NODE]))

    def test_a_dump_that_cannot_be_read(self):
        with open(self.path("ui.xml"), "w", encoding="utf-8"):
            pass
        command = [sys.executable, os.path.join(HERE, "drawn.py"), self.path("banner.png"), self.path("ui.xml"), "x"]
        self.assertEqual(3, subprocess.run(command, capture_output=True, check=False).returncode)

    def test_without_pillow_nothing_is_called_drawn(self):
        # -S leaves the installed packages out, Pillow among them.
        self.assertEqual(3, self.status("banner", [TITLE_NODE], python=(sys.executable, "-S")))


if __name__ == "__main__":
    unittest.main()
