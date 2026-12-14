import { describe, expect, it } from "vitest";
import { buildAtvPlaylist } from "../src/atv-playlist";

describe("buildAtvPlaylist", () => {
  it("returns an M3U playlist for an authorized HTTPS stream URL", () => {
    expect(buildAtvPlaylist("https://stream.example/live/index.m3u8")).toBe(
      '#EXTM3U\n#EXTINF:-1 tvg-id="ATV.tr" tvg-name="ATV" group-title="Ulusal",ATV HD\nhttps://stream.example/live/index.m3u8\n',
    );
  });

  it("returns null when no stream is configured", () => {
    expect(buildAtvPlaylist(undefined)).toBeNull();
  });

  it("rejects non-HTTPS URLs", () => {
    expect(buildAtvPlaylist("http://stream.example/live.m3u8")).toBeNull();
  });

  it("rejects URLs containing embedded credentials", () => {
    expect(buildAtvPlaylist("https://user:pass@stream.example/live.m3u8")).toBeNull();
  });

  it("rejects malformed URLs", () => {
    expect(buildAtvPlaylist("not-a-url")).toBeNull();
  });
});
