#!/usr/bin/env bash
set -euo pipefail

assets=".android-build/mobile-prod/testFixtures/nuviotrlns-tracks"
mkdir -p "$assets"
cat > "$assets/internal.srt" <<'EOF'
1
00:00:02,000 --> 00:00:07,000
Dahili Türkçe altyazı
EOF
args=(
  -f lavfi -i 'testsrc2=size=320x180:rate=24:duration=14'
  -f lavfi -i 'sine=frequency=440:duration=14'
  -f lavfi -i 'sine=frequency=660:duration=14'
  -i "$assets/internal.srt"
  -map 0:v -map 1:a -map 2:a -map 3:s
  -metadata:s:a:0 language=eng -metadata:s:a:1 language=tur
  -metadata:s:s:0 language=tur -c:v libx264 -pix_fmt yuv420p
  -c:a aac -c:s srt "$assets/tracks.mkv"
)
ffmpeg -nostdin -hide_banner -loglevel error -y "${args[@]}"
