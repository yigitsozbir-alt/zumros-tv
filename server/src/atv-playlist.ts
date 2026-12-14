/**
 * Builds an M3U playlist for an owner-configured, authorized ATV HLS stream.
 * This module does not discover, scrape, proxy, or redistribute broadcaster feeds.
 */
export function buildAtvPlaylist(streamUrl: string | undefined): string | null {
  if (!streamUrl) return null;

  let parsed: URL;
  try {
    parsed = new URL(streamUrl);
  } catch {
    return null;
  }

  if (parsed.protocol !== "https:" || parsed.username || parsed.password) {
    return null;
  }

  return [
    "#EXTM3U",
    '#EXTINF:-1 tvg-id="ATV.tr" tvg-name="ATV" group-title="Ulusal",ATV HD',
    parsed.toString(),
    "",
  ].join("\n");
}
