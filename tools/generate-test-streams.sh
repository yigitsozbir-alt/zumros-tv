#!/usr/bin/env bash
# Regenerates the debug-only test channels in app/src/debug/assets/testmode/.
# Everything is synthetic (ffmpeg test pattern + sine tone); no real stream is involved.
# Requires ffmpeg with libx264, AAC and drawtext (libfreetype).
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
out="$root/app/src/debug/assets/testmode"
font="${FONT:-/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf}"
seconds=6
fps=25

rm -rf "$out"
mkdir -p "$out/hls1080"

label() { # text, size
  echo "drawtext=fontfile=$font:text='$1':fontsize=$2:fontcolor=white:box=1:boxcolor=0x0E131A@0.8:boxborderw=16:x=(w-tw)/2:y=h-th-80"
}

# Channel 1: 1080p25 H.264 High, HLS VOD with 2-second segments.
ffmpeg -hide_banner -loglevel error \
  -f lavfi -i "testsrc2=size=1920x1080:rate=$fps" \
  -f lavfi -i "sine=frequency=440:sample_rate=48000" \
  -t "$seconds" -vf "$(label 'ZUMROS TEST 1080p HLS' 56)" \
  -c:v libx264 -profile:v high -level:v 4.0 -pix_fmt yuv420p -preset slow \
  -b:v 1500k -maxrate 2000k -bufsize 3000k -g $((fps * 2)) -keyint_min $((fps * 2)) -sc_threshold 0 \
  -c:a aac -b:a 96k -ac 2 \
  -f hls -hls_time 2 -hls_playlist_type vod \
  -hls_segment_filename "$out/hls1080/seg%d.ts" "$out/hls1080/index.m3u8"

# Channel 2: 720p25 H.264 Main as a single progressive MPEG-TS file.
ffmpeg -hide_banner -loglevel error \
  -f lavfi -i "testsrc2=size=1280x720:rate=$fps" \
  -f lavfi -i "sine=frequency=660:sample_rate=48000" \
  -t "$seconds" -vf "$(label 'ZUMROS TEST 720p MPEG-TS' 40)" \
  -c:v libx264 -profile:v main -level:v 3.1 -pix_fmt yuv420p -preset slow \
  -b:v 900k -maxrate 1200k -bufsize 1800k -g $((fps * 2)) -sc_threshold 0 \
  -c:a aac -b:a 96k -ac 2 \
  -f mpegts "$out/progressive720.ts"

# Channels 3-5 exercise the error states without any media at all.
cat > "$out/playlist.m3u" <<'M3U'
#EXTM3U
#EXTINF:-1 tvg-id="test-hls-1080" group-title="Test patterns",Test pattern 1080p (HLS)
asset:///testmode/hls1080/index.m3u8
#EXTINF:-1 tvg-id="test-ts-720" group-title="Test patterns",Test pattern 720p (MPEG-TS)
asset:///testmode/progressive720.ts
#EXTINF:-1 tvg-id="test-missing" group-title="Error states",Missing stream
asset:///testmode/missing.ts
#EXTINF:-1 tvg-id="test-dash" group-title="Error states",Unsupported format (DASH)
asset:///testmode/unsupported.mpd
#KODIPROP:inputstream.adaptive.license_type=com.widevine.alpha
#EXTINF:-1 tvg-id="test-drm" group-title="Error states",Copy-protected stream (DRM)
asset:///testmode/protected.m3u8
M3U

du -sh "$out"
