#!/usr/bin/env python3
"""Local HTTP server for the UI showcase (tools/showcase/capture.sh).

It serves only the synthetic test patterns made by tools/generate-test-streams.sh.
No real channel or stream is involved. Some responses are deliberately slow, so the
app's transient states (loading, buffering) stay on screen long enough to capture.

  /showcase.m3u        playlist of test channels, answered after PLAYLIST_DELAY_S
  /empty.m3u           a playlist with no channels
  /live/index.m3u8     simulated live HLS: a sliding window that cycles the three test segments
  /slow/index.m3u8     the same stream over a slow connection: the first request of a visit is
                       slow, the first segments are fast, every later segment is late
  /live/<n>.ts, /slow/<n>.ts   segment n of the endless stream
  /progressive720.ts   the 720p MPEG-TS test file
  anything else        404
"""

import argparse
import http.server
import os
import threading
import time

SEGMENT_S = 2  # matches the EXTINF of the generated test segments
SEGMENTS = 3  # seg0.ts .. seg2.ts
WINDOW = 15  # segments listed in the live playlist: 30 s, so a slow player stays inside it
PLAYLIST_DELAY_S = 6.0  # < the app's 10 s read timeout
SLOW_PLAYLIST_DELAY_S = 4.0
SLOW_SEGMENT_DELAY_S = 8.0  # each late segment holds 2 s of video, so playback stalls
SLOW_FAST_SEGMENTS = 2
SLOW_VISIT_GAP_S = 20.0

COPIES = 13

PLAYLIST = """#EXTM3U
#EXTINF:-1 tvg-id="showcase-live-1080" group-title="Test patterns",Test pattern 1080p (live HLS)
live/index.m3u8
#EXTINF:-1 tvg-id="showcase-ts-720" group-title="Test patterns",Test pattern 720p (MPEG-TS)
progressive720.ts
#EXTINF:-1 tvg-id="showcase-slow" group-title="Network conditions",Slow connection (rebuffering)
slow/index.m3u8
#EXTINF:-1 tvg-id="showcase-unreachable" group-title="Network conditions",Unreachable server
http://stream.invalid/live/index.m3u8
#EXTINF:-1 tvg-id="showcase-missing" group-title="Error states",Missing stream (HTTP 404)
missing/index.m3u8
#EXTINF:-1 tvg-id="showcase-dash" group-title="Error states",Unsupported format (DASH)
unsupported/manifest.mpd
#KODIPROP:inputstream.adaptive.license_type=com.widevine.alpha
#EXTINF:-1 tvg-id="showcase-drm" group-title="Error states",Copy-protected stream (DRM)
protected/index.m3u8
""" + "".join(
    f'#EXTINF:-1 tvg-id="showcase-copy-{n}" group-title="Long list",Test pattern 1080p · copy {n}\n'
    "live/index.m3u8\n"
    for n in range(1, COPIES + 1)
)


class SlowVisits:
    """Tracks one viewer's visit to the slow channel, so each tune starts the same way."""

    def __init__(self):
        self._lock = threading.Lock()
        self._last_request = 0.0
        self._segments = 0
        self._playlists = 0

    def _touch(self):
        now = time.monotonic()
        if now - self._last_request > SLOW_VISIT_GAP_S:
            self._segments = 0
            self._playlists = 0
        self._last_request = now

    def playlist_delay(self):
        with self._lock:
            self._touch()
            self._playlists += 1
            return SLOW_PLAYLIST_DELAY_S if self._playlists == 1 else 0.0

    def segment_delay(self):
        with self._lock:
            self._touch()
            self._segments += 1
            return 0.0 if self._segments <= SLOW_FAST_SEGMENTS else SLOW_SEGMENT_DELAY_S


def live_playlist(started):
    """A live media playlist whose window moves forward one segment every SEGMENT_S."""
    newest = WINDOW + int((time.time() - started) / SEGMENT_S)
    first = newest - WINDOW + 1
    # The three files repeat; each restart of their timestamps is a discontinuity.
    discontinuities_before = (first - 1) // SEGMENTS
    lines = [
        "#EXTM3U",
        "#EXT-X-VERSION:3",
        f"#EXT-X-TARGETDURATION:{SEGMENT_S}",
        f"#EXT-X-MEDIA-SEQUENCE:{first}",
        f"#EXT-X-DISCONTINUITY-SEQUENCE:{discontinuities_before}",
    ]
    for n in range(first, newest + 1):
        if n % SEGMENTS == 0:
            lines.append("#EXT-X-DISCONTINUITY")
        lines.append(f"#EXTINF:{SEGMENT_S:.6f},")
        lines.append(f"{n}.ts")
    return "\n".join(lines) + "\n"


def make_handler(assets, started, slow):
    class Handler(http.server.BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def do_GET(self):
            path = self.path.split("?", 1)[0]
            if path == "/showcase.m3u":
                time.sleep(PLAYLIST_DELAY_S)
                self._send(PLAYLIST.encode(), "audio/x-mpegurl")
            elif path == "/empty.m3u":
                self._send(b"#EXTM3U\n", "audio/x-mpegurl")
            elif path in ("/live/index.m3u8", "/slow/index.m3u8"):
                if path.startswith("/slow/"):
                    time.sleep(slow.playlist_delay())
                self._send(live_playlist(started).encode(), "application/vnd.apple.mpegurl")
            elif (path.startswith("/live/") or path.startswith("/slow/")) and path.endswith(".ts"):
                try:
                    n = int(path.rsplit("/", 1)[1][: -len(".ts")])
                except ValueError:
                    return self._not_found()
                if path.startswith("/slow/"):
                    time.sleep(slow.segment_delay())
                self._send_file(os.path.join(assets, "hls1080", f"seg{n % SEGMENTS}.ts"), "video/mp2t")
            elif path == "/progressive720.ts":
                self._send_file(os.path.join(assets, "progressive720.ts"), "video/mp2t")
            else:
                self._not_found()

        def _send(self, body, content_type):
            self.send_response(200)
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(body)

        def _send_file(self, file, content_type):
            with open(file, "rb") as f:
                self._send(f.read(), content_type)

        def _not_found(self):
            self.send_response(404)
            self.send_header("Content-Length", "0")
            self.end_headers()

    return Handler


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--port", type=int, default=8080)
    parser.add_argument("--assets", required=True, help="app/src/debug/assets/testmode")
    args = parser.parse_args()
    handler = make_handler(os.path.abspath(args.assets), time.time(), SlowVisits())
    server = http.server.ThreadingHTTPServer(("0.0.0.0", args.port), handler)
    print(f"showcase server on port {args.port}", flush=True)
    server.serve_forever()


if __name__ == "__main__":
    main()
