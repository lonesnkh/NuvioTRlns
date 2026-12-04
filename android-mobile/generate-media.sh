#!/usr/bin/env bash
set -euo pipefail

assets=".android-build/nuvio-mobile-1.0.1/testFixtures/nuviotrlns-streams"
mkdir -p "$assets/hls" "$assets/dash"
# Two generated clips used only by our emulator test server.
ffmpeg -nostdin -hide_banner -loglevel error -y \
  -f lavfi -i 'testsrc2=size=320x180:rate=24:duration=4' -c:v libx264 \
  -pix_fmt yuv420p -g 24 -sc_threshold 0 -an \
  -hls_time 1 -hls_playlist_type vod "$assets/hls/movie.m3u8"
ffmpeg -nostdin -hide_banner -loglevel error -y \
  -f lavfi -i 'smptebars=size=320x180:rate=24:duration=4' -c:v libx264 \
  -pix_fmt yuv420p -g 24 -sc_threshold 0 -an \
  -seg_duration 1 -f dash "$assets/dash/episode.mpd"
