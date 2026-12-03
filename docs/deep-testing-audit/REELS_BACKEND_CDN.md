# What the server and CDN need for Instagram-level Reels

The app side (PRs #29 and #30) now behaves like Instagram's player: a small reused player pool, the next reel's first frame on screen during the swipe, playback after 0.5 s of buffer, adaptive bitrate that starts at what the network can carry and steps up after 2.5 s, partial prefetch of the next reels, instant covers, and a segment disk cache. How fast it really feels is limited by what `playback_url` points to. **No backend code was changed. Every item below needs your approval and a backend change.**

Current state, from the app code only (the media hosts could not be reached from the cloud environment):
- `playback_url` is set by the backend. The app supports HLS (`.m3u8`) and progressive MP4.
- Bunny flavor uploads produce Bunny Stream videos (`https://<stream-cdn>/<videoId>/play_720p.mp4` is stored as the asset URL). Bunny Stream also serves an HLS playlist per video.
- S3 flavor stores the uploaded MP4. Some app-side editing paths mux with Android's `MediaMuxer`, which writes the MP4 index (`moov`) at the **end** of the file.

## 1. Deliver reels as HLS with a bitrate ladder (biggest win)

Instagram serves short segments in several qualities so the player can start low and climb.

| Rung | Resolution (9:16) | Video bitrate | Notes |
|---|---|---|---|
| 1 | 360×640 | ~400–600 kbps | Start rung on weak mobile |
| 2 | 540×960 | ~900–1,300 kbps | Typical mobile |
| 3 | 720×1280 | ~1.8–2.5 Mbps | Wi-Fi / good LTE (app caps at 2.5 Mbps) |
| (4) | 1080×1920 | ~4–5 Mbps | Optional; the app's cap would need raising |

- **Segments 2 s** (max 4 s), keyframe at every segment start (`-g` = fps × 2, `-sc_threshold 0`), so the first segment is small and playback starts after one short download.
- H.264 High/Main, AAC 64–96 kbps. Use `#EXT-X-INDEPENDENT-SEGMENTS`, `#EXT-X-PLAYLIST-TYPE:VOD` and `BANDWIDTH` / `RESOLUTION` / `CODECS` on every variant (the app's chunkless preparation and prefetch use them to choose a variant without downloading media first).
- **Bunny Stream**: already transcodes to an HLS ladder. Set the resolutions to 360p, 540p (or 480p), 720p in the library's encoding settings, and return `https://<stream-cdn>/<videoId>/playlist.m3u8` as `playback_url`. Keep `play_720p.mp4` as `asset_url` (the app falls back to it if the playlist fails).
- **S3 flavor**: transcode after upload (AWS Elemental MediaConvert, or ffmpeg in a Lambda/worker) into the ladder above, store under a prefix, serve through CloudFront, and return the master `.m3u8` as `playback_url`.

Example ffmpeg (one rung shown; repeat per rung or use `-var_stream_map`):

```
ffmpeg -i in.mp4 -c:v libx264 -profile:v main -preset veryfast -b:v 1200k -maxrate 1300k -bufsize 2400k \
  -vf scale=540:960 -g 60 -keyint_min 60 -sc_threshold 0 -c:a aac -b:a 96k \
  -f hls -hls_time 2 -hls_playlist_type vod -hls_flags independent_segments \
  -hls_segment_filename 540p_%03d.ts 540p.m3u8
```

## 2. If MP4 stays: make it fast-start

Progressive MP4 works, but each start needs the `moov` index first. When `moov` is at the end, the player makes a second Range request to the tail before the first frame, and without Range support it must download the whole file.

- Server-side remux, no re-encode: `ffmpeg -i in.mp4 -c copy -movflags +faststart out.mp4`.
- Check any file with `docs/deep-testing-audit/evidence/check_reel_media_url.sh <url>` ("moov before mdat: True").
- Keep one 720p rendition at ≤2.5 Mbps (the app caps there anyway).

## 3. HTTP / CDN settings

| Setting | Value | Why |
|---|---|---|
| Range requests | `Accept-Ranges: bytes`, answer `Range` with **206** + `Content-Range` | Seeks, moov-at-end reads, resumed loads after a network drop |
| Content-Type | `video/mp4`, `application/vnd.apple.mpegurl` (playlists), `video/mp2t` (TS) or `video/mp4` (fMP4) | Correct parser without sniffing |
| Cache-Control | Segments and MP4s: `public, max-age=31536000, immutable` (URLs are unique per upload). VOD playlists: a day or more | Edge cache hits worldwide; the app's disk cache also reuses them |
| Edge caching | CloudFront / Bunny pull zone in front of S3, origin shield on, gzip off for video | First byte from a nearby edge (Instagram's ~50–100 ms) instead of the S3 region |
| HTTP/2 or HTTP/3 | On (default on Bunny and CloudFront) | Faster handshakes for many small segment requests |
| HTTPS only | Already required by the app (cleartext is off) | |
| URL stability | Do not add per-request signatures or cache-busting query strings to public media | The app caches by full URL; a new query string means a new download |
| Private media (if ever) | Signed URLs or Bunny token auth with a lifetime of at least a session | The app does not reuse a cached file under a different signature |

## 4. API (optional, later)

These would help but change the API contract, so they need agreement first:
- Return `thumbnail` for every video reel (the app already shows it instantly and prefetches the next 3). Today a missing cover means the page waits for the first video frame.
- Return `duration_ms`, `width`, `height` so the page can size itself before the video loads.
- Return the next page of reels a bit earlier (page size 6 is small for fast swipers; 10–12 is closer to Instagram).

## 5. How to check after a backend change

1. `check_reel_media_url.sh "<playback_url>"`: 206 on Range, correct type, playlist lists 3 variants with `BANDWIDTH`, or MP4 shows `moov` before `mdat`.
2. Debug app build, `adb logcat -s ReelMetrics`: the `http` line per host shows 206/Accept-Ranges; `ttff` should drop under ~500 ms on Wi-Fi for preloaded reels.
3. CDN dashboard: edge hit ratio above 90 % for segments after a day.
