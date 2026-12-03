#!/usr/bin/env bash
# Checks how a reel's playback_url is delivered: HLS or progressive MP4, and whether the
# origin / CDN answers HTTP Range requests (206 + Content-Range + Accept-Ranges).
#
# Usage: ./check_reel_media_url.sh "<playback_url from the reels API>"
# Get a URL from the app logcat (adb logcat -s ReelMetrics) or from the reels API response.
set -euo pipefail
URL="${1:?pass a playback_url}"

echo "== HEAD (status, type, length, Accept-Ranges)"
curl -sSIL --max-time 20 "$URL" | grep -iE '^(HTTP/|content-type|content-length|accept-ranges|cache-control|location)'

echo
echo "== Range request for the first 1 KiB (expect HTTP 206 and Content-Range: bytes 0-1023/<total>)"
curl -sSL --max-time 20 -r 0-1023 -o /tmp/reel_first_kib -D - "$URL" \
  | grep -iE '^(HTTP/|content-range|content-length|content-type|accept-ranges)'
echo "bytes received: $(wc -c < /tmp/reel_first_kib)  (1024 = Range honoured; whole file = Range ignored)"

case "${URL%%\?*}" in
  *.m3u8)
    echo
    echo "== HLS playlist (first 20 lines). Variant / segment URLs are relative to the playlist."
    curl -sSL --max-time 20 "$URL" | head -20
    ;;
  *)
    echo
    echo "== MP4: is the moov atom at the start (fast start)?"
    # First top-level boxes: 'ftyp' then 'moov' = fast start. 'ftyp' then 'mdat' = moov at the end.
    curl -sSL --max-time 20 -r 0-65535 "$URL" -o /tmp/reel_head
    python3 - <<'PY'
import struct
d = open('/tmp/reel_head', 'rb').read()
i, boxes = 0, []
while i + 8 <= len(d) and len(boxes) < 6:
    size, typ = struct.unpack('>I4s', d[i:i+8])
    boxes.append(typ.decode('latin1'))
    if size == 1 and i + 16 <= len(d):
        size = struct.unpack('>Q', d[i+8:i+16])[0]
    if size < 8:
        break
    i += size
print('top-level boxes:', boxes)
print('moov before mdat (fast start):', 'moov' in boxes and ('mdat' not in boxes or boxes.index('moov') < boxes.index('mdat')))
PY
    ;;
esac
